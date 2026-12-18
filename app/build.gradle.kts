plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.typhon.peseditor"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.typhon.peseditor"
        minSdk = 29
        targetSdk = 34
        versionCode = 11
        versionName = "0.1"

        // Pure Kotlin: no NDK, no native libraries. The generated APK therefore runs on
        // any ARMv8.0-A (and ARMv7) Android device without ARMv8.2/LSE requirements.
        vectorDrawables.useSupportLibrary = true
    }

    // Ten UI variants share one save engine. UI 01 keeps the original application ID so it
    // installs over the existing app; UI 02..UI 10 get their own suffix and install side by side.
    flavorDimensions += "ui"
    productFlavors {
        val variants = listOf(
            "ui01" to "01 Command Pitch",
            "ui02" to "02 Parchment Almanac",
            "ui03" to "03 Midnight Arcade",
            "ui04" to "04 Control Room",
            "ui05" to "05 Five Step Caddy",
            "ui06" to "06 Green Screen Terminal",
            "ui07" to "07 Matchday Magazine",
            "ui08" to "08 Split Console",
            "ui09" to "09 Retro Scoreboard",
            "ui10" to "10 Carousel Deck"
        )
        variants.forEachIndexed { index, (flavorName, label) ->
            create(flavorName) {
                dimension = "ui"
                // UI 01 ships as the main app with the exact release version name.
                versionNameSuffix = if (index == 0) "" else "-UI%02d".format(index + 1)
                buildConfigField("int", "VARIANT_ID", "${index + 1}")
                manifestPlaceholders["appLabel"] = if (index == 0) "PES SAVE EDITOR" else "TYphon $label"
                if (index > 0) {
                    applicationIdSuffix = ".${flavorName}"
                }
            }
        }
    }

    signingConfigs {
        create("release") {
            // A dedicated, non-secret signing key generated for this project.
            // Kept in the repository only so the APK can be reinstalled over itself.
            storeFile = file("keystore/typhon-release.jks")
            storePassword = "typhon-release"
            keyAlias = "typhon"
            keyPassword = "typhon-release"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        // A second release variant that is byte-for-byte the release build minus the signature.
        // It leaves the normal `release` configuration untouched and produces
        // app-releaseUnsigned.apk, which is never signed by the build.
        create("releaseUnsigned") {
            initWith(getByName("release"))
            signingConfig = null
            matchingFallbacks += listOf("release")
            versionNameSuffix = "-unsigned"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-opt-in=kotlin.RequiresOptIn")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "META-INF/LICENSE*",
            "META-INF/*.kotlin_module"
        )
    }

    androidResources {
        noCompress += listOf("png")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // The largest fixture is a 12 MB payload; 1.5 GB is ample and keeps the test JVM
            // inside the memory of a small build host (a 3 GB heap got the daemon OOM-killed).
            it.maxHeapSize = "1536m"
            // Robolectric's file-backed ParcelFileDescriptor reaches java.io internals on JDK 17.
            it.jvmArgs("--add-opens=java.base/java.io=ALL-UNNAMED")
        }
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")

    // Compose UI tests run on the JVM with Robolectric, so no emulator is needed.
    testImplementation("org.robolectric:robolectric:4.12.2")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
