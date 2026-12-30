plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "com.kaaldhwani.antar"
    // 37 because Compose 1.12 (BOM 2026.09.00, and Haze 2.x) requires it. targetSdk stays 36.
    compileSdk = 37

    defaultConfig {
        applicationId = "com.kaaldhwani.antar"
        minSdk = 31
        targetSdk = 36
        versionCode = 11
        versionName = "1.1"
        // The day this version was made: the file itself can't tell.
        buildConfigField("String", "MADE", "\"30 Dec 2026\"")

        // arm64: for the phone. x86_64: for the emulator, with a stand-in unless src/debug/jniLibs has real engines.
        // The file for the phone is built with -PphoneOnly, which leaves the emulator's part out.
        ndk {
            abiFilters += "arm64-v8a"
            if (!providers.gradleProperty("phoneOnly").isPresent) abiFilters += "x86_64"
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // For the owner's own phone, not a store: the same key as the debug build, so it installs over it.
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    ndkVersion = "27.2.12479018"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    packaging {
        // Unpacked libraries: the NPU's loader opens its library as a file, not from inside the APK.
        jniLibs.useLegacyPackaging = true
        // Runs on the NPU, a chip the build's own strip tool doesn't know: it must arrive as it was made.
        jniLibs.keepDebugSymbols += "**/libhmx_prefill_skel.so"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    sourceSets {
        // Sample answers that both the laptop and Android have to judge alike.
        getByName("test").kotlin.directories.add("src/sharedTest/java")
        getByName("androidTest").kotlin.directories.add("src/sharedTest/java")
        // PatternTest looks through the app's own source.
        getByName("androidTest").assets.directories.add("src/main/java")
    }
    testOptions {
        unitTests {
            // Robolectric (Roborazzi screenshot tests) needs merged resources on the JVM.
            isIncludeAndroidResources = true
            // Robolectric's SDK 36 sandbox reads FileDescriptor internals; JDK 17+ hides them by default.
            all { it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED") }
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)

    debugImplementation(libs.leakcanary.android)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}
