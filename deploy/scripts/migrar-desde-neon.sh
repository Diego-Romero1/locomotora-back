#!/usr/bin/env bash
# Copia la base de Neon al VPS y compara todas las tablas. En Neon solo lee.
#   ./scripts/migrar-desde-neon.sh           ensayo: se puede repetir las veces que haga falta
#   ./scripts/migrar-desde-neon.sh --final   corte definitivo, con el backend de Render ya reemplazado
source "$(dirname "${BASH_SOURCE[0]}")/comun.sh"

FINAL=false
case "${1:-}" in
  "") ;;
  --final) FINAL=true ;;
  *) morir "opcion desconocida: $1" ;;
esac

MARCA="$DEPLOY_DIR/.migracion-final"
[[ ! -e "$MARCA" ]] || morir "la migracion final ya se hizo ($(cat "$MARCA")). Repetirla borraria los datos nuevos del VPS."

NEON_DATABASE_URL="$(leer_env NEON_DATABASE_URL)"
[[ -n "$NEON_DATABASE_URL" ]] || morir "falta NEON_DATABASE_URL en deploy/.env"
[[ "$NEON_DATABASE_URL" != *-pooler.* ]] || morir "usa la cadena de Neon SIN pooler (desactiva Connection pooling)"
export NEON_DATABASE_URL

# La URL viaja como variable de entorno para que no aparezca en la lista de procesos del VPS.
# shellcheck disable=SC2016
en_neon() { docker compose exec -T -e NEON_DATABASE_URL -e PGTZ=UTC postgres sh -c "$1"; }

# Por cada tabla: nombre|filas|huella del contenido.
read -r -d '' SQL_HUELLAS <<'SQL' || true
SELECT format(
  'SELECT %L, count(*), md5(coalesce(string_agg(md5(t::text), '''' ORDER BY md5(t::text) COLLATE "C"), '''')) FROM public.%I t',
  tablename, tablename)
FROM pg_tables WHERE schemaname = 'public' ORDER BY tablename COLLATE "C"
\gexec
SQL

SELLO="$(date +%Y%m%d-%H%M%S)"
VOLCADO="$RESPALDOS/neon-$SELLO.dump"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

paso "Deteniendo el backend del VPS"
docker compose stop backend
levantar_postgres

if $FINAL; then
  paso "Comprobando que nadie este usando Neon"
  # shellcheck disable=SC2016
  CONEXIONES="$(en_neon 'psql "$NEON_DATABASE_URL" -v ON_ERROR_STOP=1 -Atc "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND application_name LIKE '"'PostgreSQL JDBC%'"'"')"
  [[ "$CONEXIONES" == "0" ]] || morir "hay $CONEXIONES conexiones de un backend en Neon. Render sigue activo: espera a que el proxy figure como Live y repite."
fi

if base_tiene_tablas; then
  paso "Guardando la base actual del VPS"
  volcar_local "$RESPALDOS/vps-antes-$SELLO.dump"
fi

paso "Copiando Neon"
# shellcheck disable=SC2016
en_neon 'pg_dump "$NEON_DATABASE_URL" -Fc --no-owner --no-acl --exclude-schema=neon_auth --exclude-extension=neon' > "$VOLCADO.tmp"
mv "$VOLCADO.tmp" "$VOLCADO"
echo "Guardado en $VOLCADO ($(du -h "$VOLCADO" | cut -f1))"

paso "Restaurando en el VPS"
restaurar_en_vacio "$VOLCADO"

paso "Comparando todas las tablas"
# shellcheck disable=SC2016
en_neon 'psql "$NEON_DATABASE_URL" -v ON_ERROR_STOP=1 -qAt' <<< "$SQL_HUELLAS" > "$TMP/neon"
docker compose exec -T -e PGTZ=UTC postgres psql -U locomotora -d locomotora -v ON_ERROR_STOP=1 -qAt \
  <<< "$SQL_HUELLAS" > "$TMP/vps"
[[ -s "$TMP/neon" ]] || morir "Neon no devolvio tablas: revisa el nombre de la base en NEON_DATABASE_URL"
cut -d'|' -f1,2 "$TMP/vps" | column -t -s'|'

if cmp -s "$TMP/neon" "$TMP/vps"; then
  echo "OK: las $(wc -l < "$TMP/vps") tablas son identicas en Neon y en el VPS."
else
  echo "Tablas con diferencias (tabla|filas|huella; < Neon, > VPS):"
  diff "$TMP/neon" "$TMP/vps" || true
  if $FINAL; then
    morir "los datos no coinciden. El backend del VPS queda detenido y Neon esta intacto."
  fi
  echo "AVISO: en un ensayo puede pasar si alguien uso la app durante la copia. Repitelo para confirmar."
fi

if $FINAL; then
  # Desde aqui el VPS puede recibir datos nuevos: se bloquea otra copia desde Neon.
  date -Iseconds > "$MARCA"
  poner_env LOCOMOTORA_REMINDERS_ENABLED true
  poner_env LOCOMOTORA_YOUTUBE_FILL_ENABLED true
fi

paso "Arrancando el backend"
docker compose up -d --build
esperar_backend

if $FINAL; then
  paso "Migracion final completa. Prueba la app y borra NEON_DATABASE_URL de deploy/.env."
else
  paso "Ensayo completo. Los usuarios siguen en Render y Neon; lo que cargues aqui se descarta en el corte."
fi
