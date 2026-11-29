# Signed AAB verification record

**State: NOT RUN — no release AAB/signing credentials provided.**

Required fields: artifact SHA-256, build provenance, package name, version code/name, signing certificate SHA-256, `apksigner`/`jarsigner` verification output, bundletool validation, manifest permission diff, target SDK, native ABI inventory, dependency/license report, owner approval and timestamp.

Never place keystores, passwords or private keys in the project archive. An unsigned debug APK is not a release artifact.
