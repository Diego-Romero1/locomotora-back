#!/usr/bin/env bash
# Funciones compartidas. No se ejecuta directamente.
set -euo pipefail
umask 077

DEPLOY_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$DEPLOY_DIR"
ENV_FILE="$DEPLOY_DIR/.env"
RESPALDOS="$DEPLOY_DIR/respaldos"

paso() { printf '\n==> %s\n' "$*"; }
morir() { printf '\nERROR: %s\n' "$*" >&2; exit 1; }

[[ -f "$ENV_FILE" ]] || morir "no existe $ENV_FILE (copia .env.example como .env)"
mkdir -p "$RESPALDOS"

# Lee una variable del .env sin ejecutarlo.
leer_env() {
  local valor
  valor="$(grep -E "^$1=" "$ENV_FILE" | tail -n 1 | cut -d= -f2- | tr -d '\r' || true)"
  if [[ "$valor" == \'*\' || "$valor" == \"*\" ]]; then valor="${valor:1:${#valor}-2}"; fi
  printf '%s' "$valor"
}

poner_env() {
  if grep -qE "^$1=" "$ENV_FILE"; then
    sed -i "s|^$1=.*|$1=$2|" "$ENV_FILE"
  else
    printf '\n%s=%s\n' "$1" "$2" >> "$ENV_FILE"
  fi
}

en_postgres() { docker compose exec -T postgres "$@"; }

levantar_postgres() { docker compose up -d --wait postgres; }

base_tiene_tablas() {
  [[ "$(en_postgres psql -U locomotora -d locomotora -Atc \
    "SELECT count(*) FROM pg_tables WHERE schemaname = 'public'")" != "0" ]]
}

# Guarda la base del VPS en el archivo indicado y comprueba que el respaldo se puede leer.
volcar_local() {
  en_postgres pg_dump -U locomotora -d locomotora -Fc --no-owner --no-acl > "$1.tmp"
  en_postgres pg_restore --list < "$1.tmp" > /dev/null
  mv "$1.tmp" "$1"
}

# Reemplaza la base del VPS por el contenido del archivo. El backend tiene que estar detenido.
restaurar_en_vacio() {
  en_postgres dropdb -U locomotora --maintenance-db=postgres --if-exists --force locomotora
  en_postgres createdb -U locomotora --maintenance-db=postgres locomotora
  en_postgres pg_restore -U locomotora -d locomotora --no-owner --no-acl --exit-on-error --single-transaction < "$1"
  en_postgres psql -U locomotora -d locomotora -qc "ANALYZE"
}

esperar_backend() {
  paso "Esperando a que el backend responda"
  local i salud
  for ((i = 0; i < 60; i++)); do
    salud="$(docker compose exec -T caddy wget -qO- http://backend:8080/actuator/health 2>/dev/null || true)"
    if [[ "$salud" == *'"UP"'* ]]; then
      echo "Backend listo."
      return
    fi
    sleep 3
  done
  morir "el backend no respondio en 3 minutos. Revisa: docker compose logs --tail 100 backend"
}
