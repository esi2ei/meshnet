#!/usr/bin/env python3
"""Issue one short-lived, single-use device enrollment token using the operator secret."""
from __future__ import annotations
import argparse
import json
import ssl
import sys
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ENV_FILE = ROOT / "infra" / ".env"


def read_env(path: Path) -> dict[str, str]:
    values = {}
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        values[key.strip()] = value.strip().strip('"').strip("'")
    return values


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ttl-seconds", type=int, default=900, help="Invite lifetime (60..86400; default 900)")
    parser.add_argument("--base-url", help="Control plane base URL; defaults to infra/.env domain and HTTPS port")
    parser.add_argument("--ca-cert", help="Optional trusted CA PEM for private/self-signed deployments")
    args = parser.parse_args()
    if not 60 <= args.ttl_seconds <= 86400:
        parser.error("--ttl-seconds must be between 60 and 86400")
    if not ENV_FILE.is_file():
        raise SystemExit("infra/.env missing; run infra/scripts/bootstrap-infra.sh first")
    values = read_env(ENV_FILE)
    secret = values.get("MESHNET_ENROLLMENT_SECRET", "")
    if len(secret) < 32:
        raise SystemExit("MESHNET_ENROLLMENT_SECRET is missing or weak")
    domain = values.get("MESHNET_PUBLIC_DOMAIN", "localhost")
    port = values.get("MESHNET_HTTPS_PORT", "8443")
    base_url = (args.base_url or f"https://{domain}:{port}").rstrip("/")
    if not base_url.startswith("https://"):
        raise SystemExit("Enrollment invite issuance must use HTTPS")
    body = json.dumps({"ttlSeconds": args.ttl_seconds}, separators=(",", ":")).encode()
    request = urllib.request.Request(
        base_url + "/internal/enrollment-tokens", data=body, method="POST",
        headers={"Authorization": "Bearer " + secret, "Content-Type": "application/json", "Accept": "application/json"},
    )
    context = ssl.create_default_context(cafile=args.ca_cert) if args.ca_cert else ssl.create_default_context()
    try:
        with urllib.request.urlopen(request, timeout=15, context=context) as response:
            result = json.loads(response.read(16_384).decode("utf-8"))
    except urllib.error.HTTPError as error:
        detail = error.read(2_000).decode("utf-8", "replace")
        raise SystemExit(f"Enrollment token issuance failed (HTTP {error.code}): {detail}") from error
    print("Single-use MeshNet enrollment token (shown once):")
    print(result["token"])
    print(f"Expires at Unix time: {result['expiresAt']}")
    print("Deliver this token securely to exactly one device. Do not put the operator secret in the app.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
