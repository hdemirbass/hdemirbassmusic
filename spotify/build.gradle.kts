import java.util.Properties

plugins {
    id("com.android.library")
    alias(libs.plugins.kotlin.serialization)
}

val nativeJniOut = layout.buildDirectory.dir("generated/jniLibs")

// Same NDK as :app (app/build.gradle.kts). Keep the two values identical.
val pinnedNdkVersion = "27.0.12077973"

android {
    namespace = "com.hdemirbassmusic.spotify"
    sourceSets { getByName("main") { jniLibs.srcDir(file("build/generated/jniLibs")) } }
    compileSdk = 37
    ndkVersion = pinnedNdkVersion
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

kotlin { jvmToolchain(21) }

// Native Spotify engine (Rust, librespot), cross-compiled with cargo-ndk.
//
// Toolchain lookup, first match wins (works on Linux, macOS and Windows):
//   1. the project-local toolchain in .tools/cargo (+ .tools/rustup), if present;
//   2. $CARGO_HOME/bin, then ~/.cargo/bin (the rustup default);
//   3. cargo on PATH.
// cargo-ndk must sit next to cargo or be on PATH, and the pinned NDK must be installed
// in the Android SDK. Without them the task is skipped and the app runs without Spotify
// playback, unless -PrequireSpotifyNative=true is set (release CI), which fails the build.
// -PspotifyNativeAbis=arm64-v8a,x86_64 overrides the ABIs that are built.
val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
val exeSuffix = if (isWindows) ".exe" else ""
val systemPath = System.getenv("PATH").orEmpty().split(File.pathSeparator).filter { it.isNotBlank() }

val localCargoHome = rootProject.file(".tools/cargo")
val localRustupHome = rootProject.file(".tools/rustup")
val usesLocalToolchain = File(localCargoHome, "bin/cargo$exeSuffix").isFile
val cargoBinDir: File? = listOfNotNull(
    File(localCargoHome, "bin").takeIf { usesLocalToolchain },
    System.getenv("CARGO_HOME")?.takeIf { it.isNotBlank() }?.let { File(it, "bin") },
    File(System.getProperty("user.home"), ".cargo/bin"),
).firstOrNull { File(it, "cargo$exeSuffix").isFile }
    ?: systemPath.map(::File).firstOrNull { File(it, "cargo$exeSuffix").isFile }
val cargoExe: File? = cargoBinDir?.let { File(it, "cargo$exeSuffix") }
val hasCargoNdk = (listOfNotNull(cargoBinDir) + systemPath.map(::File)).any { File(it, "cargo-ndk$exeSuffix").isFile }

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}
val androidSdkDir: File? = listOfNotNull(
    System.getenv("ANDROID_HOME"),
    System.getenv("ANDROID_SDK_ROOT"),
    localProperties.getProperty("sdk.dir"),
    if (isWindows) File(System.getProperty("user.home"), "AppData/Local/Android/Sdk").path else null,
).map(::File).firstOrNull { it.isDirectory }
val pinnedNdkDir: File? = androidSdkDir?.let { File(it, "ndk/$pinnedNdkVersion") }?.takeIf { it.isDirectory }

val spotifyNativeAbis = (findProperty("spotifyNativeAbis") as String?)
    ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
    ?.takeIf { it.isNotEmpty() } ?: listOf("arm64-v8a")
val requireSpotifyNative = findProperty("requireSpotifyNative") == "true"

val missingNativeTools = listOfNotNull(
    "cargo (install Rust with rustup)".takeIf { cargoExe == null },
    "cargo-ndk (cargo install cargo-ndk)".takeIf { !hasCargoNdk },
    "Android NDK $pinnedNdkVersion (sdkmanager \"ndk;$pinnedNdkVersion\")".takeIf { pinnedNdkDir == null },
)
if (missingNativeTools.isNotEmpty()) {
    val message = "Spotify native engine skipped; missing: ${missingNativeTools.joinToString()}"
    if (requireSpotifyNative) throw GradleException("$message. Unset -PrequireSpotifyNative to build without it.")
    logger.warn("w: :spotify: $message. The app will run without Spotify playback.")
}

// On Windows, the old C:\MinGW assembler cannot target x86-64; prefer MSYS2's when it is installed.
val msysBin = File("C:\\msys64\\mingw64\\bin")
val nativePath = (
    listOfNotNull(msysBin.path.takeIf { isWindows && msysBin.isDirectory }, cargoBinDir?.path) +
        systemPath.filterNot { isWindows && it.equals("C:\\MinGW\\bin", ignoreCase = true) }
    ).distinct().joinToString(File.pathSeparator)

val buildSpotifyNative = tasks.register<Exec>("buildSpotifyNative") {
    // A plain property, not an onlyIf lambda: the lambda would capture the script object, which the
    // configuration cache cannot store.
    enabled = missingNativeTools.isEmpty()
    workingDir = file("native")
    inputs.dir("native/src")
    inputs.dir("native/vendor")
    inputs.files("native/Cargo.toml", "native/Cargo.lock")
    inputs.property("abis", spotifyNativeAbis)
    inputs.property("ndkVersion", pinnedNdkVersion)
    outputs.dir(nativeJniOut)
    environment("PATH", nativePath)
    if (usesLocalToolchain) {
        environment("CARGO_HOME", localCargoHome.path)
        environment("RUSTUP_HOME", localRustupHome.path)
    }
    environment("ANDROID_NDK_HOME", pinnedNdkDir?.path ?: "")
    environment("ANDROID_NDK_ROOT", pinnedNdkDir?.path ?: "")
    commandLine(
        listOf(cargoExe?.path ?: "cargo", "ndk") +
            spotifyNativeAbis.flatMap { listOf("-t", it) } +
            listOf("-o", nativeJniOut.get().asFile.path, "build", "--release"),
    )
}
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach { dependsOn(buildSpotifyNative) }

dependencies {
    implementation(libs.webkit)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.json)
    implementation(libs.ktor.client.encoding)
    implementation(libs.json)
    testImplementation(libs.junit)
    coreLibraryDesugaring(libs.desugaring)
}
