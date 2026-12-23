# Reemplaza al backend en Render despues de migrar: reenvia https://locomotora-back.onrender.com al VPS para las
# apps que todavia tienen la direccion vieja. Necesita la variable VPS_URL. Guia: docs/MIGRACION_VPS.md
FROM caddy:2-alpine
COPY Caddyfile /etc/caddy/Caddyfile
