#!/usr/bin/env python3
"""Source-level E2EE protocol checks; these complement, never replace, Android/Rust builds."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")
def need(label: str, condition: bool) -> None:
    if not condition:
        raise SystemExit(f"FAIL: {label}")
    print(f"PASS: {label}")

server = read("infra/control-plane/server.py")
db = read("infra/control-plane/db.py")
sqlite = read("infra/control-plane/schema.sqlite.sql")
postgres = read("infra/control-plane/schema.postgres.sql")
tests = read("infra/tests/test_control_plane.py")
protocol = read("mobile/app/src/main/java/com/meshnet/app/MeshPreKeyProtocol.kt")
client = read("mobile/app/src/main/java/com/meshnet/app/MeshControlPlaneClient.kt")
coordinator = read("mobile/app/src/main/java/com/meshnet/app/MeshE2eeCoordinator.kt")
epoch_gate = read("mobile/app/src/main/java/com/meshnet/app/MeshE2eeEpochGate.kt")
service = read("mobile/app/src/main/java/com/meshnet/app/MeshForegroundService.kt")
native = read("mobile/native/meshnet-e2ee/src/lib.rs")
cargo = read("mobile/native/meshnet-e2ee/Cargo.toml")
vault = read("mobile/app/src/main/java/com/meshnet/app/MeshE2eeVault.kt")
state = read("mobile/app/src/main/java/com/meshnet/app/MeshE2eeStateStore.kt")
vault_tests = read("mobile/app/src/androidTest/java/com/meshnet/app/MeshE2eeVaultTest.kt")

need("server verifies each OTK against enrolled P-256 identity with a separate signature domain",
     "meshnet.one-time-prekey.v1" in server and "identity_key.verify(raw_sig" in server)
need("OTK status, readiness and consumption exclude unsigned legacy rows",
     server.count("signature_b64 IS NOT NULL") >= 4)
need("schema and additive migration persist OTK signatures in SQLite/PostgreSQL",
     "signature_b64 TEXT" in sqlite and "signature_b64 TEXT" in postgres and
     "ALTER TABLE one_time_prekeys ADD COLUMN IF NOT EXISTS signature_b64 TEXT" in db and
     "ALTER TABLE one_time_prekeys ADD COLUMN signature_b64 TEXT" in db)
need("legacy unsigned OTKs can be authenticated in place but cannot be delivered before signing",
     "previous_otk[\"signature_b64\"] is None" in server and
     "test_legacy_unsigned_otk_is_quarantined_then_device_authenticated" in tests)
need("same OTK ID cannot be rebound to different key material",
     "one-time prekey ID cannot be reused with different key material" in server and
     "test_unsigned_or_substituted_one_time_prekeys_are_rejected" in tests)
need("Android signs OTK bytes using the same canonical domain and payload as server",
     "ONE_TIME_SIGNATURE_DOMAIN = \"meshnet.one-time-prekey.v1\"" in protocol and
     "meshnet-otk-v1\\n$deviceId\\n$keyId\\n" in protocol and
     "identity.signDetached(ONE_TIME_SIGNATURE_DOMAIN, payload)" in protocol)
need("Android verifies returned OTK signature before Olm outbound session creation",
     coordinator.index("verifySignedOneTimePreKey(targetDeviceId, signed, oneTime)") < coordinator.index('"olm_start"') and
     "MeshDeviceIdentity.verifyDetached" in coordinator)
need("group key epochs are bound to active roster fingerprints and rotate on membership changes",
     "fun ensureGroupEpochCurrent" in coordinator and
     "MeshE2eeEpochGate.mustRotate(state.read(rosterRecord(groupId)), currentFingerprint)" in coordinator and
     "startGroupEpoch(client, groupId)" in coordinator and
     "fun mustRotate(savedRosterFingerprint: String?, currentRosterFingerprint: String)" in epoch_gate)
need("encrypted outbox preserves strict FIFO after a delivery failure",
     "blockedByEarlierFailure" in coordinator and
     "Strict FIFO matters" in coordinator)
need("user opt-in persists while the device waits for other members' prekeys",
     'putBoolean(e2eeEnabledKey(groupId), true).commit()' in service and
     '"WAITING_FOR_MEMBERS"' in service and
     "waiting for every ACTIVE member" in service)
need("maintenance is rate-limited and does not poll once per UI tick",
     "E2EE_MAINTENANCE_INTERVAL_MS = 5_000L" in service and
     "e2eeLastMaintenanceAt" in service)
need("Olm/Megolm state is encrypted by Android Keystore AES-256-GCM and written atomically",
     "AES/GCM/NoPadding" in vault and "setKeySize(256)" in vault and "AtomicFile" in vault and
     "writeBatch" in state and "PROCESS_LOCK" in state)
need("100-device concurrency, relay substitution and replay-sensitive paths have integration tests",
     "test_virtual_100_device_e2ee_roster_and_parallel_prekey_fanout" in tests and
     "test_prekey_bundle_one_time_key_is_consumed_once_under_concurrency" in tests and
     "test_unsigned_or_substituted_one_time_prekeys_are_rejected" in tests)
need("JNI export uses Rust 2024 unsafe attribute syntax", "#[unsafe(no_mangle)]" in native and "#[no_mangle]" not in native)
need("new and rejoined members cannot fetch pre-membership ciphertext events",
     "joined_after_seq" in sqlite and "joined_after_seq" in postgres and
     "ALTER TABLE group_members ADD COLUMN IF NOT EXISTS joined_after_seq BIGINT NOT NULL DEFAULT 0" in db and
     "visible_after = max(int(after), int(membership[\"joined_after_seq\"] or 0))" in server and
     "test_new_or_rejoined_member_cannot_fetch_pre_membership_events" in tests and
     server.count("self._lock_group_event_stream(conn, group_id)") >= 5 and
     "SELECT group_id FROM mesh_groups WHERE group_id=? FOR UPDATE" in server)
need("Android Megolm roster fingerprint includes membership generation sequence",
     "joinedAfterSeq" in coordinator and "rosterFingerprint(activeRoster)" in coordinator and
     "${it.deviceId}:${it.joinedAfterSeq}" in coordinator)
need("Android AtomicFile reads recover backup before reporting missing cryptographic state",
     "target.openRead()" in vault and "target.baseFile.exists()" not in vault)
need("credential removal fences old E2EE coordinator generations and requires explicit opt-in to reactivate",
     "KEY_GENERATION" in state and "KEY_FORGOTTEN" in state and
     "fun assertActive()" in state and "fun activateAfterExplicitOptIn()" in state and
     "allowActivationAfterForget: Boolean = false" in coordinator and
     "state.assertActive()" in coordinator and
     "allowActivationAfterForget = true" in service and
     "coordinator.initializeAndPublishPrekeys(client)" in service and
     "credentialRemovalDeletesEncryptedStateAndFencesStaleCoordinators" in vault_tests and
     "hasPersistedStateArtifacts()" in vault)
forget_helper_start = service.find("private fun clearE2eeStateForForget()")
forget_helper_prefix = service[max(0, forget_helper_start - 80):forget_helper_start]
need("credential forgetting waits for any in-flight E2EE coordinator operation before deleting its vault",
     forget_helper_start >= 0 and "@Synchronized" in forget_helper_prefix and
     "@Volatile private var e2eeCoordinator" in service and
     "clearE2eeStateForForget()" in service and
     "fun clearAllState() = synchronized(lock)" in coordinator)
for protected_method in ("sendToDevice", "syncGroupEvents", "receiveEvent", "acknowledgeInboxEvent",
                         "startGroupEpoch", "ensureGroupEpochCurrent", "resumeGroupEpochKeyDistribution",
                         "sendGroupMessage", "flushOutbox", "mutateGroupMessage"):
    method_start = coordinator.find(f"fun {protected_method}(")
    lock_start = coordinator.find("= synchronized(lock) {", method_start)
    if method_start < 0 or lock_start < 0 or "state.assertActive()" not in coordinator[lock_start:lock_start + 120]:
        fail(f"Stale E2EE coordinator must fail closed before work in {protected_method}")

explicit_optin = service[service.index("fun setGroupE2eeEnabled"):service.index("fun sendE2eeGroupMessage(")]
if ("val coordinator = e2eeCoordinatorFor(identity)" not in explicit_optin or
        explicit_optin.index("val coordinator = e2eeCoordinatorFor(identity)") > explicit_optin.index("e2eeExecutor.execute")):
    fail("An explicit E2EE opt-in must capture its coordinator generation before entering the async executor queue")
factory_marker = "e2eeCoordinator ?: MeshE2eeCoordinator(applicationContext, identity).also { e2eeCoordinator = it }"
if (service.count(factory_marker) != 1 or service.count("e2eeCoordinatorFor(identity)") < 10):
    fail("All E2EE service operations must reuse the synchronized process-local coordinator factory")
need("Kotlin compile and state-transition harnesses are reproducible from the source bundle",
     "test_e2ee_coordinator_compile.sh" in read("infra/scripts/validate-offline.sh") and
     "test_e2ee_epoch_gate.sh" in read("infra/scripts/validate-offline.sh") and
     "EpochGateTest.kt" in read("tools/test_e2ee_epoch_gate.sh"))
need("native cryptography provider is pinned to vodozemac 0.11.2 and Rust 1.89/2024", 
     'edition = "2024"' in cargo and 'rust-version = "1.89"' in cargo and 'version = "=0.11.2"' in cargo)
need("Megolm epoch persists PENDING before I/O and blocks sends until the exact roster is READY",
     'epochReadyRecord(groupId) to MeshE2eeEpochGate.pending(sessionId, rosterFingerprint)' in coordinator and
     'MeshE2eeEpochGate.canSend(state.read(epochReadyRecord(groupId)), currentFingerprint)' in coordinator and
     'resumeGroupEpochKeyDistribution(client, groupId)' in coordinator and
     'fun canSend(status: String?, currentRosterFingerprint: String)' in epoch_gate and
     'fun canResume(status: String?, currentRosterFingerprint: String)' in epoch_gate)
print("PASS: E2EE source integration checks complete (not a substitute for Rust/Android compilation or device tests)")
