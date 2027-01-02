import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Signing passwords live in the git-ignored keystore.properties.
val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.mina.sammymusic"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.mina.sammymusic"
        minSdk = 23
        targetSdk = 34
        versionCode = 4
        versionName = "1.1.2"
        // -PonlineApi=http://10.0.2.2:8765 points both online sources at a local server, for the emulator.
        val test = project.findProperty("onlineApi") as String?
        buildConfigField("String", "AUDIUS_API", "\"${test ?: "https://api.audius.co"}/v1\"")
        buildConfigField("String", "RADIO_API", "\"${test ?: ""}\"")
    }
    // Where the app looks for a newer version; -PupdateApi=... for tests.
    defaultConfig.buildConfigField("String", "UPDATE_API", "\"${project.findProperty("updateApi") ?: "https://api.github.com/repos/fadeboy2000/sammy-player/releases?per_page=100"}\"")
    // Problem reports (as in SammyTVBOX): the key comes from the GitHub secret LOG_UPLOAD_TOKEN and is only masked, not secret,
    // in the APK, so it must be limited to the private repository of the reports. Without it nothing is sent.
    val logKey = (System.getenv("LOG_UPLOAD_TOKEN") ?: "").trim().let { t -> val m = "sammymusic-problem-log"; t.mapIndexed { i, c -> "%02x".format(c.code xor m[i % m.length].code) }.joinToString("") }
    defaultConfig.buildConfigField("String", "LOG_KEY", "\"$logKey\"")
    defaultConfig.buildConfigField("String", "LOG_REPO", "\"fadeboy2000/sammymusic-logs\"")
    defaultConfig.buildConfigField("String", "LOG_API", "\"${project.findProperty("logApi") ?: "https://api.github.com"}\"")
    signingConfigs {
        create("release") {
            storeFile = file("../sammy-release.jks")
            storePassword = keystoreProps.getProperty("storePassword", "")
            keyAlias = "sammy"
            keyPassword = keystoreProps.getProperty("keyPassword", "")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (keystoreProps.containsKey("storePassword")) signingConfig = signingConfigs.getByName("release")   // unsigned on GitHub
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources.excludes += listOf("META-INF/*.md", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/versions/**", "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA")
    }
    buildFeatures { buildConfig = true }
    lint { abortOnError = false; checkReleaseBuilds = false }
    testOptions.unitTests.isReturnDefaultValues = true
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    val media3 = "1.8.0"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.hierynomus:smbj:0.13.0")
    implementation("com.rapid7.client:dcerpc:0.12.13")
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
