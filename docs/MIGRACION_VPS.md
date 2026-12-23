# Migrar de Render + Neon a un VPS

Backend, PostgreSQL y HTTPS en un solo servidor. Expo sigue compilando el APK y repartiendo actualizaciones.
Los archivos están en `deploy/`. En los ejemplos, cambia `api.tudominio.com` y `IP_DEL_VPS` por los tuyos.

| Archivo | Para qué |
|---|---|
| `docker-compose.yml`, `Caddyfile`, `.env.example` | los tres servicios en producción |
| `scripts/preparar-servidor.sh` | configura un Ubuntu 24.04 nuevo |
| `scripts/migrar-desde-neon.sh` | copia Neon al VPS y compara cada tabla |
| `scripts/respaldar.sh`, `scripts/restaurar.sh` | respaldo diario y recuperación |
| `render-proxy/` | reemplaza al backend en Render para las apps con la dirección vieja |

## 1. Contratar
1. VPS con **Ubuntu 24.04** y 2 GB de RAM como mínimo (recomendado 4 GB), en Brasil si el proveedor lo ofrece.
2. Un dominio, con un registro DNS **A**: `api` → `IP_DEL_VPS`. Si usas Cloudflare, déjalo en "DNS only".

## 2. Preparar el servidor
Desde tu PC, carga tu clave SSH (si no tienes, créala antes con `ssh-keygen -t ed25519`) y ejecuta el script:

```bash
ssh-copy-id root@IP_DEL_VPS
```
```bash
scp deploy/scripts/preparar-servidor.sh root@IP_DEL_VPS:/root/ && ssh -t root@IP_DEL_VPS 'bash /root/preparar-servidor.sh'
```

Antes de cerrar nada, comprueba en otra terminal que puedes entrar con `ssh root@IP_DEL_VPS`.

## 3. Descargar el código en el VPS
Sube antes a GitHub todos los commits del backend. El repositorio es privado, así que el VPS necesita una clave de solo lectura:

```bash
ssh-keygen -t ed25519 -f ~/.ssh/id_ed25519 -N "" && cat ~/.ssh/id_ed25519.pub
```

Pega esa línea en GitHub → `locomotora-back` → Settings → Deploy keys (sin permiso de escritura). Luego:

```bash
git clone git@github.com:Diego-Romero1/locomotora-back.git /opt/locomotora
```
```bash
cd /opt/locomotora/deploy && cp .env.example .env && chmod 600 .env && nano .env
```

Completa el `.env` con los valores de Render → Environment. `LOCOMOTORA_JWT_SECRET` tiene que ser **el mismo**.
Si en Render definiste otras variables `LOCOMOTORA_*`, agrégalas también en `docker-compose.yml`.
No copies `SPRING_DATASOURCE_*`, `SERVER_TOMCAT_*`, `PORT` ni `LOCOMOTORA_CRON_SECRET`.

## 4. Ensayo (los usuarios no notan nada)

```bash
cd /opt/locomotora/deploy && ./scripts/migrar-desde-neon.sh
```

Copia Neon, compara filas y contenido de cada tabla y arranca el backend. Los recordatorios quedan apagados para
no avisar dos veces. Después comprueba:
- `https://api.tudominio.com/actuator/health` responde `{"status":"UP"}` con candado válido.
- Puedes entrar con tu cuenta desde la app en desarrollo:
  `EXPO_PUBLIC_API_URL=https://api.tudominio.com npx expo start` (carpeta `locomotora-frontend`).

Lo que cargues en el ensayo se descarta. Puedes repetirlo las veces que quieras.

## 5. Corte definitivo
Hazlo en un horario sin uso. La app muestra "El servidor está en mantenimiento" mientras dura.

1. En el VPS, detén el backend del ensayo para que nadie escriba en él:
   ```bash
   cd /opt/locomotora/deploy && docker compose stop backend
   ```
2. En Render, en el servicio actual:
   - Environment: agrega `VPS_URL` = `https://api.tudominio.com` (sin barra final). No borres las demás variables.
   - Settings: *Dockerfile Path* = `deploy/render-proxy/Dockerfile` y *Docker Build Context Directory* = `deploy/render-proxy`.
   - Despliega y espera a que figure **Live**. Desde ese momento el backend viejo ya no escribe en Neon.
3. En el VPS:
   ```bash
   cd /opt/locomotora/deploy && ./scripts/migrar-desde-neon.sh --final
   ```
   Se detiene si Render sigue conectado a Neon o si alguna tabla no coincide. Si termina bien, enciende los
   recordatorios y queda bloqueado para no pisar datos nuevos.
4. Prueba la app instalada, sin actualizarla: ya funciona contra el VPS a través del proxy.
5. Borra el valor de `NEON_DATABASE_URL` en `deploy/.env`.

## 6. Pasar la app a la nueva dirección
En `locomotora-frontend`, reemplaza `https://locomotora-back.onrender.com` por `https://api.tudominio.com` en
`eas.json` y en el script `update:app` de `package.json`. Publica:

```bash
npm run update:app -- "Nuevo servidor"
```

Solo la reciben los APK con la misma versión que `app.json`. Los anteriores (1.0.0) siguen por el proxy de Render
hasta instalar un APK nuevo, así que no borres ese servicio mientras queden usuarios con ellos. El proxy también se
duerme tras 15 min sin uso, pero no tiene que arrancar Spring.

## 7. Respaldos
1. Configura un destino fuera del VPS (Google Drive, Backblaze B2, etc.) con `rclone config` y ponlo en
   `RCLONE_DESTINO`, por ejemplo `gdrive:locomotora-respaldos`.
2. Pruébalo con `./scripts/respaldar.sh` y confirma que el archivo aparece en el destino.
3. Prográmalo con `crontab -e` (la hora es la del servidor, normalmente UTC):
   ```
   0 7 * * * /opt/locomotora/deploy/scripts/respaldar.sh >> /var/log/locomotora-respaldo.log 2>&1
   ```

En el VPS se guardan 14 días. En el destino remoto no se borra nada: límpialo de vez en cuando.
Para recuperar: `./scripts/restaurar.sh respaldos/ARCHIVO.dump`. Antes guarda la base actual.

## 8. Limpieza
- Si creaste el cron externo de recordatorios (cron-job.org), elimínalo: el servidor ya no se duerme.
- Conserva Neon 2-4 semanas. Los `.dump` de `deploy/respaldos/` tienen datos personales: no los compartas.

## Volver atrás
- **Antes de `--final`:** en Render restaura *Dockerfile Path* = `./Dockerfile` y el contexto = `.`, y despliega. Neon no cambió.
- **Después de `--final`:** lo mismo funciona, pero lo cargado en el VPS desde el corte no está en Neon y habría que copiarlo antes.

## Uso diario (en `/opt/locomotora/deploy`)
- Publicar cambios del backend: `git pull && docker compose up -d --build`
- Ver registros: `docker compose logs -f --tail 100 backend`
- Consola SQL: `docker compose exec postgres psql -U locomotora -d locomotora`
