#!/usr/bin/env bash
# Restaura un respaldo cifrado. Por defecto en una BD de PRUEBA (casaayg_restore_test), para
# practicar la restauración sin tocar los datos reales (ejercicio 7.4).
#
# Uso:  sudo bash restore.sh <respaldo.dump.age> <archivo-llave-privada-age> [--real] [--casa <id>]
#   La llave privada se copia al servidor solo para esto y se borra al terminar.
#   --casa <id>: una casa de prueba (por defecto, la principal).
set -euo pipefail

[[ $EUID -eq 0 ]] || { echo "Correr con sudo." >&2; exit 1; }
. "$(dirname "$(readlink -f "$0")")/casas.sh"
BACKUP="${1:?respaldo .dump.age}"
KEY="${2:?archivo con la llave privada de age}"
shift 2
TARGET=casaayg_restore_test
ID=principal
while [[ $# -gt 0 ]]; do
  case $1 in
    --real) TARGET=casaayg; shift ;;
    --casa) ID="${2:?falta el nombre de la casa}"; shift 2 ;;
    *) echo "No conozco «$1»." >&2; exit 1 ;;
  esac
done
casa_existe_o_falla "$ID"

cd "$REPO_DIR"
casa_compose "$ID" compose

if [[ $TARGET == casaayg ]]; then
  read -r -p "Esto REEMPLAZA los datos reales de la casa «$ID». Escribe RESTAURAR para seguir: " answer
  [[ $answer == RESTAURAR ]] || exit 1
  "${compose[@]}" stop app
else
  "${compose[@]}" exec -T db dropdb -U postgres --if-exists "$TARGET"
  "${compose[@]}" exec -T db createdb -U postgres -O casaayg_owner "$TARGET"
fi

age --decrypt --identity "$KEY" "$BACKUP" \
  | "${compose[@]}" exec -T db pg_restore -U postgres -d "$TARGET" --clean --if-exists --no-owner --role=casaayg_owner

shred -u "$KEY" 2>/dev/null || rm -f "$KEY"

"${compose[@]}" exec -T db psql -U postgres -d "$TARGET" -c \
  "SELECT (SELECT count(*) FROM casaayg.app_user) AS usuarios,
          (SELECT count(*) FROM casaayg.transaction) AS movimientos,
          (SELECT max(version) FROM casaayg.flyway_schema_history) AS migracion"

[[ $TARGET == casaayg ]] && "${compose[@]}" start app
echo "Restaurado en $TARGET ($ID). La llave privada se borró del servidor."
