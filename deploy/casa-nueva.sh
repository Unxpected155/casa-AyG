#!/usr/bin/env bash
# Crea una casa de prueba en este servidor: su propia app, base de datos, secretos y máquina de
# Tailscale (casa-<id>.<tu-red>.ts.net). Guía: docs/casas-en-mi-servidor.md.
#
# Uso:  sudo bash /opt/casa-ayg/deploy/casa-nueva.sh <id>
#   <id>: nombre corto en minúsculas, p. ej. mami, jhoel, sebas. Es para siempre: queda en la
#   dirección de la app y las passkeys se atan a ella.
#
# Pregunta, al principio, el nombre de la app y las personas de la casa; después pide una llave de
# Tailscale (tskey-auth-…), creada en el panel con la etiqueta tag:casa. La usa una sola vez para
# unir la máquina y no la guarda en ningún archivo. Al final crea a cada persona, muestra su código
# de inscripción y dice con quién compartir la máquina en Tailscale (eso se hace en el panel).
set -euo pipefail

[[ $EUID -eq 0 ]] || { echo "Córrelo con sudo:  sudo bash /opt/casa-ayg/deploy/casa-nueva.sh <id>" >&2; exit 1; }
. "$(dirname "$(readlink -f "$0")")/casas.sh"

ID="${1:-}"
casa_valida "$ID" || {
  echo "Uso: casa-nueva.sh <id>   (minúsculas y números, empieza con letra; no «ayg» ni «principal»)" >&2
  exit 1
}
DIR=$CASAS_DIR/$ID
[[ -f $DIR/casa.env ]] && { echo "La casa «$ID» ya existe. Para verla: sudo bash $REPO_DIR/deploy/casa.sh $ID estado" >&2; exit 1; }
for cmd in jq docker tailscale openssl; do
  command -v "$cmd" >/dev/null || { echo "Falta $cmd en el servidor." >&2; exit 1; }
done

# La versión de la app es la misma que tiene la casa principal: todas van juntas.
image=$(grep -E '^APP_IMAGE=' "$PRINCIPAL_ENV" | cut -d= -f2- || true)
[[ $image =~ ^ghcr\.io/unxpected155/casa-ayg@sha256:[0-9a-f]{64}$ ]] \
  || { echo "No encontré la versión de la casa principal en $PRINCIPAL_ENV." >&2; exit 1; }

# Los respaldos de la casa se cifran con la misma llave pública que los de la principal (la de
# Gabito). Si la casa quiere también la suya, se agrega una línea después (ver la guía).
[[ -s /etc/casa-ayg/backup-recipients.txt ]] \
  || { echo "Falta /etc/casa-ayg/backup-recipients.txt (la llave pública de los respaldos)." >&2; exit 1; }

suffix=$(tailscale status --json | jq -r '.MagicDNSSuffix // empty')
[[ -n $suffix ]] || { echo "No pude leer el nombre de la red de Tailscale (¿está encendido?)." >&2; exit 1; }
HOST="casa-$ID.$suffix"

read -r -p "¿Cómo se llama la app de esta casa? (p. ej. «Casa de Mami»; hasta 24 letras): " NOMBRE
NOMBRE=$(echo "$NOMBRE" | xargs)
casa_nombre_valido "$NOMBRE" \
  || { echo "El nombre lleva de 2 a 24 letras, números, espacios, «&», «.» o «-» (sin comillas)." >&2; exit 1; }

# Las personas se crean al final, cuando la app ya arrancó. Sus códigos vencen en 24 h.
echo
echo "Personas de la casa. Sus códigos de inscripción vencen en 24 horas: si no los vas a mandar hoy,"
echo "deja esto vacío y créalas después con  casa.sh $ID usuario <usuario> \"<Nombre>\"."
USUARIOS=(); PERSONAS=()
while :; do
  read -r -p "  Usuario (minúsculas, p. ej. sofia; Enter si no hay más): " u
  [[ -z $u ]] && break
  casa_usuario_valido "$u" || { echo "    Va en minúsculas, sin espacios ni tildes."; continue; }
  [[ " ${USUARIOS[*]} " == *" $u "* ]] && { echo "    «$u» ya está en la lista."; continue; }
  read -r -p "  Nombre que verá en la app (p. ej. Sofía): " n
  casa_persona_valida "$n" || { echo "    Hasta 40 letras, sin comillas. Vuelve a empezar con el usuario."; continue; }
  USUARIOS+=("$u"); PERSONAS+=("$n")
done

echo
echo "Casa nueva: $ID"
echo "  Nombre:    $NOMBRE"
if [[ ${#USUARIOS[@]} -gt 0 ]]; then
  for i in "${!USUARIOS[@]}"; do echo "  Persona:   ${USUARIOS[$i]} («${PERSONAS[$i]}»)"; done
else
  echo "  Personas:  ninguna por ahora"
fi
echo "  Dirección: https://$HOST"
echo "  Versión:   ${image#*@}"
echo
read -r -s -p "Pega la llave de Tailscale (tskey-auth-…) y Enter: " authkey; echo
[[ $authkey =~ ^tskey-auth-[A-Za-z0-9_-]+$ ]] || { echo "Eso no parece una llave tskey-auth-…" >&2; exit 1; }

echo "▸ Secretos de la casa"
casa_generar_secretos "$DIR"
install -m 0644 /etc/casa-ayg/backup-recipients.txt "$DIR/backup-recipients.txt"
umask 077
cat > "$DIR/casa.env" <<EOF
CASA_ID=$ID
CASA_DIR=$DIR
PUBLIC_HOST=$HOST
CASA_HEAP=512m
APP_IMAGE=$image
EOF
casa_poner_nombre "$DIR/casa.env" "$NOMBRE"
chmod 0600 "$DIR/casa.env"

casa_compose "$ID" compose
cd "$REPO_DIR"

echo "▸ Uniendo la máquina casa-$ID a Tailscale y arrancando la app (unos minutos)…"
TS_AUTHKEY=$authkey "${compose[@]}" up -d --wait --wait-timeout 300 \
  || { echo "No arrancó. Revisa: sudo bash $REPO_DIR/deploy/casa.sh $ID registros" >&2; exit 1; }
unset authkey
# Se vuelve a crear el contenedor de Tailscale sin la llave, para que no quede en su configuración.
# Ya está unido: entra con el estado guardado en su volumen.
"${compose[@]}" up -d --wait --wait-timeout 300 \
  || { echo "No arrancó. Revisa: sudo bash $REPO_DIR/deploy/casa.sh $ID registros" >&2; exit 1; }

# Si ya había una máquina casa-<id> en la red, Tailscale le pone casa-<id>-1 y las passkeys
# quedarían atadas a un nombre equivocado. Mejor detenerse aquí.
got=$(docker exec "casa-$ID-tailscale-1" tailscale status --json | jq -r '.Self.DNSName' | sed 's/\.$//')
if [[ $got != "$HOST" ]]; then
  echo "✗ Tailscale le puso «$got» en vez de «$HOST»." >&2
  echo "  Borra la máquina vieja casa-$ID en el panel de Tailscale (Machines) y la nueva; luego:" >&2
  echo "  sudo bash $REPO_DIR/deploy/casa.sh $ID borrar   y vuelve a crear la casa." >&2
  exit 1
fi

echo
echo "✓ Casa «$ID» («$NOMBRE») lista en https://$HOST"

# Las personas, con su código. Si una falla, las demás se crean igual.
for i in "${!USUARIOS[@]}"; do
  echo
  bash "$REPO_DIR/deploy/casa.sh" "$ID" usuario "${USUARIOS[$i]}" "${PERSONAS[$i]}" \
    || echo "✗ No pude crear a «${USUARIOS[$i]}». Repite:  sudo bash $REPO_DIR/deploy/casa.sh $ID usuario ${USUARIOS[$i]} \"${PERSONAS[$i]}\"" >&2
done

echo
echo "Falta (docs/casas-en-mi-servidor.md):"
[[ ${#USUARIOS[@]} -gt 0 ]] \
  || echo "  • Crear a cada persona:  sudo bash $REPO_DIR/deploy/casa.sh $ID usuario <usuario> \"<Nombre>\""
echo "  • Compartir la máquina en Tailscale (Tailscale no deja hacerlo desde aquí):"
echo "    https://login.tailscale.com/admin/machines → casa-$ID → ⋯ → Share… → Share by email"
if [[ ${#USUARIOS[@]} -gt 0 ]]; then
  echo "    con el correo de: $(IFS=,; echo "${PERSONAS[*]}" | sed 's/,/, /g')"
else
  echo "    con el correo de cada persona."
fi
echo "  • En cada teléfono: Tailscale, aceptar la invitación, abrir https://$HOST y «Tengo un código»."
