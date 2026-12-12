import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Fester Schlüssel: am PC aus keystore/keystore.properties, bei GitHub aus dem Secret DAYOS_KEY_PASS
val ksProps = Properties().apply {
    val f = rootProject.file("keystore/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val ksPass: String? = System.getenv("DAYOS_KEY_PASS") ?: ksProps.getProperty("pass")
val ksFile = rootProject.file("keystore/dayos.jks")

// Versionsnummer: GitHub zählt hoch, am PC fest 1000
val run = (System.getenv("GITHUB_RUN_NUMBER") ?: "0").toInt()

android {
    namespace = "com.dayplayer.dayos"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.dayplayer.dayos"
        minSdk = 26
        targetSdk = 34
        versionCode = 1000 + run
        versionName = "1.$run"
    }

    signingConfigs {
        create("dayos") {
            if (ksFile.exists() && ksPass != null) {
                storeFile = ksFile
                storePassword = ksPass
                keyAlias = "dayos"
                keyPassword = ksPass
            }
        }
    }

    buildTypes {
        debug {
            if (ksFile.exists() && ksPass != null) signingConfig = signingConfigs.getByName("dayos")
        }
        release { isMinifyEnabled = false }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
