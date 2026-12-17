#!/usr/bin/env bash
# Arranca el gateway y el agente de voz de VisionClaw en este Mac.
# Uso: ./local/start.sh   (Ctrl+C para pararlo todo)
set -euo pipefail
trap 'echo "ERROR en la línea $LINENO. Copia lo de arriba y pásaselo a Claude." >&2' ERR

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LOCAL="$ROOT/local"
ENV_FILE="$LOCAL/visionclaw.env"
PORT=8788

say() { printf '\n\033[1;36m==> %s\033[0m\n' "$*"; }
die() { printf '\n\033[1;31mERROR: %s\033[0m\n' "$*" >&2; exit 1; }

# --- 1. Claves -------------------------------------------------------------
[ -f "$ENV_FILE" ] || die "Falta $ENV_FILE. Cópialo desde visionclaw.env.example y rellénalo."
# Limpia saltos de línea de Windows, espacios y comillas que deja TextEdit.
CLEAN_ENV="$(mktemp)"
sed -e 's/\r$//' -e 's/^[[:space:]]*//' -e 's/[[:space:]]*=[[:space:]]*/=/' -e 's/[[:space:]]*$//' \
    -e 's/=["“”'"'"'‘’]\(.*\)["“”'"'"'‘’]$/=\1/' "$ENV_FILE" >"$CLEAN_ENV"
set -a; . "$CLEAN_ENV"; set +a
rm -f "$CLEAN_ENV"
for v in GOOGLE_API_KEY LIVEKIT_URL LIVEKIT_API_KEY LIVEKIT_API_SECRET ANTHROPIC_API_KEY ACCESS_CODE; do
  val="${!v:-}"
  [ -n "$val" ] && [ "$val" != "wss://" ] || die "Falta $v en $ENV_FILE"
done
case "$ACCESS_CODE" in *[!A-Za-z0-9_-]*) die "ACCESS_CODE solo puede tener letras sin acentos ni ñ, números, - y _ (ahora mismo vale: [$ACCESS_CODE])";; esac

# Token interno entre agente y gateway: se genera una vez y se guarda.
SERVICE_FILE="$LOCAL/.service-token"
[ -s "$SERVICE_FILE" ] || openssl rand -hex 20 >"$SERVICE_FILE"
GATEWAY_SERVICE_TOKEN="$(cat "$SERVICE_FILE")"

# --- 2. Herramientas -------------------------------------------------------
command -v node >/dev/null || die "Falta Node.js. Instálalo con: brew install node"
NODE_MAJOR="$(node -p 'process.versions.node.split(".")[0]')"
[ "$NODE_MAJOR" -ge 20 ] || die "Necesitas Node 20 o superior (tienes $(node -v)). brew upgrade node"

PY=""
for c in python3.13 python3.12 python3.11 python3.10; do
  if command -v "$c" >/dev/null; then PY="$c"; break; fi
done
[ -n "$PY" ] || die "Necesitas Python 3.10 o superior. Instálalo con: brew install python@3.12"

# --- 3. Gateway ------------------------------------------------------------
say "Configurando el gateway"
cat >"$ROOT/gateway/.env" <<ENV
ANTHROPIC_API_KEY=$ANTHROPIC_API_KEY
PORT=$PORT
GATEWAY_TOKENS=$ACCESS_CODE:antelo
GATEWAY_SERVICE_TOKEN=$GATEWAY_SERVICE_TOKEN
LIVEKIT_URL=$LIVEKIT_URL
LIVEKIT_API_KEY=$LIVEKIT_API_KEY
LIVEKIT_API_SECRET=$LIVEKIT_API_SECRET
STORE_PATH=./data/gateway-store.json
ENV
cd "$ROOT/gateway"
[ -d node_modules ] || npm install
if [ ! -f "$LOCAL/.provisioned" ]; then
  say "Creando el agente en Anthropic (solo la primera vez)"
  npm run provision -- antelo
  touch "$LOCAL/.provisioned"
fi

say "Arrancando el gateway en el puerto $PORT"
npm start >"$LOCAL/gateway.log" 2>&1 &
GATEWAY_PID=$!
trap 'kill $GATEWAY_PID 2>/dev/null || true' EXIT
for _ in $(seq 1 30); do
  [ "$(curl -s -o /dev/null -w "%{http_code}" "http://localhost:$PORT/v1/chat/completions" 2>/dev/null)" != "000" ] && break
  kill -0 $GATEWAY_PID 2>/dev/null || die "El gateway se ha parado. Mira local/gateway.log"
  sleep 1
done

# --- 4. Agente de voz ------------------------------------------------------
say "Preparando el agente de voz (Python)"
cd "$ROOT/agent"
[ -d .venv ] || "$PY" -m venv .venv
. .venv/bin/activate
if [ ! -f .venv/.installed ]; then
  pip install --upgrade pip >/dev/null
  pip install -r requirements.txt
  python main.py download-files || true
  touch .venv/.installed
fi

IP="$(ipconfig getifaddr en0 2>/dev/null || ipconfig getifaddr en1 2>/dev/null || echo TU-IP)"
say "Todo listo. En la app de Android:"
echo "   Dirección del gateway:  http://$IP:$PORT"
echo "   Código de acceso:       $ACCESS_CODE"
echo "   (el móvil tiene que estar en la misma wifi que este Mac)"
echo "   Registro del gateway:   local/gateway.log    ·    Ctrl+C para parar"

export GATEWAY_URL="http://localhost:$PORT" GATEWAY_SERVICE_TOKEN
python main.py dev
