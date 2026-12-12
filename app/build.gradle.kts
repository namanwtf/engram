plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Version: bump versionName (and the code with it) in the pull request that should produce a new release (the release
// workflow, once it exists, publishes a GitHub Release when no tag v<versionName> exists yet).
val engramVersionName = "0.1.0"
val engramVersionCode = 100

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
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            buildConfigField("boolean", "DEBUG_TRUST", "false")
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

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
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
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.window.size)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.kotlin.test.junit)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
