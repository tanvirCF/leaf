plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// To publish a release, raise appVersion in gradle.properties and push to main.
val appVersion = providers.gradleProperty("appVersion").get()
val versionParts = appVersion.split(".").map(String::toInt).also { parts ->
    require(parts.size == 3 && parts[1] < 100 && parts[2] < 100) { "appVersion must look like 1.2.3" }
}

// Set by the release workflow. Without them, builds use the local debug key and don't look for updates.
val releaseKey: String? = System.getenv("LEAF_KEYSTORE")

android {
    namespace = "app.leaf.viewer"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.leaf.viewer"
        minSdk = 26
        targetSdk = 37
        versionCode = versionParts[0] * 10_000 + versionParts[1] * 100 + versionParts[2]
        versionName = appVersion
        buildConfigField("boolean", "UPDATES", "false")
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
            signingConfig = signingConfigs.getByName(if (releaseKey != null) "release" else "debug")
            buildConfigField("boolean", "UPDATES", "${releaseKey != null}")
        }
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
