#!/usr/bin/env bash
# Copia al portapapeles, de una en una, las claves del proyecto "visionclaw"
# del VPS (para pegarlas en hPanel > Docker > visionclaw > Entorno).
# No muestra ningún valor en pantalla.
set -euo pipefail
LOCAL="$(cd "$(dirname "$0")" && pwd)"
tmp="$(mktemp)"
sed -e 's/\r$//' -e 's/^[[:space:]]*//' -e 's/[[:space:]]*=[[:space:]]*/=/' \
    -e "s/=[\"']\(.*\)[\"'][[:space:]]*$/=\1/" "$LOCAL/visionclaw.env" > "$tmp"
set -a; . "$tmp"; set +a; rm -f "$tmp"
[ -f "$LOCAL/.service-token" ] || openssl rand -hex 20 > "$LOCAL/.service-token"
GATEWAY_SERVICE_TOKEN="$(tr -d '[:space:]' < "$LOCAL/.service-token")"
n=0
for name in ANTHROPIC_API_KEY GOOGLE_API_KEY LIVEKIT_URL LIVEKIT_API_KEY \
            LIVEKIT_API_SECRET ACCESS_CODE GATEWAY_SERVICE_TOKEN; do
  n=$((n+1))
  printf '%s' "${!name:-}" | pbcopy
  echo
  echo "($n/7) Copiado el valor de $name."
  echo "      Pégalo (Cmd+V) en la casilla Valor de la fila $name y vuelve aquí."
  read -r -p "      Pulsa Enter para copiar el siguiente... " _
done
printf '' | pbcopy
echo
echo "Listo. Ya puedes pulsar Implementar en Hostinger."
