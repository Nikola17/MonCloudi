#!/usr/bin/env bash
set -euo pipefail

echo "=== Installateur MonCloudi pour Samsung Smart TV (TizenOS) ==="
TV_IP="${1:-}"
WGT_PATH="${2:-./MonCloudi-samsung-tizen.wgt}"
CERT_PROFILE="${3:-}"

if [ -z "$TV_IP" ]; then
  read -r -p "Adresse IP de votre TV Samsung (ex: 192.168.1.42) : " TV_IP
fi

if [ ! -f "$WGT_PATH" ]; then
  echo "Telechargement de MonCloudi-samsung-tizen.wgt depuis GitHub..."
  WGT_PATH="/tmp/MonCloudi-samsung-tizen.wgt"
  curl -fL "https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt" -o "$WGT_PATH"
fi

export PATH="$HOME/tizen-studio/tools:$HOME/tizen-studio/tools/ide/bin:$PATH"
if ! command -v sdb >/dev/null 2>&1 || ! command -v tizen >/dev/null 2>&1; then
  echo "Tizen Studio CLI introuvable."
  echo "Installez Tizen Studio (https://developer.tizen.org/development/tizen-studio/download) ou utilisez TizenBrew."
  exit 1
fi

echo "Connexion a la TV Samsung ${TV_IP}..."
sdb connect "${TV_IP}:26101"
sdb devices

WORK_DIR="/tmp/moncloudi-wgt-extract"
rm -rf "$WORK_DIR"
mkdir -p "$WORK_DIR"
unzip -q "$WGT_PATH" -d "$WORK_DIR"

if [ -n "$CERT_PROFILE" ]; then
  tizen package -t wgt -s "$CERT_PROFILE" -- "$WORK_DIR"
else
  tizen package -t wgt -- "$WORK_DIR"
fi

SIGNED_WGT="$(ls "$WORK_DIR"/*.wgt | head -n 1)"
tizen install -n "$(basename "$SIGNED_WGT")" -t "${TV_IP}:26101" -- "$WORK_DIR"
echo "MonCloudi est installe sur votre TV Samsung !"
