# Offline Kotlin/JVM roadmap harness

The source bundle includes `tools/run_roadmap_jvm_tests.sh` and compile-only API shims under `tools/roadmap-jvm-harness/` so policy/protocol/state-machine tests can run without downloading dependencies.

## Run

```bash
./tools/run_roadmap_jvm_tests.sh
```

Requirements are a locally installed JDK, `javac`, `kotlinc`, `kotlin`, and Python 3. No network access is used. The script compiles all roadmap Kotlin production sources against minimal compile-only shims for Android-facing types. It also compiles the production `MeshIpPacketRouter` and its Android Instrumentation test source against a local `android.util.Base64` shim, then executes only the pure JVM roadmap `@Test` methods with a small local assertion runner.

## Scope and limits

- This harness does **not** execute Android code against Android framework implementations.
- `SqliteGroupOutboxTest.kt` and `SqliteRoadmapPersistenceTest.kt` are excluded because they require Android SQLite and AndroidX `ApplicationProvider`; they remain in the Gradle `androidTest` source set.
- The harness SQLite stubs are compile-only and are not an in-memory SQLite implementation. SQLite query behavior is separately checked by `tools/verify_roadmap_sql.py`, which executes the SQL extracted from the source against Python's SQLite engine.
- The shim `MeshCrypto`, `MeshDeviceIdentity` and `android.util.Base64` types only satisfy compile-time signatures; they do not prove Android Keystore or production Android behavior.
- A passing harness is not an Android Gradle build, instrumentation result, physical-device test or cryptographic audit.

## Historical v14 evidence

The v14 snapshot reported **95 pure JVM test methods passed, 0 failed** through `tools/run_roadmap_jvm_tests.sh`.

## Current v16 evidence

The v16 local run reports **106 pure JVM test methods passed, 0 failed** through `tools/run_roadmap_jvm_tests.sh`. The additional coverage includes owner-signed file grants, recipient-device approval, bounded/versioned grant persistence, and revocation-queue capacity. The harness compiles roadmap Kotlin production/test sources, `MeshIpPacketRouter.kt`, `MeshVpnDiagnostics.kt` and router instrumentation source against temporary API/JUnit shims. It executes only pure-JVM roadmap test methods. Android SQLite Instrumentation and Android router process-restart tests are compile-only/not run against a real Android runtime.


## v16 execution update

The full local roadmap harness completed with: `Pure JVM roadmap tests: 106 passed, 0 failed`. The v16 private-file identity binding helper added three test methods. The source verifier additionally checks active Android service, native bridge, and WebView source wiring; these are static text checks, not Android or browser compilation.


## Current v17 execution evidence

The v17 local roadmap harness completed with: `Pure JVM roadmap tests: 109 passed, 0 failed`. The three new ISSUE-25 tests exercise the cap boundary, alert threshold and invalid-budget fail-closed behavior used by the live Android wallet store. v17 additionally adds static assertions that the group ACL policy is called before live broadcast/direct sends and that wallet budget settings, persistence, the native bridge and the Android dashboard are connected. A process-wide lock now protects the budget read/configure/commit sequence across the distinct MainActivity and foreground-service store instances. These static assertions do not substitute for Android compilation, SharedPreferences/Keystore instrumentation or physical-device validation.
