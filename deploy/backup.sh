#!/usr/bin/env bash
# Respaldo cifrado de la BD → Google Drive. Lo corre un timer de systemd todos los días.
#   1. pg_dump dentro del contenedor (formato custom, comprimido).
#   2. Se cifra con age usando SOLO la llave pública: el servidor puede cifrar pero no
#      descifrar. La llave privada vive fuera del servidor (tu gestor de contraseñas).
#   3. Se sube a Google Drive con rclone (scope drive.file: solo ve lo que él mismo creó).
# El dump en claro nunca toca el disco: va por un pipe directo al cifrado.
#
# Uso:  backup.sh              la casa principal y todas las casas de prueba
#       backup.sh <id>         solo esa casa («principal» o una de prueba)
set -euo pipefail

. "$(dirname "$(readlink -f "$0")")/casas.sh"
RCLONE_CONF=/etc/casa-ayg/rclone.conf

# Sin argumento: cada casa en su propio proceso, para que una que falle no deje sin respaldo a
# las demás. Al final falla si alguna falló (y el timer lo marca).
if [[ $# -eq 0 ]]; then
  fallas=()
  for id in principal $(casas_lista); do
    bash "$0" "$id" || fallas+=("$id")
  done
  [[ ${#fallas[@]} -eq 0 ]] || { echo "Falló el respaldo de: ${fallas[*]}" >&2; exit 1; }
  exit 0
fi

ID=$1
casa_existe_o_falla "$ID"
if [[ $ID == principal ]]; then
  RECIPIENTS=/etc/casa-ayg/backup-recipients.txt
  REMOTE=gdrive:casa-ayg-respaldos
  DIR=/var/backups/casa-ayg
  PREFIX=casa-ayg
else
  RECIPIENTS=$CASAS_DIR/$ID/backup-recipients.txt
  REMOTE=gdrive:casa-ayg-respaldos-casas/$ID
  DIR=/var/backups/casa-ayg-casas/$ID
  PREFIX=casa-$ID
fi

[[ -s $RECIPIENTS ]] || { echo "Falta $RECIPIENTS (llave pública de age)." >&2; exit 1; }
install -d -m 0700 "$DIR"

stamp=$(date -u +%Y%m%dT%H%M%SZ)
file="$DIR/$PREFIX-$stamp.dump.age"
umask 077

casa_compose "$ID" compose
cd "$REPO_DIR"
"${compose[@]}" exec -T db pg_dump -U postgres -d casaayg --format=custom \
  | age --encrypt --recipients-file "$RECIPIENTS" > "$file.tmp"
mv "$file.tmp" "$file"

rclone --config "$RCLONE_CONF" copy "$file" "$REMOTE"

# Retención: 14 días en el servidor, 90 en Drive.
find "$DIR" -maxdepth 1 -name "$PREFIX-*.dump.age" -mtime +14 -delete
rclone --config "$RCLONE_CONF" delete --min-age 90d "$REMOTE"

echo "Respaldo ($ID): $(basename "$file") ($(stat -c %s "$file") bytes)"
