# Resource and spending controls

## Runtime caps to enforce
- Bound discovery scans, active transports, route advertisements and retry queues.
- Bound simultaneous calls, file transfers, downloads, pending invitations and cached content.
- Bound per-peer and per-group queue bytes, not just row count.
- Expose pause/resume/cancel controls and report whether cancellation is local or remotely acknowledged.
- Network relay, wallet or settlement operations require separate explicit user consent.
- Budget caps must be monotonic and use integer base units; never use floating point for amounts.

## Evidence required
Record defaults, owner-approved limits, maximum observed values under stress, CPU/memory/battery impact and behavior after process death. Limits in source are not a performance result.
