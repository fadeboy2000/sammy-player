import java.util.Base64
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}


// Optional build-time defaults for the OpenSubtitles account (secrets.properties is git-ignored
// and never copied into the source backup). Values are lightly obfuscated, not encrypted.
val osSecrets = Properties().apply {
    rootProject.file("secrets.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun obf(v: String): String {
    val k = "SammyPlayer-wa".toByteArray()
    val b = v.toByteArray(Charsets.UTF_8)
    return Base64.getEncoder().encodeToString(ByteArray(b.size) { (b[it].toInt() xor k[it % k.size].toInt()).toByte() })
}

android {
    namespace = "com.mina.sammyplayer"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.mina.sammyplayer"
        minSdk = 23
        targetSdk = 34
        versionCode = 11
        versionName = "1.6.0"
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
        buildConfigField("String", "OS_KEY_SEED", "\"${obf(osSecrets.getProperty("OS_API_KEY", ""))}\"")
        buildConfigField("String", "OS_USER_SEED", "\"${obf(osSecrets.getProperty("OS_USER", ""))}\"")
        buildConfigField("String", "OS_PASS_SEED", "\"${obf(osSecrets.getProperty("OS_PASS", ""))}\"")
    }

    signingConfigs {
        create("release") {
            storeFile = file("../sammy-release.jks")
            storePassword = java.util.Properties().apply { rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }.getProperty("storePassword", "")
            keyAlias = "sammy"
            keyPassword = java.util.Properties().apply { rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }.getProperty("keyPassword", "")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources.excludes += listOf("META-INF/*.md", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/versions/**", "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA")
        jniLibs.useLegacyPackaging = true
    }
    buildFeatures { buildConfig = true }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.videolan.android:libvlc-all:3.7.8")
    implementation("com.hierynomus:smbj:0.13.0")
    implementation("com.rapid7.client:dcerpc:0.12.13")
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

android.testOptions.unitTests.isReturnDefaultValues = true
dependencies { testImplementation("junit:junit:4.13.2"); testImplementation("org.json:json:20240303") }
