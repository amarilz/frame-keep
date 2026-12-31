import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}
dependencies {
    implementation(project(":shared"))
    androidTestImplementation(libs.androidx.testRunner)

    implementation(libs.androidx.activity.compose)

    implementation(libs.compose.uiToolingPreview)
    debugImplementation(libs.compose.uiTooling)
}

val appVersionFile = rootProject.layout.projectDirectory.file("AppVersion.xcconfig")
val appVersionSettings = Properties().apply {
    val contents = providers.fileContents(appVersionFile).asText.get()
    val settings = contents.lineSequence().joinToString("\n") { it.substringBefore("//") }
    settings.reader().use { load(it) }
}
val appVersion = requireNotNull(appVersionSettings.getProperty("APP_VERSION")?.trim()) {
    "APP_VERSION is required in AppVersion.xcconfig"
}
require(Regex("[0-9]+\\.[0-9]+\\.[0-9]+").matches(appVersion)) {
    "APP_VERSION in AppVersion.xcconfig must use MAJOR.MINOR.PATCH"
}
val appBuildNumber = requireNotNull(
    appVersionSettings.getProperty("APP_BUILD_NUMBER")?.trim()?.toIntOrNull()
        ?.takeIf { it in 1..2_100_000_000 },
) {
    "APP_BUILD_NUMBER in AppVersion.xcconfig must be an integer from 1 to 2100000000"
}

val asrOutput = layout.buildDirectory.dir("asr")
val buildAsr by tasks.registering(Exec::class) {
    val ndk = androidComponents.sdkComponents.ndkDirectory
    workingDir(rootDir)
    inputs.dir(rootDir.resolve("native"))
    outputs.dir(asrOutput)
    commandLine("bash", "native/build.sh", "android", asrOutput.get().asFile, ndk.get().asFile)
}

tasks.named("preBuild").configure { dependsOn(buildAsr) }

android {
    ndkVersion = "28.2.13676358"
    sourceSets.getByName("main") {
        assets.srcDir(asrOutput.get().dir("assets").asFile)
        jniLibs.srcDir(asrOutput.get().dir("jni").asFile)
    }
    namespace = "com.amarildo.framekeep"
    sourceSets.getByName("androidTest").assets.srcDir(rootProject.file("test-fixtures"))
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        ndk.abiFilters += "arm64-v8a"
        applicationId = "com.amarildo.framekeep"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = appBuildNumber
        versionName = appVersion
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    if (providers.gradleProperty("framekeep.integration").orNull == "true") {
        testBuildType = "integration"
    }
    buildTypes {
        create("integration") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".integration"
            matchingFallbacks += "debug"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}
