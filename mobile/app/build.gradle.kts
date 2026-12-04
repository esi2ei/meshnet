import java.io.File
import org.gradle.api.GradleException
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.process.ExecOperations
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import javax.inject.Inject

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}


abstract class BuildNativeE2ee : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirectory: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val buildScript: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun buildLibraries() {
        execOperations.exec {
            workingDir(sourceDirectory.get().asFile)
            commandLine(
                "bash",
                buildScript.get().asFile.absolutePath,
                outputDirectory.get().asFile.absolutePath
            )
        }
    }
}

abstract class PrepareRoadmapKotlinSources : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Input
    abstract val includeTests: Property<Boolean>

    @get:Inject
    abstract val fileSystemOperations: FileSystemOperations

    @TaskAction
    fun prepareSources() {
        fileSystemOperations.sync {
            from(sourceDirectory.get().asFile) {
                if (includeTests.get()) {
                    include("**/tests/**/*.kt", "**/*Test.kt", "**/*Tests.kt")
                } else {
                    include("**/*.kt")
                    exclude("**/tests/**", "**/*Test.kt", "**/*Tests.kt")
                }
            }
            into(outputDirectory.get().asFile)
        }
    }
}

abstract class BundleWebDashboard : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Inject
    abstract val fileSystemOperations: FileSystemOperations

    @TaskAction
    fun bundleAssets() {
        fileSystemOperations.sync {
            from(sourceDirectory.get().asFile)
            into(outputDirectory.get().dir("web").asFile)
        }
    }
}

// Build the React dashboard from the repository root and package it as local APK assets.
// Runtime code serves the bundled assets through AndroidX WebViewAssetLoader; no hosted website is required.
val repositoryRoot = rootProject.projectDir.parentFile
val bundledWebAssets = layout.buildDirectory.dir("generated/meshnet-web-assets")
val nativeE2eeJniLibs = layout.buildDirectory.dir("generated/meshnet-jniLibs")
val buildNativeE2ee = tasks.register<BuildNativeE2ee>("buildMeshnetE2eeNative") {
    group = "build"
    description = "Build audited vodozemac Olm/Megolm JNI libraries for Android ABIs."
    sourceDirectory.set(repositoryRoot.resolve("mobile/native/meshnet-e2ee"))
    buildScript.set(repositoryRoot.resolve("mobile/native/scripts/build-android.sh"))
    outputDirectory.set(nativeE2eeJniLibs)
}
val npmExecutable = if (System.getProperty("os.name").lowercase().contains("windows")) "npm.cmd" else "npm"

val buildWebDashboard = tasks.register<Exec>("buildWebDashboard") {
    group = "build"
    description = "Build the offline-first React dashboard for the Android WebView."
    workingDir(repositoryRoot)
    commandLine(npmExecutable, "run", "build")
    // CI may supply the exact dashboard artifact already typechecked and built by the web job.
    // Local Android builds continue to rebuild the dashboard unless this explicit flag is set.
    onlyIf {
        providers.environmentVariable("MESHNET_PREBUILT_WEB_ASSETS").orNull != "true" ||
            !repositoryRoot.resolve("dist/index.html").isFile
    }
}

val bundleWebDashboard = tasks.register<BundleWebDashboard>("bundleWebDashboard") {
    group = "build"
    description = "Package the Vite dashboard inside the Android application assets."
    dependsOn(buildWebDashboard)
    sourceDirectory.set(repositoryRoot.resolve("dist"))
    outputDirectory.set(bundledWebAssets)
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(
        bundleWebDashboard,
        BundleWebDashboard::outputDirectory
    )
}

val releaseStoreFilePath = providers.environmentVariable("MESHNET_RELEASE_STORE_FILE").orNull?.takeIf { it.isNotBlank() }
val releaseStorePassword = providers.environmentVariable("MESHNET_RELEASE_STORE_PASSWORD").orNull?.takeIf { it.isNotBlank() }
val releaseKeyAlias = providers.environmentVariable("MESHNET_RELEASE_KEY_ALIAS").orNull?.takeIf { it.isNotBlank() }
val releaseKeyPassword = providers.environmentVariable("MESHNET_RELEASE_KEY_PASSWORD").orNull?.takeIf { it.isNotBlank() }

val validateMeshnetReleaseSigning = tasks.register("validateMeshnetReleaseSigning") {
    group = "verification"
    description = "Fail closed when a release artifact has no external signing credentials."
    doLast {
        val missing = buildList {
            if (releaseStoreFilePath == null) add("MESHNET_RELEASE_STORE_FILE")
            if (releaseStorePassword == null) add("MESHNET_RELEASE_STORE_PASSWORD")
            if (releaseKeyAlias == null) add("MESHNET_RELEASE_KEY_ALIAS")
            if (releaseKeyPassword == null) add("MESHNET_RELEASE_KEY_PASSWORD")
        }
        if (missing.isNotEmpty()) {
            throw GradleException(
                "Release signing is not configured. Set these environment variables outside the repository: ${missing.joinToString()}"
            )
        }
        val keystorePath = File(releaseStoreFilePath!!)
        if (!keystorePath.isAbsolute) {
            throw GradleException("MESHNET_RELEASE_STORE_FILE must be an absolute path outside the repository.")
        }
        if (!keystorePath.isFile) {
            throw GradleException("MESHNET_RELEASE_STORE_FILE does not point to an existing keystore file.")
        }
        val checkoutRoot = rootProject.projectDir.canonicalFile.parentFile
            ?: rootProject.projectDir.canonicalFile
        val canonicalKeystore = keystorePath.canonicalFile
        if (canonicalKeystore.toPath().startsWith(checkoutRoot.toPath())) {
            throw GradleException(
                "Release keystore must be stored outside the repository checkout; use a private path or secrets manager."
            )
        }
    }
}

tasks.named("preBuild").configure {
    dependsOn(bundleWebDashboard)
    dependsOn(buildNativeE2ee)
}

tasks.configureEach {
    val releasePackagingTask = name.contains("Release", ignoreCase = true) &&
        (name.startsWith("package", ignoreCase = true) ||
            name.startsWith("bundle", ignoreCase = true) ||
            name.startsWith("sign", ignoreCase = true) ||
            name.startsWith("validateSigning", ignoreCase = true))
    if (releasePackagingTask) dependsOn(validateMeshnetReleaseSigning)
}

android {
    namespace = "com.meshnet.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.meshnet.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += setOf("arm64-v8a", "x86_64") }
    }

    signingConfigs {
        create("meshnetRelease") {
            storeFile = releaseStoreFilePath?.let { project.file(it) }
            storePassword = releaseStorePassword
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword
        }
    }

    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("meshnetRelease")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }


    packaging {
        resources {
            excludes += setOf("libsignal_jni*.dylib", "signal_jni*.dll")
        }
    }

}

// Roadmap Kotlin source products are copied into separate task outputs. This avoids
// treating individual Markdown files as Android source directories and keeps tests out
// of the production APK.
val roadmapSourceDirectory = repositoryRoot.resolve("roadmap-scaffold")
val roadmapMainSources = tasks.register<PrepareRoadmapKotlinSources>("prepareRoadmapMainSources") {
    sourceDirectory.set(roadmapSourceDirectory)
    outputDirectory.set(layout.buildDirectory.dir("generated/roadmap-kotlin/main"))
    includeTests.set(false)
}
val roadmapAndroidTestSources = tasks.register<PrepareRoadmapKotlinSources>("prepareRoadmapAndroidTestSources") {
    sourceDirectory.set(roadmapSourceDirectory)
    outputDirectory.set(layout.buildDirectory.dir("generated/roadmap-kotlin/androidTest"))
    includeTests.set(true)
}
androidComponents.onVariants { variant ->
    variant.sources.jniLibs?.addGeneratedSourceDirectory(
        buildNativeE2ee, BuildNativeE2ee::outputDirectory
    )
    variant.sources.kotlin?.addGeneratedSourceDirectory(
        roadmapMainSources, PrepareRoadmapKotlinSources::outputDirectory
    )
    variant.androidTest?.sources?.kotlin?.addGeneratedSourceDirectory(
        roadmapAndroidTestSources, PrepareRoadmapKotlinSources::outputDirectory
    )
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

val enableSignalProtocol = providers.gradleProperty("meshnet.enableSignalProtocol").orNull == "true"
val acceptSignalAgpl = providers.gradleProperty("meshnet.acceptSignalAgpl").orNull == "true"
if (enableSignalProtocol && !acceptSignalAgpl) {
    throw GradleException("Signal Protocol integration is AGPLv3; set -Pmeshnet.acceptSignalAgpl=true only after legal review.")
}

dependencies {
    implementation("androidx.annotation:annotation:1.11.0")
    implementation("androidx.webkit:webkit:1.18.0")
    implementation("com.solanamobile:mobile-wallet-adapter-clientlib-ktx:2.2.1")
    // WebRTC media plane; signalling and TURN credentials are provided by MeshNet infra.
    implementation("io.getstream:stream-webrtc-android:1.3.10")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Signal is deliberately opt-in: both Android and client artifacts are required and
    // AGPLv3 implications must be accepted by the project owner before bundling.
    if (enableSignalProtocol) {
        implementation("org.signal:libsignal-android:0.86.5")
        implementation("org.signal:libsignal-client:0.86.5")
    }
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("junit:junit:4.13.2")
}
