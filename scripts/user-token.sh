#!/usr/bin/env bash
# Prints an access token for a demo user, signed in the way the gateway will do it in milestone 4: the
# authorisation code flow with PKCE, but without a browser. For trying the APIs by hand. Dev only.
#
#   TOKEN=$(scripts/user-token.sh alice)     # the password defaults to the username
set -euo pipefail

user=${1:-alice}
password=${2:-$user}
oidc=${KEYCLOAK_URL:-http://localhost:8080}/realms/shop/protocol/openid-connect
redirect_uri=http://localhost:8090/login/oauth2/code/keycloak
cookies=$(mktemp)
trap 'rm -f "$cookies"' EXIT

# PKCE (RFC 7636): a random verifier, and its SHA-256 hash as the challenge. \r is stripped too, because
# openssl on Windows ends its output with \r\n.
verifier=$(openssl rand -base64 48 | tr '+/' '-_' | tr -d '=\r\n')
challenge=$(printf '%s' "$verifier" | openssl dgst -sha256 -binary | openssl base64 -A | tr '+/' '-_' | tr -d '=\r\n')

# 1. Open the login page, keeping Keycloak's session cookies, and find where the form posts to.
login_page=$(curl -sf -c "$cookies" -b "$cookies" -G "$oidc/auth" \
  --data-urlencode client_id=shop-bff \
  --data-urlencode response_type=code \
  --data-urlencode scope=openid \
  --data-urlencode "redirect_uri=$redirect_uri" \
  --data-urlencode "code_challenge=$challenge" \
  --data-urlencode code_challenge_method=S256) || { echo "Keycloak isn't reachable at $oidc" >&2; exit 1; }
form_action=$(printf '%s' "$login_page" | grep -o 'action="[^"]*login-actions/authenticate[^"]*"' \
  | sed -e 's/^action="//' -e 's/"$//' -e 's/&amp;/\&/g' || true)
[ -n "$form_action" ] || { echo "No login form in Keycloak's response" >&2; exit 1; }

# 2. Submit the credentials. Keycloak answers with a redirect to the gateway, carrying the authorisation code.
redirect=$(curl -s -c "$cookies" -b "$cookies" -o /dev/null -w '%{redirect_url}' \
  --data-urlencode "username=$user" --data-urlencode "password=$password" "$form_action")
code=$(printf '%s' "$redirect" | sed -n 's/.*[?&]code=\([^&]*\).*/\1/p')
[ -n "$code" ] || { echo "Sign-in failed for $user" >&2; exit 1; }

# 3. Redeem the code as the gateway would: with its client secret and the PKCE verifier.
curl -sf -u shop-bff:dev-only-bff-secret "$oidc/token" \
  -d grant_type=authorization_code \
  --data-urlencode "code=$code" \
  --data-urlencode "redirect_uri=$redirect_uri" \
  --data-urlencode "code_verifier=$verifier" \
  | sed -n 's/.*"access_token":"\([^"]*\)".*/\1/p'
