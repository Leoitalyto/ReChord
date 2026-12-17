#!/usr/bin/env bash
# Publishes the Giradischi unlock server (Cloud Functions + Firestore rules).
# Made to be run in Google Cloud Shell from a phone browser:
#   git clone --depth 1 -b develop https://github.com/Leoitalyto/ReChord && bash ReChord/firebase/deploy.sh
# Every question can be left empty to keep what is already set.
set -euo pipefail
cd "$(dirname "$0")"

ask() { local prompt="$1" var; read -r -p "$prompt" var; printf '%s' "$var"; }
ask_secret() { local prompt="$1" var; read -r -s -p "$prompt" var; echo >&2; printf '%s' "$var"; }

FB="npx --yes firebase-tools@latest"

PROJECT=$(ask "Codice del progetto Firebase [rechord-giradischi]: ")
PROJECT=${PROJECT:-rechord-giradischi}

if ! $FB projects:list >/dev/null 2>&1; then
  echo "Accesso a Firebase: segui il link che compare e incolla qui il codice."
  $FB login --no-localhost
fi

ENV_FILE="functions/.env.$PROJECT"
touch "$ENV_FILE"
get_env() { grep -E "^$1=" "$ENV_FILE" | tail -1 | cut -d= -f2- || true; }

ADMIN=$(ask "La tua email Google (amministratore) [$(get_env ADMIN_EMAIL)]: ")
ADMIN=${ADMIN:-$(get_env ADMIN_EMAIL)}
MODE=$(ask "PayPal: scrivi prova oppure reale [$( [ "$(get_env PAYPAL_API_BASE)" = "https://api-m.paypal.com" ] && echo reale || echo prova )]: ")
case "$MODE" in
  reale) BASE="https://api-m.paypal.com" ;;
  prova) BASE="https://api-m.sandbox.paypal.com" ;;
  *) BASE=$(get_env PAYPAL_API_BASE); BASE=${BASE:-https://api-m.sandbox.paypal.com} ;;
esac
printf 'ADMIN_EMAIL=%s\nPAYPAL_API_BASE=%s\n' "$ADMIN" "$BASE" > "$ENV_FILE"

set_secret() {
  local name="$1" value
  value=$(ask_secret "$2 (vuoto = lascia com'è): ")
  if [ -n "$value" ]; then
    printf '%s' "$value" | $FB functions:secrets:set "$name" --project "$PROJECT" --data-file=- --force >/dev/null
    echo "  $name salvato."
  elif ! $FB functions:secrets:access "$name" --project "$PROJECT" >/dev/null 2>&1; then
    printf 'non-impostato' | $FB functions:secrets:set "$name" --project "$PROJECT" --data-file=- --force >/dev/null
    echo "  $name non ancora impostato."
  fi
}
set_secret PAYPAL_CLIENT_ID "PayPal Client ID"
set_secret PAYPAL_CLIENT_SECRET "PayPal Secret"
set_secret PAYPAL_WEBHOOK_ID "PayPal Webhook ID"

(cd functions && npm ci --no-audit --no-fund && npm test)
$FB deploy --only functions,firestore:rules --project "$PROJECT" --force

echo
echo "Fatto. Indirizzo per il webhook PayPal:"
echo "  https://europe-west1-$PROJECT.cloudfunctions.net/paypalWebhook"
