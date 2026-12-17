import java.util.Properties

plugins {
    id("com.android.application")
}

// Release key of Vault Safe only. It lives outside the repository: path from VSAFE_KEYSTORE_PROPS,
// otherwise ~/.config/vault-safe/keystore.properties (storeFile, storePassword, keyAlias, keyPassword).
// Without that file the release build is signed with the debug key.
val releaseProps = Properties().apply {
    val f = file(System.getenv("VSAFE_KEYSTORE_PROPS")
        ?: "${System.getProperty("user.home")}/.config/vault-safe/keystore.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}

android {
    namespace = "com.vaultsemplice.safe"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vaultsemplice.safe"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    signingConfigs {
        if (releaseProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = file(releaseProps.getProperty("storeFile"))
                storePassword = releaseProps.getProperty("storePassword")
                keyAlias = releaseProps.getProperty("keyAlias")
                keyPassword = releaseProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("org.bouncycastle:bcprov-jdk18on:1.81")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
