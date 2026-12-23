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
    testOptions { unitTests.isReturnDefaultValues = true }      // AIO-Rechnung nutzt Farben (android.graphics)
    namespace = "com.dayplayer.dayos"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.dayplayer.dayos"
        minSdk = 26
        targetSdk = 34
        versionCode = 1000 + run
        versionName = "1.$run"
    }

    // Zwei Ausgaben: Tablet (Startbildschirm/System) und Handy (normale App neben deinen anderen Apps)
    flavorDimensions += "device"
    productFlavors {
        create("tablet") {
            dimension = "device"
            resValue("string", "app_name", "DayOS")
            resValue("string", "apk_name", "DayOS.apk")
        }
        create("phone") {
            dimension = "device"
            applicationIdSuffix = ".phone"
            resValue("string", "app_name", "DayOS Trading")
            resValue("string", "apk_name", "DayOS-Handy.apk")
        }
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

dependencies {
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")      // im Gerät eingebaut, im JVM-Test nicht
}
