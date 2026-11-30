# CI immutable action pinning audit

**Current source result (2026-11-30):** every third-party `uses:` reference in `.github/workflows/*.yml` and `.yaml` is checked by `tools/verify_ci_action_pinning.py`. The offline infrastructure validation executes this guard, so a mutable tag/branch reference fails CI. Repository-local composite actions (`./...`) remain allowed because they are versioned within the checked-out commit.

The native E2EE workflow previously used mutable `actions/checkout@v4`, `dtolnay/rust-toolchain@stable` and `android-actions/setup-android@v3` references. They are now pinned to full immutable commit SHAs. The checkout and Android SDK setup pins match the versions already used in the main MeshNet workflow; the Rust toolchain action is pinned to the inspected upstream commit `df2a88e9fe4098bad09cb42c3dec7187f15861fc`.

This is a source-level supply-chain guard, not a CI run or a certification of upstream action provenance. Continue reviewing repository/tag, resolved SHA, release provenance, permissions, token scope and update process whenever an action pin changes. Do not introduce mutable tags or branches.
