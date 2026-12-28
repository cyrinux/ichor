plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    // Generates the "Open-source licenses" list from the resolved dependencies at build time.
    alias(libs.plugins.aboutlibraries.android)
    // Ships the committed baseline profile (src/main/generated/baselineProfiles) in every
    // release build; :baselineprofile regenerates it on a device (`just baseline-profile`).
    alias(libs.plugins.androidx.baselineprofile)
}

// The on-device model engine is part of the build unless -Pichor.localModel=false
// (ICHOR_LOCAL_MODEL=0 ./build.sh): see build_llm_jni in build.sh.
val localModel = (findProperty("ichor.localModel") as String?)?.toBoolean() ?: true

android {
    namespace = "name.levis.ichor"
    compileSdk {
        // 37.2: Compose 1.13 and termlib 0.4 need the 37.1 minor SDK or later (AAR metadata check).
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        // The Play build keeps the bare id; the open-source builds (GitHub releases, Obtainium,
        // debug) add ".foss" so both can be installed side by side and never update each other.
        applicationId = "name.levis.ichor"
        minSdk = 26
        targetSdk = 37
        // From scripts/version.sh (exported by build.sh); fallbacks for IDE builds.
        versionCode = System.getenv("ICHOR_BUILD_NUMBER")?.toIntOrNull() ?: 1
        versionName = System.getenv("ICHOR_VERSION") ?: "0.0.0-unknown"
        // The demo-mode smoke test (src/androidTest, run by the ui-smoke CI job).
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // GitHub repository the self-updater reads releases from (set by GitHub Actions).
        val updateRepo = System.getenv("GITHUB_REPOSITORY") ?: "cyrinux/ichor"
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
        // Off in the Play build: Play forbids self-updates and in-app donations outside its billing.
        buildConfigField("boolean", "SELF_UPDATE", "true")
        buildConfigField("boolean", "DONATIONS", "true")
        // On in the Play build: features funded with Play in-app products (Settings → About).
        buildConfigField("boolean", "FEATURE_FUNDING", "false")
        // On in the Play build: the Ichor Plus subscription (Settings → About → Ichor Plus).
        buildConfigField("boolean", "PLUS", "false")
        // The Play build's free tier and Pro (Entitlements): off everywhere, so every build is
        // unlimited. On in the play build type only; never in the FOSS builds.
        buildConfigField("boolean", "PAYWALL", "false")
        // The on-device model engine (libichorllm.so, built by build.sh): off with
        // -Pichor.localModel=false, and the app then hides the "This phone" provider.
        buildConfigField("boolean", "LOCAL_MODEL", localModel.toString())
    }

    // Release signing comes from env vars so CI (Forgejo) can inject secrets.
    val keystorePath = System.getenv("ICHOR_KEYSTORE")
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("ICHOR_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ICHOR_KEY_ALIAS")
                // Like lectarr: the key password defaults to the store password.
                keyPassword = System.getenv("ICHOR_KEY_PASSWORD") ?: System.getenv("ICHOR_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".foss"
            // en-XA (long accented text) and ar-XB (right to left) in Developer options: docs/build.md.
            isPseudoLocalesEnabled = true
        }
        release {
            applicationIdSuffix = ".foss"
            // No META-INF/version-control-info.textproto: AGP writes the commit from a clone but a
            // stub from a git worktree, so the same tag gave two APKs (CONTRIBUTING.md
            // "Reproducible builds"). The version name already names the build.
            vcsInfo.include = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
        // Google Play: the release build without the self-updater and donation links, shipped
        // as an App Bundle (`bundlePlay`). src/play/AndroidManifest.xml drops the install
        // permission. Signed with the release key, which doubles as the Play upload key.
        create("play") {
            initWith(getByName("release"))
            applicationIdSuffix = null
            buildConfigField("boolean", "SELF_UPDATE", "false")
            buildConfigField("boolean", "DONATIONS", "false")
            buildConfigField("boolean", "FEATURE_FUNDING", "true")
            buildConfigField("boolean", "PLUS", "true")
            // Free download with Ichor Pro: the free tier, the Pro gates and the Pro screen
            // (Entitlements). Installs from before FREE_SWITCH_AT (LegacyAccess.kt) keep Pro.
            buildConfigField("boolean", "PAYWALL", "true")
            // :core-widget has no play build type.
            matchingFallbacks += listOf("release")
        }
    }

    // The store behind feature funding and updates: Play Billing and Play in-app updates in
    // src/play, none in src/foss (shared by the open-source builds), so the proprietary Play
    // libraries never reach their APKs.
    // src/foss/res tells them apart from the Play build on a home screen (name and icon).
    sourceSets {
        // build.sh writes app/build/llm-jni/<abi>/libichorllm.so (absent in the check build).
        if (localModel) getByName("main").jniLibs.directories.add("build/llm-jni")
        getByName("debug").kotlin.directories.add("src/foss/java")
        getByName("release").kotlin.directories.add("src/foss/java")
        getByName("debug").res.directories.add("src/foss/res")
        getByName("release").res.directories.add("src/foss/res")
    }

    // One APK per ABI (app-<abi>-<buildType>.apk), each with only its own native libraries.
    // The list must match the Go core targets in build.sh.
    // Off for App Bundles (bundlePlay): Play splits by ABI itself, and optimized resource
    // shrinking refuses bundles built alongside multiple APKs (issuetracker 402800800).
    val buildingBundle = gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }
    splits {
        abi {
            isEnable = !buildingBundle
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    // Compress native libraries in the APK (extracted at install). The Go core shrinks from
    // ~35 MB to ~10 MB, which matters for a sideloaded/self-updated APK; ELF segments stay
    // 16 KB-aligned, so the Android 15+ page-size requirement still holds.
    packaging {
        jniLibs { useLegacyPackaging = true }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Lists the app's languages in Android 13+ per-app language settings (res/resources.properties).
    androidResources {
        generateLocaleConfig = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Full Lint in `./build.sh check` (:app:lintDebug, the open-source sources): the findings
    // recorded in lint-baseline.xml are known, any new one fails the check (CONTRIBUTING.md,
    // "Checks"). Warnings stay warnings; errors fail.
    lint {
        baseline = file("lint-baseline.xml")
        abortOnError = true
        warningsAsErrors = false
        checkDependencies = false
        disable += listOf(
            // "--" in the strings is a command-line flag (`--roles os:reader`), never a dash.
            "TypographyDashes",
            // Its dictionary flags product and protocol names in translations (Garage, Magic
            // Packet, age1 keys); the translation checks own spelling.
            "Typos",
        )
    }
}

// The licenses screen. Gradle dependencies are collected automatically; the Go core's modules
// (generated by scripts/go-licenses.py) and the bundled icon sets are invisible to Gradle and
// declared in aboutlibraries/libraries/. License texts are fetched from SPDX at build time.
aboutLibraries {
    collect {
        configPath = file("aboutlibraries")
    }
    export {
        // Unused by the screen; keeps the generated JSON (and the APK) small.
        excludeFields.addAll("developers", "funding")
    }
    library {
        duplicationMode = com.mikepenz.aboutlibraries.plugin.DuplicateMode.MERGE
    }
}

// The profile is generated by hand on a device and committed, so release builds never need one.
// One file in src/main serves the release and play builds alike.
baselineProfile {
    mergeIntoMain = true
    saveInSrc = true
    automaticGenerationDuringBuild = false
}

// The generator installs the nonMinifiedRelease build the plugin adds. Without the release key
// (CI, most checkouts) it would come out unsigned and refuse to install: sign it with the debug
// key then. It is never published.
androidComponents {
    finalizeDsl { android ->
        android.buildTypes.findByName("nonMinifiedRelease")?.let { type ->
            if (type.signingConfig == null) type.signingConfig = android.signingConfigs.getByName("debug")
        }
    }
}

// The play build type only flips three flags on release, so its fatal-lint pass (lintVital,
// about three minutes) would repeat lintVitalRelease's; the release build keeps it.
tasks.configureEach {
    if (name.matches(Regex("lintVital\\w*Play|generatePlayLintVital\\w*"))) enabled = false
}

dependencies {
    implementation(files("libs/ichorgo.aar"))
    implementation(project(":core-widget"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    // List-detail panes on tablets and unfolded foldables (ui/components/Panes.kt).
    implementation(libs.compose.material3.adaptive)
    implementation(libs.compose.material3.adaptive.layout)
    implementation(libs.compose.material3.adaptive.navigation)
    implementation(libs.compose.material.icons)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    // QR codes: the import scanner's decoder and the encoder for sharing an issued talosconfig.
    // Pure Java, no Android or Google Play deps, so the open-source APK stays free.
    implementation(libs.zxing.core)
    // Push from ichor-relay: the UnifiedPush connector (Apache-2.0, no Google Play deps), not the FCM distributor.
    implementation(libs.unifiedpush.connector)
    implementation(libs.termlib)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.aboutlibraries.compose.m3)
    // Security keys (YubiKey…) over NFC and USB for the app lock: Yubico's SDK talks CTAP2 to
    // the key itself, no Play Services. It logs through SLF4J; the no-op binding keeps it quiet.
    implementation(libs.yubikit.android)
    implementation(libs.yubikit.fido)
    implementation(libs.slf4j.nop)
    // Compiles the baseline profile at install time where the store does not (sideloads, F-Droid).
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))
    // Feature funding, in-app updates and reviews, and Sign in with Google for GKE, Play build only (see
    // sourceSets above).
    "playImplementation"(libs.billing)
    "playImplementation"(libs.play.app.update)
    "playImplementation"(libs.play.review)
    "playImplementation"(libs.play.services.auth)
    // The Wear OS tile's Data Layer sync (src/play/.../wear); the open-source builds have none.
    "playImplementation"(libs.play.services.wearable)
    debugImplementation(libs.compose.ui.tooling)
    // Hosts the Compose test rule's empty activity in debug builds only.
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
}
