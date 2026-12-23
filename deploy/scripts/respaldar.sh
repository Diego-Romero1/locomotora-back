#!/usr/bin/env bash
# Respaldo diario de la base (cron). Lo copia fuera del VPS si RCLONE_DESTINO esta configurado.
source "$(dirname "${BASH_SOURCE[0]}")/comun.sh"

DIAS="$(leer_env RESPALDO_DIAS)"
DIAS="${DIAS:-14}"
[[ "$DIAS" =~ ^[0-9]+$ ]] || morir "RESPALDO_DIAS tiene que ser un numero"
DESTINO="$(leer_env RCLONE_DESTINO)"
ARCHIVO="$RESPALDOS/diario-$(date +%Y%m%d-%H%M%S).dump"

volcar_local "$ARCHIVO"
echo "$(date -Iseconds) respaldo creado: $ARCHIVO ($(du -h "$ARCHIVO" | cut -f1))"

if [[ -n "$DESTINO" ]]; then
  rclone copy "$ARCHIVO" "$DESTINO"
  echo "$(date -Iseconds) copiado a $DESTINO"
else
  echo "AVISO: RCLONE_DESTINO esta vacio, el respaldo solo existe en este VPS." >&2
fi

# Solo borra los diarios viejos de este VPS; los de la migracion y los remotos no se tocan.
find "$RESPALDOS" -maxdepth 1 -name 'diario-*.dump' -mtime "+$DIAS" -delete
