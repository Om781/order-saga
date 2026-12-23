#!/usr/bin/env bash
# Checks the whole stack the way a browser uses it: through the gateway, with a session cookie and the CSRF header,
# never a token. Signs in, orders, watches the saga decide, adjusts stock as an admin, and signs out.
#
#   docker compose up -d --build --wait && scripts/smoke-test.sh
#
# Safe to run again on the same stack. CI runs it after every push.
set -euo pipefail

gateway=${GATEWAY_URL:-http://localhost:8090}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

fail() { echo "FAIL: $*" >&2; exit 1; }
step() { echo "- $*"; }

# Each user gets a cookie jar of their own, like a separate browser.
jar() { echo "$work/$1.cookies"; }

# Signs in through the gateway: it redirects to Keycloak (with PKCE), Keycloak shows its login page, and after the
# password Keycloak redirects back to the gateway, which redeems the code and starts the session.
sign_in() {
  local user=$1 page action
  page=$(curl -sfL -c "$(jar "$user")" -b "$(jar "$user")" "$gateway/oauth2/authorization/keycloak")
  action=$(printf '%s' "$page" | grep -o 'action="[^"]*login-actions/authenticate[^"]*"' \
    | sed -e 's/^action="//' -e 's/"$//' -e 's/&amp;/\&/g' || true)
  [ -n "$action" ] || fail "no Keycloak login page for $user"
  curl -sfL -c "$(jar "$user")" -b "$(jar "$user")" -o /dev/null \
    --data-urlencode "username=$user" --data-urlencode "password=$user" "$action"
  grep -q SHOP_SESSION "$(jar "$user")" || fail "$user has no gateway session"
}

xsrf() { awk '$6 == "XSRF-TOKEN" { print $7 }' "$(jar "$1")"; }

# An API call through the gateway, as the page makes it. Prints the response body; fails on any error status.
api() {
  local user=$1 method=$2 path=$3 body=${4:-}
  curl -sf -c "$(jar "$user")" -b "$(jar "$user")" -X "$method" -H "X-XSRF-TOKEN: $(xsrf "$user")" \
    -H 'Content-Type: application/json' ${body:+--data "$body"} "$gateway$path"
}

# The same, but prints only the HTTP status, for calls that are meant to fail.
status() {
  local user=$1 method=$2 path=$3 body=${4:-}
  curl -s -o /dev/null -w '%{http_code}' -c "$(jar "$user")" -b "$(jar "$user")" -X "$method" \
    -H "X-XSRF-TOKEN: $(xsrf "$user")" -H 'Content-Type: application/json' ${body:+--data "$body"} "$gateway$path"
}

field() { sed -nE "s/.*\"$1\":\"?([^\",}]*)\"?.*/\1/p" | head -1; }
available() { api "$1" GET /api/products | grep -o "\"sku\":\"$2\"[^}]*" | field available; }

# Orders start PENDING; the saga decides them within a second or two.
decision() {
  local user=$1 id=$2 state
  for _ in $(seq 1 30); do
    state=$(api "$user" GET "/api/orders/$id" | field status)
    [ "$state" != PENDING ] && { echo "$state"; return; }
    sleep 1
  done
  echo PENDING
}

step "alice signs in through the gateway"
sign_in alice

step "alice orders a keyboard: PENDING, then CONFIRMED"
order=$(api alice POST /api/orders '{"lines": [{"sku": "KEYBOARD-MX", "quantity": 1}]}')
[ "$(echo "$order" | field status)" = PENDING ] || fail "a new order should be PENDING: $order"
id=$(echo "$order" | field id)
[ "$(decision alice "$id")" = CONFIRMED ] || fail "order $id was not CONFIRMED"

step "alice orders one monitor more than is in stock: REJECTED"
quantity=$(( $(available alice MONITOR-27) + 1 ))
id=$(api alice POST /api/orders "{\"lines\": [{\"sku\": \"MONITOR-27\", \"quantity\": $quantity}]}" | field id)
[ "$(decision alice "$id")" = REJECTED ] || fail "order $id was not REJECTED"

step "bob, an admin, can't order but can add stock"
sign_in bob
[ "$(status bob POST /api/orders '{"lines": [{"sku": "HUB-USBC", "quantity": 1}]}')" = 403 ] || fail "bob should get 403 when ordering"
before=$(available bob HUB-USBC)
api bob POST /api/admin/products/HUB-USBC/stock-adjustments '{"delta": 5}' > /dev/null
[ "$(available bob HUB-USBC)" -eq $(( before + 5 )) ] || fail "HUB-USBC stock didn't go up by 5"

step "a request without the CSRF header is refused"
[ "$(curl -s -o /dev/null -w '%{http_code}' -b "$(jar alice)" -X POST -H 'Content-Type: application/json' \
  --data '{"lines": []}' "$gateway/api/orders")" = 403 ] || fail "POST without X-XSRF-TOKEN should get 403"

step "alice signs out, which ends her Keycloak session too"
curl -sfL -c "$(jar alice)" -b "$(jar alice)" -o /dev/null --data-urlencode "_csrf=$(xsrf alice)" "$gateway/logout"
[ "$(status alice GET /api/orders)" = 401 ] || fail "the gateway session should be gone"
curl -sfL -c "$(jar alice)" -b "$(jar alice)" "$gateway/oauth2/authorization/keycloak" | grep -q 'login-actions/authenticate' \
  || fail "Keycloak should ask for the password again"

echo "All checks passed."
