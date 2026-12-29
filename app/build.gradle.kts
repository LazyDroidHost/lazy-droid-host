import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Release signing comes from environment variables, which the release workflow sets from the
// repository secrets. Without them, release builds use the debug key.
val signingKeystore: String? = System.getenv("SIGNING_KEYSTORE_PATH")

android {
    namespace = "io.github.lazydroidhost.app"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        // Never change this: Android would treat the result as a different app.
        applicationId = "io.github.lazydroidhost.app"
        minSdk = 28
        // From 37 on, apps need an extra permission before the local network can reach them.
        targetSdk = 36
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "0.1.0-dev"
        buildConfigField("int", "RUNNERS", libs.versions.runners.get())
        buildConfigField("long", "RUNNER_VERSION", "${libs.versions.runner.get()}L")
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
        debug {
            // Installs next to a release build instead of replacing it.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            manifestPlaceholders["runnerSuffix"] = ".debug"
        }
        release {
            manifestPlaceholders["runnerSuffix"] = ""
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (signingKeystore != null) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    packaging {
        // cloudflared ships as lib/<abi>/libcloudflared.so. It has to be unpacked on install, because
        // Android lets apps run programs only from that folder.
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/INDEX.LIST", "/META-INF/*.kotlin_module")
        }
    }
}

// The Runners, in which web apps run, travel inside of this app. It speaks to them through the same interface files.
android.sourceSets.named("main") { aidl.directories += "../runner/src/main/aidl" }

abstract class CollectRunners : DefaultTask() {
    @get:InputFiles abstract val apks: ConfigurableFileCollection
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction fun collect() {
        val dir = out.get().dir("runners").asFile.apply { deleteRecursively(); mkdirs() }
        // Each one is in a folder with its name.
        apks.files.forEach { it.copyTo(File(dir, "${it.parentFile.parentFile.name}.apk")) }
        check(dir.list()!!.size == apks.files.size && apks.files.isNotEmpty()) { "Runners are missing: ${dir.list()!!.toList()}" }
    }
}

androidComponents.onVariants { variant ->
    val type = variant.buildType!!
    val collect = tasks.register<CollectRunners>("collect${variant.name.replaceFirstChar(Char::uppercase)}Runners") {
        dependsOn(":runner:assemble${type.replaceFirstChar(Char::uppercase)}")
        apks.from((1..libs.versions.runners.get().toInt()).map { rootProject.file("runner/build/outputs/apk/runner$it/$type/runner-runner$it-$type.apk") })
    }
    variant.sources.assets?.addGeneratedSourceDirectory(collect, CollectRunners::out)
}

kotlin {
    // Builds run on JDK 25. The bytecode in the APK stays Java 17, like compileOptions above.
    jvmToolchain(25)
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    implementation(project(":design"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.auto.head.response)
    implementation(libs.ktor.server.conditional.headers)
    implementation(libs.ktor.server.partial.content)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
}
