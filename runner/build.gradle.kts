import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
}

val signingKeystore: String? = System.getenv("SIGNING_KEYSTORE_PATH")

android {
    namespace = "io.github.lazydroidhost.runner"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        minSdk = 28
        targetSdk = 36
        // Not the version of the main app: with each new one, older phones ask before every single Runner is updated.
        versionCode = libs.versions.runner.get().toInt()
        versionName = libs.versions.runner.get()
    }

    // The same app under several names. Android keeps the files of apps with different names apart.
    flavorDimensions += "number"
    productFlavors {
        for (number in 1..libs.versions.runners.get().toInt()) create("runner$number") {
            dimension = "number"
            // Never change these: the data of a web app is in its Runner, and Android would treat it as a different app.
            applicationId = "io.github.lazydroidhost.runner$number"
            manifestPlaceholders["number"] = "$number"
        }
    }

    signingConfigs {
        if (signingKeystore != null) {
            create("release") {
                storeFile = file(signingKeystore)
                storePassword = System.getenv("SIGNING_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        // Made small in both, because the main app carries all of them.
        configureEach {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        debug {
            applicationIdSuffix = ".debug"
            host("io.github.lazydroidhost.app.debug")
        }
        release {
            host("io.github.lazydroidhost.app")
            signingConfig = signingConfigs.getByName(if (signingKeystore != null) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        aidl = true
        buildConfig = true
    }

    packaging {
        resources { excludes += setOf("/META-INF/**", "/kotlin/**", "DebugProbesKt.bin", "kotlin-tooling-metadata.json") }
    }
}

/** The app whose programs it runs. */
fun com.android.build.api.dsl.ApplicationBuildType.host(name: String) {
    buildConfigField("String", "HOST", "\"$name\"")
    manifestPlaceholders["host"] = name
}

kotlin {
    jvmToolchain(25)
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}
