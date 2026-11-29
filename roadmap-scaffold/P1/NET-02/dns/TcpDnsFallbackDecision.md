# TCP DNS fallback decision

**Status (v23, 2026-11-29): runtime source implementation added; Android/device validation still pending.**

The VPN/DNS path fails closed when Android Private DNS is active and selects only a non-VPN Internet network with `NET_CAPABILITY_VALIDATED`. TCP fallback is permitted only after UDP timeout or a valid truncated response, and only after revalidating the same `Network` identity and configured resolver address. This is implemented in `MeshVpnService`; Android OS behavior is not yet device-validated.

## Required guard conditions
- Re-check the active `Network` identity immediately before retry.
- Reuse the configured resolver IP; do not switch to a public resolver.
- Bound retries to one TCP fallback per query and cap response size.
- Reject mismatched transaction IDs, opcodes, response flags, question names/types/classes and compressed/malformed question names. Connected UDP and the bound TCP socket restrict responses to the configured resolver endpoint; response size is capped.
- Never turn `SERVFAIL`, `REFUSED`, `NXDOMAIN`, Private DNS validation failure or captive-portal detection into an alternate-resolver retry.

## Not claimed
This archive does not contain device traces proving Android Private DNS, captive portal handling or network handover. Those remain in `EXTERNAL/HW-01/DnsAndPortalEvidence.md`. The pure-JVM regression tests validate the wire parser and policy only.
