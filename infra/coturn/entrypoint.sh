#!/bin/sh
set -eu
: "${MESHNET_TURN_SHARED_SECRET:?MESHNET_TURN_SHARED_SECRET is required}"
: "${MESHNET_TURN_REALM:?MESHNET_TURN_REALM is required}"
set -- turnserver --no-config --listening-port=3478 --realm="$MESHNET_TURN_REALM" \
  --use-auth-secret --static-auth-secret="$MESHNET_TURN_SHARED_SECRET" \
  --fingerprint --stale-nonce --no-cli --no-loopback-peers --no-multicast-peers \
  --min-port=49160 --max-port=49200 --user-quota=12 --total-quota=1024 \
  --max-bps=5000000 --bps-capacity=50000000 --log-file=stdout --simple-log
if [ -n "${MESHNET_TURN_EXTERNAL_IP:-}" ]; then set -- "$@" --external-ip="$MESHNET_TURN_EXTERNAL_IP"; fi
if [ "${MESHNET_TURN_TLS_ENABLED:-false}" = "true" ]; then
  [ -s /run/secrets/turn-cert.pem ] && [ -s /run/secrets/turn-key.pem ] || {
    echo 'TURN TLS is enabled but certificate/key files are missing or empty.' >&2
    exit 1
  }
  set -- "$@" --tls-listening-port=5349 --cert=/run/secrets/turn-cert.pem --pkey=/run/secrets/turn-key.pem
else
  set -- "$@" --no-tls --no-dtls
fi
exec "$@"
