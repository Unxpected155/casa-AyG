#!/usr/bin/env bash
# Atender una casa de este servidor (la principal o una de prueba). Guía: docs/casas-en-mi-servidor.md.
#
# Uso:  sudo bash /opt/casa-ayg/deploy/casa.sh <id|principal> <qué>
#   lista                         las casas de prueba que hay (sin <id>:  casa.sh lista)
#   estado                        contenedores, versión y dirección
#   usuario <usuario> "<Nombre>"  crea a una persona y muestra su código de inscripción (24 h)
#   codigo <usuario>              código de inscripción nuevo para alguien que ya existe (perdió
#                                 sus dispositivos y sus códigos, o no usó el primero a tiempo)
#   nombre "<Nombre de la app>"   cambia el nombre con que se ve la app (pantalla de inicio,
#                                 portada, passkey); reinicia la app un momento
#   registros                     las últimas 100 líneas de la app
#   respaldo                      un respaldo cifrado ahora
#   borrar                        (solo casas de prueba) borra la casa y TODOS sus datos del servidor;
#                                 antes hace un respaldo. Pide escribir el nombre de la casa.
set -euo pipefail

[[ $EUID -eq 0 ]] || { echo "Córrelo con sudo." >&2; exit 1; }
. "$(dirname "$(readlink -f "$0")")/casas.sh"

if [[ ${1:-} == lista ]]; then
  echo "principal"
  casas_lista
  exit 0
fi

ID="${1:-}"; QUE="${2:-}"
[[ -n $ID && -n $QUE ]] || { sed -n '4,16p' "$0" | sed 's/^# \{0,1\}//' >&2; exit 1; }
casa_existe_o_falla "$ID"
casa_compose "$ID" compose
cd "$REPO_DIR"

case $QUE in
  estado)
    "${compose[@]}" ps
    grep -E '^(PUBLIC_HOST|APP_IMAGE|CASA_NOMBRE)=' "$(casa_env "$ID")"
    ;;
  usuario)
    usuario="${3:-}"; nombre="${4:-}"
    casa_usuario_valido "$usuario" \
      || { echo "El usuario va en minúsculas, sin espacios ni tildes (p. ej. lucia)." >&2; exit 1; }
    casa_persona_valida "$nombre" \
      || { echo "Falta el nombre a mostrar (hasta 40 letras, sin comillas), p. ej. \"Lucía\"." >&2; exit 1; }
    echo "Código de inscripción de $nombre (vence en 24 h; en persona o por WhatsApp, mejor como foto de «ver una vez»):"
    "${compose[@]}" exec -T db psql -U casaayg_owner -d casaayg -tA \
      -v ON_ERROR_STOP=1 -v u="$usuario" -v n="$nombre" <<'SQL'
SELECT admin_create_user(:'u', :'n');
SQL
    ;;
  codigo)
    usuario="${3:-}"
    [[ $usuario =~ ^[a-z][a-z0-9._-]{1,29}$ ]] || { echo "Falta el usuario (p. ej. lucia)." >&2; exit 1; }
    echo "Código de inscripción nuevo de «$usuario» (vence en 24 h; el anterior deja de servir; en persona o por WhatsApp):"
    "${compose[@]}" exec -T db psql -U casaayg_owner -d casaayg -tA \
      -v ON_ERROR_STOP=1 -v u="$usuario" <<'SQL'
SELECT admin_new_enrollment_code(:'u');
SQL
    ;;
  nombre)
    nombre=$(echo "${3:-}" | xargs)
    casa_nombre_valido "$nombre" \
      || { echo "El nombre lleva de 2 a 24 letras, números, espacios, «&», «.» o «-», p. ej. \"Casa de Mami\"." >&2; exit 1; }
    casa_poner_nombre "$(casa_env "$ID")" "$nombre"
    "${compose[@]}" up -d --wait --wait-timeout 300 app
    echo "✓ La app de «$ID» ahora se llama «$nombre»."
    echo "  En los teléfonos: quitar el ícono de la pantalla de inicio y volver a agregarlo para ver el nombre nuevo."
    ;;
  registros)
    docker logs --tail 100 "$(casa_contenedor_app "$ID")"
    ;;
  respaldo)
    bash "$REPO_DIR/deploy/backup.sh" "$ID"
    ;;
  borrar)
    [[ $ID != principal ]] || { echo "La casa principal no se borra con este script." >&2; exit 1; }
    echo "Esto borra la casa «$ID» y TODOS sus datos de este servidor (los respaldos en Drive quedan)."
    read -r -p "Escribe el nombre de la casa para seguir: " answer
    [[ $answer == "$ID" ]] || { echo "No coincide. No se borró nada." >&2; exit 1; }
    if "${compose[@]}" ps --status running --services 2>/dev/null | grep -qx db; then
      bash "$REPO_DIR/deploy/backup.sh" "$ID" || { echo "El respaldo falló. No se borró nada." >&2; exit 1; }
    fi
    "${compose[@]}" down --volumes --remove-orphans
    rm -rf "${CASAS_DIR:?}/$ID"
    echo "✓ Casa «$ID» borrada. Borra también la máquina casa-$ID en el panel de Tailscale (Machines)."
    ;;
  *)
    echo "No conozco «$QUE». Opciones: estado, usuario, codigo, nombre, registros, respaldo, borrar." >&2
    exit 1
    ;;
esac
