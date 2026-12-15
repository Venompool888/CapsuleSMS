plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.venompool888.capsulesms"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.venompool888.capsulesms"
        minSdk = 36
        targetSdk = 36
        versionCode = 4
        versionName = "0.4.0"
    }

    signingConfigs {
        val keystorePath = providers.environmentVariable("CAPSULE_SMS_KEYSTORE_PATH").orNull
        val storePassword = providers.environmentVariable("CAPSULE_SMS_KEYSTORE_PASSWORD").orNull
        val keyAliasValue = providers.environmentVariable("CAPSULE_SMS_KEY_ALIAS").orNull
        val keyPasswordValue = providers.environmentVariable("CAPSULE_SMS_KEY_PASSWORD").orNull
        if (listOf(keystorePath, storePassword, keyAliasValue, keyPasswordValue)
                .all { !it.isNullOrBlank() }) {
            create("release") {
                storeFile = file(keystorePath!!)
                this.storePassword = storePassword
                keyAlias = keyAliasValue
                keyPassword = keyPasswordValue
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    bundle {
        language {
            enableSplit = false
        }
    }

    lint {
        disable += setOf("AndroidGradlePluginVersion", "OldTargetApi")
    }
}

val allowUnsignedRelease = providers.gradleProperty("allowUnsignedRelease")
    .map { it.equals("true", ignoreCase = true) }
    .orElse(false)

gradle.taskGraph.whenReady {
    val buildingRelease = allTasks.any { task ->
        task.project == project && task.name.contains("Release") && (
            task.name.startsWith("assemble") ||
            task.name.startsWith("bundle") ||
            task.name.startsWith("package")
        )
    }
    if (buildingRelease && android.signingConfigs.findByName("release") == null && !allowUnsignedRelease.get()) {
        throw GradleException(
            "Release build requires signing env vars (CAPSULE_SMS_KEYSTORE_PATH, " +
                "CAPSULE_SMS_KEYSTORE_PASSWORD, CAPSULE_SMS_KEY_ALIAS, CAPSULE_SMS_KEY_PASSWORD) " +
                "or -PallowUnsignedRelease=true for local unsigned verification."
        )
    }
}

dependencies {
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation("com.klinkerapps:android-smsmms:5.2.6") {
        isTransitive = false
    }
    implementation("com.klinkerapps:logger:1.0.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
