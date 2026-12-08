plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.vnchflex.vietkeyboard"
    compileSdk = 35

    val propVersionCode = project.findProperty("versionCode")?.toString()?.toIntOrNull()
    val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
    val gitCommitCount = runCatching {
        providers.exec {
            commandLine("git", "rev-list", "--count", "HEAD")
        }.standardOutput.asText.get().trim().toIntOrNull()
    }.getOrNull()
    val computedVersionCode = propVersionCode
        ?: ciRunNumber?.let { 100 + it }
        ?: gitCommitCount?.let { 100 + it }
        ?: 100

    defaultConfig {
        applicationId = "com.vnchflex.vietkeyboard"
        minSdk = 26
        targetSdk = 35
        versionCode = computedVersionCode
        versionName = "1.60.$computedVersionCode"
        base.archivesName.set("vnchflex-$versionName")

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    applicationVariants.all {
        val variant = this
        outputs.all {
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
                "vnchflex-${variant.versionName}.apk"
        }
    }

    signingConfigs {
        create("persistent") {
            storeFile = file("vnchflex-signing.jks")
            storePassword = "vnchflex123"
            keyAlias = "vnchflex"
            keyPassword = "vnchflex123"
            enableV1Signing = true
            enableV2Signing = true
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("persistent")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("persistent")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    androidResources {
        noCompress += listOf("gz", "onnx")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
