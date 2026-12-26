plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Version: bump versionName (and the code with it) in the pull request that should produce a new release (the release
// workflow, once it exists, publishes a GitHub Release when no tag v<versionName> exists yet).
val engramVersionName = "0.7.1"
val engramVersionCode = 701

// `-Pengram.x86_64=true`: the release build for x86_64 emulators only (D442), for the other Cosmos apps' end-to-end tests, never for a
// phone. Its own build directory (app/build/x86_64), so the phone APKs of a normal build are neither rebuilt nor touched, and it makes
// one APK, app-x86_64-release.apk: the phone APKs and the universal one stay ARM only.
val x86Only = providers.gradleProperty("engram.x86_64").orNull == "true"
if (x86Only) layout.buildDirectory.set(layout.projectDirectory.dir("build/x86_64"))

// config/cosmos-trust.json with the certificate fingerprints filled in from the environment (the repository variables ENGRAM_CERT_SHA256,
// VALENCE_CERT_SHA256 and so on). The result is an asset of the app: the one place the provider reads its allowlist from.
// A variable is empty, or holds one SHA-256 fingerprint, or two for a key rotation (separated by a comma or spaces; colons inside a
// fingerprint are fine). Anything else fails the build: a typo must not silently pin nothing, or the wrong thing. When a variable is
// empty, the app's committed `cert` in config/cosmos-trust.json (its public signing fingerprint) is used instead; an app with neither
// never matches. So the variable overrides the committed fingerprint, and the suite trusts its siblings out of the box without one.
abstract class ResolveTrust : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val config: RegularFileProperty
    @get:Input abstract val fingerprints: MapProperty<String, String>
    @get:OutputDirectory abstract val outDir: DirectoryProperty

    private fun parse(variable: String, raw: String): List<String> {
        val parts = raw.split(Regex("[,\\s]+")).filter { it.isNotEmpty() }
        val normalised = parts.map { p ->
            val x = p.filter { it != ':' }.lowercase()
            if (x.length != 64 || !x.all { it in '0'..'9' || it in 'a'..'f' }) {
                throw GradleException("$variable: \"${p.take(24)}${if (p.length > 24) "..." else ""}\" is not a SHA-256 fingerprint (64 hex digits, colons allowed). " +
                    "Give one fingerprint, or two separated by a comma or a space for a key rotation, or leave the variable empty.")
            }
            x
        }.distinct()
        if (normalised.size > 2) throw GradleException("$variable: ${normalised.size} fingerprints; at most two (a key rotation overlap) are allowed.")
        return normalised
    }

    @TaskAction fun run() {
        val root = groovy.json.JsonSlurper().parse(config.get().asFile) as Map<*, *>
        val apps = (root["apps"] as List<*>).map { a ->
            a as Map<*, *>
            val variable = a["certVar"] as String
            // the repository variable overrides; when it is empty, the committed public fingerprint (`cert`) is used, so the suite trusts
            // its siblings out of the box. An app with neither matches nothing.
            val fromVar = fingerprints.get()[variable].orEmpty()
            val raw = fromVar.ifBlank { (a["cert"] as? String).orEmpty() }
            // point a build error at the value that was actually bad: the variable, or the committed cert it fell back to
            val source = if (fromVar.isBlank() && raw.isNotBlank()) "$variable (the committed cert in config/cosmos-trust.json)" else variable
            linkedMapOf("name" to a["name"], "package" to a["package"], "certs" to parse(source, raw), "classes" to a["classes"])
        }
        val out = outDir.get().asFile.resolve("cosmos-trust.json")
        out.parentFile.mkdirs()
        out.writeText(groovy.json.JsonOutput.toJson(linkedMapOf("v" to 1, "apps" to apps)))
    }
}

// The Android runtime for Robolectric (D412), copied where robolectric.dependency.dir points; only this one jar, nothing it depends on.
val robolectricAndroidAll: Configuration by configurations.creating { isTransitive = false }
val syncRobolectricJars by tasks.registering(Sync::class) {
    from(robolectricAndroidAll)
    into(layout.buildDirectory.dir("robolectric-jars"))
}

android {
    namespace = "io.github.namanwtf.engram"
    // the Compose libraries need API 37.1 or newer; AGP fetches the matching platform
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.namanwtf.engram"
        // Android 8.0: TEE-backed AES-GCM Keystore keys (StrongBox on API 28+ where present), adaptive icons, channels, JobScheduler content triggers.
        minSdk = 26
        targetSdk = 36
        versionCode = engramVersionCode
        versionName = engramVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        testInstrumentationRunnerArguments["timeout_msec"] = "180000"
        // the tests of the real model files run only from .github/workflows/models.yml, which passes the files (docs/decisions.md D383)
        testInstrumentationRunnerArguments["notAnnotation"] = "io.github.namanwtf.engram.RealModels"
    }

    // Release signing: the release workflow writes the keystore to the runner's temp dir and passes its location and passwords
    // through these environment variables. Nothing is stored in the repository, and there is no fallback key.
    signingConfigs {
        val ksFile = System.getenv("ENGRAM_RELEASE_KEYSTORE_FILE")
        if (!ksFile.isNullOrEmpty()) {
            create("engramRelease") {
                storeFile = file(ksFile)
                storePassword = System.getenv("ENGRAM_RELEASE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ENGRAM_RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("ENGRAM_RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // a debug build installs next to the release app instead of replacing it
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            buildConfigField("boolean", "DEBUG_TRUST", "true")
            // the emulators in CI are x86_64 (an x86_64-only build, D442, sets none: its split alone says which ABI, as AGP requires
            // without a universal APK)
            if (!x86Only) ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            buildConfigField("boolean", "DEBUG_TRUST", "false")
            // Phones are ARM. The speech engine's native library is 20 to 35 MB per ABI, so x86 and x86_64 (emulators, a few
            // Chromebooks) are left out of the release APK; see docs/decisions.md D50.
            // the x86_64 test APK is the one exception (D442), built on its own with -Pengram.x86_64=true: its split alone says x86_64
            if (!x86Only) ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
            signingConfigs.findByName("engramRelease")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }

    sourceSets["main"].aidl.directories.add(rootProject.file("spec/aidl").path)

    // One APK per phone ABI next to the universal one (D440): an arm64 phone downloads about 16 MB instead of 25 MB. The universal
    // APK stays for installing by hand. Each holds only the ABIs the build type keeps (abiFilters above).
    splits {
        abi {
            isEnable = true
            reset()
            if (x86Only) include("x86_64") else include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = !x86Only
        }
    }

    // English is the only language of Engram's own text; the libraries' translations of their few strings are left out
    androidResources {
        localeFilters += listOf("en")
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // ONNX Runtime's native libraries are compressed in the APK (about a third of their size) and unpacked once at install: a much
        // smaller download for the ABIs each build type keeps (docs/decisions.md D50, D72)
        jniLibs.useLegacyPackaging = true
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        // The screenshot tests (Robolectric and Roborazzi, docs/screens/README.md) run only with -Pscreenshots, and write the pictures in
        // docs/screens. Robolectric reaches into java.io on a recent JDK.
        val screenshots = providers.gradleProperty("screenshots").isPresent
        val screensDir = rootProject.file("docs/screens").absolutePath
        // Robolectric runs offline on the Android runtime Gradle fetched (D412): its own downloader failed on CI runners even with retries.
        val robolectricDir = layout.buildDirectory.dir("robolectric-jars")
        unitTests.all {
            it.jvmArgs("--add-opens=java.base/java.io=ALL-UNNAMED", "--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
            it.dependsOn(syncRobolectricJars)
            // An input, not only a dependency: a new runtime version must not reuse an earlier test result.
            it.inputs.files(syncRobolectricJars).withPathSensitivity(PathSensitivity.NAME_ONLY)
            it.systemProperty("robolectric.offline", "true")
            it.systemProperty("robolectric.dependency.dir", robolectricDir.get().asFile.absolutePath)
            if (screenshots) {
                it.systemProperty("roborazzi.test.record", "true")
                it.systemProperty("engram.screens", screensDir)
            } else {
                it.exclude("io/github/namanwtf/engram/ui/screens/**")
            }
        }
    }
}

androidComponents {
    onVariants { variant ->
        val resolve = tasks.register<ResolveTrust>("resolveTrust${variant.name.replaceFirstChar { it.uppercase() }}") {
            config.set(rootProject.layout.projectDirectory.file("config/cosmos-trust.json"))
            fingerprints.set(
                listOf("ENGRAM_CERT_SHA256", "VALENCE_CERT_SHA256", "ATOM_CERT_SHA256", "ORBIT_CERT_SHA256", "KAON_CERT_SHA256")
                    .associateWith { providers.environmentVariable(it).getOrElse("") },
            )
            outDir.set(layout.buildDirectory.dir("generated/trust/${variant.name}"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(resolve, ResolveTrust::outDir)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.biometric)
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.sqlite)
    // speech to text (Whisper) and OCR on the phone; pinned to a release without a telemetry client, see docs/decisions.md D50, D71
    implementation(libs.onnxruntime.android)
    implementation(libs.androidx.exifinterface) // orientation of photos on Android 8 and 8.1 (ImageDecoder applies it from Android 9)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.window.size)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.compose.ui.tooling.preview)
    // miuix: the HyperOS components and theme Home, lock and first run are drawn with (docs/decisions.md D200)
    implementation(libs.miuix.ui)
    // its settings rows (ArrowPreference, the dropdowns): Settings and its pages (D220)
    implementation(libs.miuix.preference)
    // frosted translucent bars, ATOM's look (docs/decisions.md D446): GPU backdrop blur, plain-tint fallback when off
    implementation(libs.haze)
    implementation(libs.haze.blur)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    robolectricAndroidAll(libs.robolectric.android.all)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
