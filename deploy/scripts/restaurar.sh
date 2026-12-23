#!/usr/bin/env bash
# Reemplaza la base del VPS por un respaldo: ./scripts/restaurar.sh respaldos/diario-XXXX.dump
[[ -n "${1:-}" && -f "$1" ]] || { echo "Uso: $0 <archivo.dump>" >&2; exit 1; }
ARCHIVO="$(realpath "$1")"
source "$(dirname "${BASH_SOURCE[0]}")/comun.sh"

levantar_postgres
en_postgres pg_restore --list < "$ARCHIVO" > /dev/null || morir "el archivo no es un respaldo valido"

echo "Se va a reemplazar TODA la base del VPS por: $ARCHIVO"
read -r -p "Escribe RESTAURAR para continuar: " RESPUESTA
[[ "$RESPUESTA" == "RESTAURAR" ]] || morir "cancelado, no se cambio nada"

docker compose stop backend
if base_tiene_tablas; then
  paso "Guardando la base actual"
  volcar_local "$RESPALDOS/vps-antes-$(date +%Y%m%d-%H%M%S).dump"
fi
paso "Restaurando"
restaurar_en_vacio "$ARCHIVO"
docker compose up -d
esperar_backend
