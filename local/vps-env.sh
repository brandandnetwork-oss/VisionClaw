#!/usr/bin/env bash
# Prepara las variables para el proyecto "visionclaw" del VPS a partir de
# local/visionclaw.env y las copia al portapapeles (no se muestran en pantalla).
set -euo pipefail
LOCAL="$(cd "$(dirname "$0")" && pwd)"
tmp="$(mktemp)"
sed -e 's/\r$//' -e 's/^[[:space:]]*//' -e 's/[[:space:]]*=[[:space:]]*/=/' \
    -e "s/=[\"']\(.*\)[\"'][[:space:]]*$/=\1/" "$LOCAL/visionclaw.env" > "$tmp"
set -a; . "$tmp"; set +a; rm -f "$tmp"
[ -f "$LOCAL/.service-token" ] || openssl rand -hex 20 > "$LOCAL/.service-token"
{
  echo "TRAEFIK_HOST=srv1533719.hstgr.cloud"
  echo "ANTHROPIC_API_KEY=$ANTHROPIC_API_KEY"
  echo "GOOGLE_API_KEY=$GOOGLE_API_KEY"
  echo "OPENAI_API_KEY=${OPENAI_API_KEY:-}"
  echo "LIVEKIT_URL=$LIVEKIT_URL"
  echo "LIVEKIT_API_KEY=$LIVEKIT_API_KEY"
  echo "LIVEKIT_API_SECRET=$LIVEKIT_API_SECRET"
  echo "ACCESS_CODE=$ACCESS_CODE"
  echo "GATEWAY_SERVICE_TOKEN=$(cat "$LOCAL/.service-token")"
} | pbcopy
echo "Listo: las variables del servidor están copiadas en el portapapeles (9 líneas)."
