#!/usr/bin/env bash
# Prepara un VPS nuevo con Ubuntu 24.04: actualizaciones, swap, firewall, Docker y SSH solo con clave.
# Se ejecuta una vez como root.
set -euo pipefail
[[ $EUID -eq 0 ]] || { echo "Ejecutalo como root" >&2; exit 1; }
export DEBIAN_FRONTEND=noninteractive

apt-get update
apt-get -y upgrade
apt-get -y install ca-certificates curl git ufw unattended-upgrades rclone bsdextrautils cron
systemctl enable --now unattended-upgrades cron

if [[ -z "$(swapon --show)" ]]; then
  fallocate -l 2G /swapfile
  chmod 600 /swapfile
  mkswap /swapfile
  swapon /swapfile
  grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

ufw allow OpenSSH
ufw allow 80/tcp
ufw allow 443/tcp
ufw allow 443/udp
ufw --force enable

if ! command -v docker > /dev/null; then
  curl -fsSL https://get.docker.com -o /tmp/instalar-docker.sh
  sh /tmp/instalar-docker.sh
  rm /tmp/instalar-docker.sh
fi

# Sin una clave SSH cargada, desactivar la contrasena te dejaria afuera.
if [[ -s /root/.ssh/authorized_keys ]]; then
  printf 'PasswordAuthentication no\nKbdInteractiveAuthentication no\n' > /etc/ssh/sshd_config.d/00-locomotora.conf
  mkdir -p /run/sshd
  sshd -t
  systemctl reload ssh
  echo "SSH: solo con clave. Antes de cerrar esta sesion, prueba entrar desde otra terminal."
else
  echo "AVISO: root no tiene clave SSH; la contrasena sigue activa. Cargala con ssh-copy-id y repite el script."
fi
docker compose version
