#!/usr/bin/env bash
# Funciones comunes para la casa principal y las casas de prueba (docs/casas-en-mi-servidor.md).
# No se corre solo: lo cargan los otros scripts con  . /opt/casa-ayg/deploy/casas.sh
#
# «principal» es la casa de siempre (compose.yaml, /etc/casa-ayg/casa-ayg.env, casa-ayg.<red>.ts.net).
# Cada casa de prueba vive en /etc/casa-ayg/casas/<id>/ y usa compose.casa.yaml.

REPO_DIR=/opt/casa-ayg
CASAS_DIR=/etc/casa-ayg/casas
PRINCIPAL_ENV=/etc/casa-ayg/casa-ayg.env

# Nombre corto de una casa: minúsculas y números, empieza con letra, 2 a 20 caracteres.
# «ayg» y «principal» están reservados (chocarían con la casa principal).
casa_valida() {
  [[ $1 =~ ^[a-z][a-z0-9]{1,19}$ && $1 != ayg && $1 != principal ]]
}

# Nombre con que se ve la app de una casa (pantalla de inicio, portada, passkey): 2 a 24 letras,
# números, espacios, «&», «.» o «-». Lo mismo que acepta HouseName.java.
casa_nombre_valido() {
  local LC_ALL=C.UTF-8  # tildes y ñ cuentan como letras, aunque sudo no traiga el idioma
  [[ ${#1} -ge 2 && ${#1} -le 24 && $1 =~ ^[[:alnum:]\ \&.-]+$ ]]
}

# Escribe CASA_NOMBRE en el archivo de entorno (entre comillas simples: docker compose no lo interpreta).
casa_poner_nombre() {
  sed -i '/^CASA_NOMBRE=/d' "$1"
  printf "CASA_NOMBRE='%s'\n" "$2" >> "$1"
}

# Usuario de una persona: minúsculas, sin espacios ni tildes (p. ej. sofia).
casa_usuario_valido() {
  [[ $1 =~ ^[a-z][a-z0-9._-]{1,29}$ ]]
}

# Nombre que la persona ve en la app (p. ej. Sofía): hasta 40 letras, sin comillas simples.
casa_persona_valida() {
  local LC_ALL=C.UTF-8
  [[ -n $1 && ${#1} -le 40 && $1 != *"'"* ]]
}

# Las casas de prueba que existen, una por línea.
casas_lista() {
  local f
  for f in "$CASAS_DIR"/*/casa.env; do
    [[ -f $f ]] && basename "$(dirname "$f")"
  done
  return 0
}

# Archivo de entorno de una casa («principal» o un id).
casa_env() {
  if [[ $1 == principal ]]; then echo "$PRINCIPAL_ENV"; else echo "$CASAS_DIR/$1/casa.env"; fi
}

# Contenedor de la app de una casa.
casa_contenedor_app() {
  if [[ $1 == principal ]]; then echo casa-ayg-app-1; else echo "casa-$1-app-1"; fi
}

# Llena el arreglo cuyo nombre se pasa con el comando de docker compose de esa casa.
#   casa_compose mami cmd; "${cmd[@]}" ps
casa_compose() {
  local -n _out=$2
  if [[ $1 == principal ]]; then
    _out=(docker compose --env-file "$PRINCIPAL_ENV" -f "$REPO_DIR/deploy/compose.yaml")
  else
    _out=(docker compose -p "casa-$1" --env-file "$CASAS_DIR/$1/casa.env" -f "$REPO_DIR/deploy/compose.casa.yaml")
  fi
}

# Comprueba que la casa existe; si no, termina con un mensaje claro.
casa_existe_o_falla() {
  [[ $1 == principal ]] && return 0
  casa_valida "$1" || { echo "«$1» no es un nombre de casa válido." >&2; exit 1; }
  [[ -f $CASAS_DIR/$1/casa.env ]] || {
    echo "No existe la casa «$1». Las que hay: $(casas_lista | tr '\n' ' ')" >&2
    exit 1
  }
}

# Genera los secretos de una casa de prueba (una sola vez; no pisa los que ya existen).
# Mismos permisos que setup-server.sh: postgres (uid 999) lee los de la BD; la app (gid 10001) lo suyo.
casa_generar_secretos() {
  local s=$1/secrets name key
  install -d -m 0700 -o root -g root "$1" "$s"
  for name in db_superuser_password db_owner_password db_app_password tax_id_key gmail_token_key; do
    [[ -s $s/$name ]] || { openssl rand -hex 32 | tr -d '\n' > "$s/$name"; }
  done
  if [[ ! -s $s/vapid_private_key ]]; then
    key=$(openssl ecparam -name prime256v1 -genkey -noout)
    printf '%s\n' "$key" | openssl pkcs8 -topk8 -nocrypt -outform DER | base64 -w0 > "$s/vapid_private_key"
    printf '%s\n' "$key" | openssl ec -pubout -outform DER 2>/dev/null | base64 -w0 > "$s/vapid_public_key"
    unset key
  fi
  # El buzón de facturas queda apagado (archivo vacío) hasta que alguien ponga el JSON de Google.
  [[ -e $s/google_oauth_client ]] || : > "$s/google_oauth_client"
  chown 999:999   "$s/db_superuser_password" && chmod 0400 "$s/db_superuser_password"
  chown 999:10001 "$s/db_owner_password" "$s/db_app_password"
  chmod 0440      "$s/db_owner_password" "$s/db_app_password"
  chown root:10001 "$s/vapid_private_key" "$s/vapid_public_key" "$s/tax_id_key" \
                   "$s/gmail_token_key" "$s/google_oauth_client"
  chmod 0440       "$s/vapid_private_key" "$s/vapid_public_key" "$s/tax_id_key" \
                   "$s/gmail_token_key" "$s/google_oauth_client"
}
