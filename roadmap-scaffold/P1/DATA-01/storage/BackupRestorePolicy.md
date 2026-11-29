# Backup and restore policy

## Defaults
- Exclude private keys, session secrets, recovery codes and unencrypted private content from cloud/device backup.
- Treat Android Keystore key invalidation as an explicit recovery state; never silently generate a replacement identity.
- Export only user-selected content in an encrypted bundle. Public identity metadata may be included; private signing keys may not.
- Restore must verify archive integrity, schema version, owner approval and group identity before importing records.
- Corrupted, partially written or unverifiable data is quarantined; it is never merged into a live membership or delivery ledger.

## Tests
Key missing/invalidation, corrupted ciphertext, truncated backup, rollback/replay of old backup, wrong group key, interrupted restore, duplicate IDs and restore after revocation. No actual Android backup behavior is claimed until device instrumentation is attached.
