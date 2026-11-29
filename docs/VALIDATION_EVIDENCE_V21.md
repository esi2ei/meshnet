# Validation evidence v21

The exact offline checks and remaining environment gates are documented in `meshnet-offline-validation-v21.md` and `meshnet-roadmap-audit-v21.md`.

Executed in this workspace on 2026-11-29:

- 15 Python integration tests passed.
- 124 pure JVM roadmap tests passed after the governance appeal payload fix.
- Actual Kotlin P-256 signing/verification code executed using JCA; one-time prekey signature domain and key binding checks passed.
- E2EE coordinator and control-plane Kotlin source compiled with test-only Android/JSON/native shims.
- E2EE epoch gate tests passed.
- 85 live-feature wiring assertions and 38 private-file authorization checks passed.
- E2EE source integration checks passed.
- SQL, source bundle, Compose configuration, and roadmap nested ZIP parity checks passed.

These results do not imply Android APK/native Rust compilation, Android Keystore instrumentation, Docker deployment, real public-network/WebRTC operation, Solana deployment or external security audit.
