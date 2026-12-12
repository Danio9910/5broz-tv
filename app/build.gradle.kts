import java.util.zip.ZipInputStream
import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.fivebroz.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.fivebroz.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 127
        versionName = "4.97"
    }

    // Signing key: CI decodes it from the KEYSTORE_BASE64 secret into
    // KEYSTORE_PATH (see SECURITY.md). The committed app/5broz.jks is only a
    // fallback until that secret exists; once it does, the file leaves the
    // repo (git rm --cached) with no build change. Its password lives only
    // in the CI secret KEYSTORE_PASSWORD. Without it the build still
    // compiles, but unsigned.
    val ksPass = System.getenv("KEYSTORE_PASSWORD").orEmpty()
    val ksPath = System.getenv("KEYSTORE_PATH").orEmpty()
    signingConfigs {
        create("family") {
            storeFile = if (ksPath.isNotEmpty()) file(ksPath) else file("5broz.jks")
            storePassword = ksPass
            keyAlias = "5broz"
            keyPassword = ksPass
        }
    }

    buildTypes {
        // What the family installs: shrunk and optimised by R8, with a start-up profile
        // (src/main/baseline-prof.txt) so Android pre-compiles the hot paths at install.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (ksPass.isNotEmpty()) signingConfig = signingConfigs.getByName("family")
            buildConfigField("boolean", "BENCH", "false")
        }
        // Same as release, test-signed, for measuring against other apps on CI emulators.
        create("bench") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            buildConfigField("boolean", "BENCH", "true")
        }
        // Like bench but not shrunk, so the code paths Android records keep their real names:
        // the CI writes those into src/main/baseline-prof.txt (see ci/profile.sh).
        create("profiling") {
            initWith(getByName("bench"))
            isMinifyEnabled = false
            isShrinkResources = false
            matchingFallbacks += listOf("release")
        }
        debug {
            buildConfigField("boolean", "BENCH", "false")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // TorrServer ships as a "native library" so Android installs it where apps may run it;
    // extracted (legacy packaging) because it is executed, not loaded.
    sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("torrserver-jni"))
    packaging { jniLibs { useLegacyPackaging = true } }
    // The face model ("in this scene"), fetched at build time like TorrServer; kept uncompressed
    // so it can be mapped straight from the APK.
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("facemodel"))
    androidResources { noCompress.add("tflite") }
}

// MobileFaceNet (foamliu/MobileFaceNet, Apache-2.0) as exported by Qualcomm AI Hub Models (BSD-3).
val faceModelUrl = "https://qaihub-public-assets.s3.us-west-2.amazonaws.com/qai-hub-models/models/mobile_facenet/releases/v0.67.0/mobile_facenet-tflite-float.zip"
val faceModelSha = "153e303d70dcefa0b5052c0a1719dde417eb6f48020cd13f5bdc6e39c48c59f7"
val fetchFaceModel by tasks.registering {
    val outDir = layout.buildDirectory.dir("facemodel")
    outputs.dir(outDir)
    doLast {
        fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        val out = outDir.get().file("mobile_facenet.tflite").asFile
        if (out.exists() && (faceModelSha.isEmpty() || sha(out) == faceModelSha)) return@doLast
        out.parentFile.mkdirs()
        ZipInputStream(URI(faceModelUrl).toURL().openStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.name.endsWith(".tflite")) { out.outputStream().use { o -> z.copyTo(o) }; break }
            }
        }
        check(out.exists() && out.length() > 100_000) { "face model missing from the zip" }
        println("face model sha256 ${sha(out)} size ${out.length()}")
        check(faceModelSha.isEmpty() || sha(out) == faceModelSha) { "face model checksum mismatch" }
    }
}
tasks.named("preBuild") { dependsOn(fetchFaceModel) }

// Reliability gate: the release build (what CI publishes) first runs the unit
// tests — remote tile geometry, channel matching, lineups, alert diff — so a
// broken invariant blocks the APK instead of reaching the family's devices.
// (Workflow files cannot be pushed by the agent; this keeps the gate in code.)
tasks.configureEach { if (name == "assembleRelease") dependsOn("testDebugUnitTest") }

// TorrServer (github.com/YouROK/TorrServer, GPL-3.0), pinned to a release and checked by SHA-256.
val torrServerRelease = "MatriX.152"
val torrServerBins = mapOf(
    "arm64-v8a" to ("TorrServer-android-arm64" to "168045641261c30cef6ce035ad0d14cda74b143f242f844a0733b04680401522"),
    "armeabi-v7a" to ("TorrServer-android-arm7" to "b0268b7394aa070b9272d94314dddc39d986f20dffb7ce582514a301fe15f486"),
    "x86_64" to ("TorrServer-android-amd64" to "f57e5b4df291cb6c66e669818350388b71c90ca5429e23b002bda5d921ef4810"),
    "x86" to ("TorrServer-android-386" to "1c46ec806f104606f6054ac6404cd67d41fde2b56917be028d37f1055c591a0b"),
)
val fetchTorrServer by tasks.registering {
    val outDir = layout.buildDirectory.dir("torrserver-jni")
    outputs.dir(outDir)
    doLast {
        fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        torrServerBins.forEach { (abi, bin) ->
            val (name, want) = bin
            val out = outDir.get().file("$abi/libtorrserver.so").asFile
            if (out.exists() && sha(out) == want) return@forEach
            out.parentFile.mkdirs()
            URI("https://github.com/YouROK/TorrServer/releases/download/$torrServerRelease/$name").toURL().openStream().use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            check(sha(out) == want) { "TorrServer $name checksum mismatch" }
        }
    }
}
tasks.named("preBuild") { dependsOn(fetchTorrServer) }

// Test (debug) builds report version 1, so the emulator test always gets offered
// the published update and can exercise the real download flow.
androidComponents {
    onVariants(selector().withBuildType("debug")) { v ->
        v.outputs.forEach { it.versionCode.set(1) }
    }
    // Real phones and TVs are ARM: the published APK carries TorrServer only for ARM
    // (x86 copies stay in test builds for the emulators). Keeps one APK for everyone.
    onVariants { v ->
        if (v.buildType != "debug") {
            v.packaging.jniLibs.excludes.addAll(listOf("lib/x86/libtorrserver.so", "lib/x86_64/libtorrserver.so", "lib/x86/libtensorflowlite_jni.so", "lib/x86_64/libtensorflowlite_jni.so"))
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.05.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.navigation:navigation-compose:2.9.0")

    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.palette:palette-ktx:1.0.0")

    // Built-in torrent engine (plays without a debrid service, like Stremio).
    implementation(project(":torrent"))
    val lt = "2.1.0-39"
    implementation("org.libtorrent4j:libtorrent4j-android-arm:$lt")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:$lt")
    implementation("org.libtorrent4j:libtorrent4j-android-x86_64:$lt")
    // 32-bit x86 only matters for the Android TV emulator in CI — kept out of the release APK.
    debugImplementation("org.libtorrent4j:libtorrent4j-android-x86:$lt")
    "benchImplementation"("org.libtorrent4j:libtorrent4j-android-x86:$lt")
    // names each composable in performance traces (benchmark builds only)
    "benchImplementation"("androidx.compose.runtime:runtime-tracing")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // on-device face matching for "in this scene"
    implementation("com.google.ai.edge.litert:litert:1.4.2")

    val media3 = "1.6.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-session:$media3")
    // Software audio decoders (AC3, E-AC3, DTS, TrueHD…) so "5.1" releases play on every device, like VLC.
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:$media3+1")
    implementation("androidx.tvprovider:tvprovider:1.0.0")
    // QR on the TV so a phone can become its remote
    implementation("com.google.zxing:core:3.5.3")
    // daily new-episode check and the home-screen widget refresh
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    // installs the start-up profiles (ours and the libraries') on sideloaded installs too
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    // real-device frame timing per screen (JankStats)
    implementation("androidx.metrics:metrics-performance:1.0.0-beta01")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    // Unit tests: remote grid geometry, channel matching, lineups, alerts diff.
    testImplementation("junit:junit:4.13.2")
}
