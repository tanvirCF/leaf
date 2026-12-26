plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// To publish a release, raise both values in gradle.properties and push to main.
val appVersion = providers.gradleProperty("appVersion").get()
val appVersionCode = providers.gradleProperty("appVersionCode").get().toInt()
val versionParts = appVersion.split(".").map(String::toInt).also { parts ->
    require(parts.size == 3 && parts[1] < 100 && parts[2] < 100) { "appVersion must look like 1.2.3" }
}
// Written out in gradle.properties because F-Droid reads it as text and can't calculate it.
(versionParts[0] * 10_000 + versionParts[1] * 100 + versionParts[2]).let {
    require(appVersionCode == it) { "appVersionCode must be $it for version $appVersion" }
}

// Set by the release workflow. Without it, github builds use the local debug key and don't look for updates.
val releaseKey: String? = System.getenv("LEAF_KEYSTORE")

android {
    namespace = "app.leaf.viewer"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.tanvircf.leaf"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersion
    }

    signingConfigs {
        if (releaseKey != null) create("release") {
            storeFile = file(releaseKey)
            storePassword = System.getenv("LEAF_KEYSTORE_PASSWORD")
            keyAlias = "leaf"
            keyPassword = System.getenv("LEAF_KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = releaseKey?.let { signingConfigs.getByName("release") }
        }
    }

    flavorDimensions += "store"
    productFlavors {
        // Published on GitHub Releases. Updates itself.
        create("github") {
            dimension = "store"
            buildConfigField("boolean", "UPDATES", "${releaseKey != null}")
            if (releaseKey == null) signingConfig = signingConfigs.getByName("debug")
        }
        // Built by F-Droid, which compares it with the signed copy on GitHub Releases. Without the key it stays
        // unsigned. Nothing in it may depend on the key or the machine, or the two no longer match.
        create("fdroid") {
            dimension = "store"
        }
    }

    // An encrypted list of libraries that only Google can read. F-Droid rejects APKs that contain it.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")

    testImplementation("junit:junit:4.13.2")
}
