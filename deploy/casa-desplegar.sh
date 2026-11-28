#!/usr/bin/env bash
# Despliega la última versión de main con un solo comando. Pensado para usarlo desde el teléfono
# (Termius + Tailscale):   sudo bash /opt/casa-ayg/deploy/casa-desplegar.sh
#
# Pasos: 1) la imagen del último commit de main, que el workflow «Imagen» construyó con éxito;
# 2) sus dos attestations (procedencia SLSA y SBOM CycloneDX): que existan en GitHub para ese
# digest, que las firmara el workflow image.yml de main con un certificado de Sigstore y que la
# firma sea válida; 3) respaldo; 4) deploy.sh por digest; 5) que la app quede sana y sin errores.
# Si algo falla, se detiene SIN instalar nada.
#
# Diferencia con verificar desde la PC (`gh attestation verify`): aquí no se valida la cadena del
# certificado hasta la raíz de Sigstore ni el registro de transparencia. Lo que sí se exige (que
# GitHub tenga la attestation para este repo, el workflow exacto y la firma) basta para rechazar
# una imagen que no salió del pipeline del repo.
set -euo pipefail

[[ $EUID -eq 0 ]] || { echo "Córrelo con sudo:  sudo bash /opt/casa-ayg/deploy/casa-desplegar.sh" >&2; exit 1; }

REPO=Unxpected155/casa-AyG
IMAGE=ghcr.io/unxpected155/casa-ayg
API=https://api.github.com/repos/$REPO
SIGNER="URI:https://github.com/$REPO/.github/workflows/image.yml@refs/heads/main"
ENV_FILE=/etc/casa-ayg/casa-ayg.env
GIT=(git -c safe.directory=/opt/casa-ayg)

paso() { echo "▸ $*"; }
falla() { echo "✗ $*" >&2; echo "✗ No se instaló nada." >&2; exit 1; }
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

cd /opt/casa-ayg
"${GIT[@]}" fetch --quiet origin main
sha=$("${GIT[@]}" rev-parse origin/main)
paso "Última versión de main: ${sha:0:7} ($("${GIT[@]}" log -1 --format=%s origin/main | cut -c1-70))"

# 1. La imagen de ese commit, construida con éxito por el workflow «Imagen».
run=$(curl -fsS "$API/actions/workflows/image.yml/runs?head_sha=$sha&status=success&per_page=1" \
  | jq -r '.workflow_runs[0].id // empty') || falla "No pude consultar GitHub."
[[ -n $run ]] || falla "La imagen de ${sha:0:7} todavía no está lista o falló. Revisa Actions en GitHub y prueba en unos minutos."
digest=$(docker buildx imagetools inspect "$IMAGE:sha-$sha" --format '{{json .Manifest}}' | jq -r .digest)
[[ $digest =~ ^sha256:[0-9a-f]{64}$ ]] || falla "No encontré la imagen sha-$sha en GHCR."
paso "Imagen: $digest"

# 2. Las dos attestations de ese digest.
curl -fsS "$API/attestations/$digest" -o "$tmp/att.json" || falla "No pude leer las attestations de GitHub."
verificar() {
  local tipo=$1 i encontrada=0
  for i in $(jq -r '.attestations | keys[]' "$tmp/att.json"); do
    jq -r ".attestations[$i].bundle.dsseEnvelope.payload" "$tmp/att.json" | base64 -d > "$tmp/payload"
    [[ $(jq -r .predicateType "$tmp/payload") == "$tipo" ]] || continue
    [[ $(jq -r '.subject[0].digest.sha256' "$tmp/payload") == "${digest#sha256:}" ]] \
      || falla "La attestation $tipo es de otra imagen."
    jq -r ".attestations[$i].bundle.verificationMaterial.certificate.rawBytes" "$tmp/att.json" | base64 -d > "$tmp/cert.der"
    openssl x509 -inform DER -in "$tmp/cert.der" -noout -ext subjectAltName | grep -qxF "    $SIGNER" \
      || falla "La attestation $tipo no la firmó el workflow image.yml de main."
    openssl x509 -inform DER -in "$tmp/cert.der" -noout -issuer | grep -qi sigstore \
      || falla "El certificado de $tipo no es de Sigstore."
    # Firma DSSE: se firma «DSSEv1 <largo tipo> <tipo> <largo payload> <payload>».
    local ptype
    ptype=$(jq -r ".attestations[$i].bundle.dsseEnvelope.payloadType" "$tmp/att.json")
    printf 'DSSEv1 %d %s %d ' "${#ptype}" "$ptype" "$(stat -c %s "$tmp/payload")" > "$tmp/pae"
    cat "$tmp/payload" >> "$tmp/pae"
    jq -r ".attestations[$i].bundle.dsseEnvelope.signatures[0].sig" "$tmp/att.json" | base64 -d > "$tmp/sig"
    openssl x509 -inform DER -in "$tmp/cert.der" -noout -pubkey > "$tmp/pub.pem"
    openssl dgst -sha256 -verify "$tmp/pub.pem" -signature "$tmp/sig" "$tmp/pae" > /dev/null \
      || falla "La firma de $tipo no es válida."
    encontrada=1
  done
  [[ $encontrada == 1 ]] || falla "Falta la attestation $tipo."
}
verificar "https://slsa.dev/provenance/v1"
verificar "https://cyclonedx.org/bom"
paso "Firmas verificadas: procedencia y SBOM, del workflow image.yml de main."

# ¿Ya está esa?
if grep -qxF "APP_IMAGE=$IMAGE@$digest" "$ENV_FILE" 2>/dev/null; then
  echo "✓ Esa versión ya está desplegada. Nada que hacer."
  exit 0
fi

# 3. Respaldo antes de tocar nada.
paso "Respaldo…"
systemctl start casa-ayg-backup.service
[[ $(systemctl show -p Result --value casa-ayg-backup.service) == success ]] || falla "El respaldo no terminó bien."

# 4. Desplegar por digest.
paso "Desplegando…"
started=$(date -u +%Y-%m-%dT%H:%M:%SZ)
bash deploy/deploy.sh "$IMAGE@$digest" > "$tmp/deploy.log" 2>&1 || { tail -5 "$tmp/deploy.log" >&2; falla "deploy.sh falló."; }

# 5. Que quede sana y sin errores en los registros.
sleep 8
estado=$(docker inspect --format '{{.State.Health.Status}}' casa-ayg-app-1)
lineas=$(docker logs --since "$started" casa-ayg-app-1 2>&1 | wc -l)
errores=$(docker logs --since "$started" casa-ayg-app-1 2>&1 | grep -ciE ' ERROR |Exception' || true)
[[ $estado == healthy ]] || { echo "✗ La app quedó «$estado». Revisa: sudo docker logs casa-ayg-app-1" >&2; exit 1; }
[[ $lineas -gt 0 ]] || echo "! No pude leer los registros de la app; revísalos luego." >&2
[[ $errores -eq 0 ]] || echo "! Hay $errores línea(s) de error en los registros: sudo docker logs casa-ayg-app-1" >&2
echo "✓ Listo: ${sha:0:7} desplegada, respaldo hecho, app sana ($lineas líneas de registro, $errores errores)."
echo "  Cierra la app de Casa A&G en el teléfono y ábrela de nuevo para ver los cambios."
