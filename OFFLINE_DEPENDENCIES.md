# MeshNet offline dependency inventory

This inventory is based on the checked-in project configuration. It deliberately
separates declared requirements from artifacts physically present in this ZIP.
No dependency binaries, lockfiles, SDK packages, or caches have been fabricated.

## Declared by the project

| Area | Declared requirement | Evidence |
|---|---|---|
| Android build | Gradle 9.3.1 | `.github/workflows/webpack.yml`, `mobile/README.md` |
| Android Gradle Plugin | 9.1.1 | `mobile/build.gradle.kts` |
| Kotlin Gradle Plugin | 2.4.21 | `mobile/build.gradle.kts` |
| Android SDK | Platform 37; Build Tools 37.x selected by CI | `mobile/app/build.gradle.kts`, workflow |
| Java | JDK 17+ per mobile README | `mobile/README.md` |
| Web build | Node.js 22+, npm | `package.json`, `README.md` |
| Web dependencies | React 19, Vite 8, TypeScript 7, Tailwind 4, Lucide React | `package.json` |
| Android libraries | AndroidX WebKit 1.18.0; Solana Mobile Wallet Adapter 2.2.1; AndroidX test libraries | `mobile/app/build.gradle.kts` |
| Solana program | Anchor Lang/SPL 1.2.2 | `solana/programs/meshnet-escrow/Cargo.toml` |

## Files added in this bundle

- `mobile/gradle/wrapper/gradle-wrapper.properties` pins the intended Gradle
  distribution URL/version. The wrapper scripts and wrapper JAR are not included;
  properties alone do not make `./gradlew` runnable.
- `mobile/scripts/verify-offline-bundle.sh` checks toolchains, SDK packages,
  lockfiles, and local caches without network access.
- `mobile/scripts/collect-offline-cache.sh` collects caches already present on a
  prepared machine. It does not download or resolve dependencies.

## Still not physically included / not verified

- `mobile/gradle/wrapper/gradle-wrapper.jar`, `gradlew`, and `gradlew.bat`.
- Root `package-lock.json` and installed `node_modules`.
- Gradle 9.3.1 distribution and resolved Gradle module artifacts.
- Android SDK Platform 37 and Build Tools 37.x.
- `solana/Cargo.lock`, Cargo registry/git source caches, Rust toolchain, Solana/Anchor CLI.
- No debug APK or verified release APK is included.

These artifacts cannot be safely reconstructed from package declarations alone.
They must be generated/resolved on a trusted machine with the required tools and
then transferred into an offline cache bundle. Do not commit signing keys or
wallet secrets when collecting caches.

## Offline workflow

1. On a machine already provisioned with the exact toolchains and dependencies,
   run `mobile/scripts/collect-offline-cache.sh /path/to/meshnet-offline-cache`.
2. Transfer that cache bundle by removable media to the offline machine.
3. Restore the cache directories to the corresponding user cache locations and
   install/copy Android SDK packages into the SDK root.
4. Run `mobile/scripts/verify-offline-bundle.sh`.
5. Run the actual web, Android, and (if used) Solana builds in offline mode. A
   successful prerequisite check is not a substitute for compiling and testing.

## Important version note

`mobile/RELEASE_TEST_PLAN.md` contains older build-tool versions, while the active
Gradle configuration and CI workflow declare Gradle 9.3.1, AGP 9.1.1, Kotlin
2.4.21, and SDK Platform 37. This inventory follows the active build files and CI
workflow; the older test-plan text has not been silently rewritten.
