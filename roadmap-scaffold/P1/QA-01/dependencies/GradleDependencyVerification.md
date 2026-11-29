# Gradle dependency verification

**State: blocked by missing authentic wrapper/distribution/cache in this offline environment.**

Required work: add official Gradle 9.3.1 wrapper scripts/JAR from a trusted Gradle distribution; verify the distribution SHA-256; enable Gradle dependency verification metadata; pin plugin and dependency versions; collect module metadata/artifacts only from the exact declared graph.

Acceptance commands on a provisioned host:
```sh
./gradlew --offline --version
./gradlew --offline :app:assembleDebug
./gradlew --offline :app:connectedDebugAndroidTest
```
Record JDK, Gradle distribution hash, Android SDK packages, dependency verification result and exact task outcomes. Never fabricate wrapper binaries or claim an offline build from source-only checks.
