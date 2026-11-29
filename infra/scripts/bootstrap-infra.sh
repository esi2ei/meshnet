#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
INFRA="$ROOT/infra"
ENV_FILE="$INFRA/.env"
mkdir -p "$INFRA/secrets"
chmod 700 "$INFRA/secrets"
if [[ -f "$ENV_FILE" ]]; then
  echo "Keeping existing $ENV_FILE; no secrets were changed."
  exit 0
fi
python3 - "$ENV_FILE" <<'PY'
import secrets,sys
path=sys.argv[1]
keys={
 "POSTGRES_PASSWORD":secrets.token_urlsafe(36),
 "MESHNET_ENROLLMENT_SECRET":secrets.token_urlsafe(48),
 "MESHNET_TURN_SHARED_SECRET":secrets.token_urlsafe(48),
 "MESHNET_GATEWAY_TOKEN_SECRET":secrets.token_urlsafe(48),
 "MESHNET_GATEWAY_INGEST_SECRET":secrets.token_urlsafe(48),
 "MESHNET_SETTLEMENT_INGEST_SECRET":secrets.token_urlsafe(48),
}
base={
 "MESHNET_PUBLIC_DOMAIN":"localhost", "MESHNET_HTTPS_PORT":"8443", "MESHNET_HTTP_PORT":"8088",
 "MESHNET_TURN_HOST":"localhost", "MESHNET_TURN_EXTERNAL_IP":"", "MESHNET_TURN_TLS_ENABLED":"false",
 "MESHNET_GATEWAY_ENABLED":"false", "MESHNET_GATEWAY_HOST":"localhost", "MESHNET_GATEWAY_PORT":"3128",
 "MESHNET_GATEWAY_SESSION_MAX_BYTES":"104857600", "MESHNET_GATEWAY_TOKEN_TTL":"300", "MESHNET_GATEWAY_DEBUG":"0",
 "MESHNET_ESCROW_CLUSTER":"devnet", "MESHNET_ESCROW_PROGRAM_ID":"", "MESHNET_ESCROW_USDC_MINT":"", "SOLANA_RPC_URL":"https://api.devnet.solana.com",
 "MESHNET_GATEWAY_BIND_IP":"127.0.0.1", "MESHNET_GATEWAY_TLS_ENABLED":"false",
 "MESHNET_GATEWAY_TLS_CERT":"/run/secrets/gateway-cert.pem", "MESHNET_GATEWAY_TLS_KEY":"/run/secrets/gateway-key.pem",
}
with open(path,"w",encoding="utf-8") as f:
 for k,v in {**keys,**base}.items(): f.write(f"{k}={v}\n")
PY
chmod 600 "$ENV_FILE"
echo "Created $ENV_FILE with random secrets (mode 0600)."
echo "Review domain, TURN public IP, and external-service settings before opening ports."
