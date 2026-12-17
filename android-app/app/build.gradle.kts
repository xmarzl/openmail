import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val appVersionName = (project.findProperty("versionName") as String?) ?: "0.1.0"
val appVersionCode = (project.findProperty("versionCode") as String?)?.toInt() ?: 1
// Quelle der Updates: GitHub-Repo mit Releases. Nur der Debug-Build darf die API-Adresse umbiegen (Tests).
val updateRepo = (project.findProperty("updateRepo") as String?) ?: "xmarzl/openmail"
val updateApiBaseDebug = (project.findProperty("updateApiBase") as String?) ?: "https://api.github.com"

// Vorgaben der Anmeldeseite. Im Repo sind sie leer, damit der öffentliche Quelltext keinen echten Server nennt.
// Eigene Werte (nie einchecken): Datei ~/.config/openmail/android-defaults.properties oder -PdefaultMailUrl=... beim Bauen.
val userDefaults = Properties().apply {
    val f = File(System.getProperty("user.home"), ".config/openmail/android-defaults.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun buildDefault(name: String): String = (project.findProperty(name) as String?) ?: userDefaults.getProperty(name) ?: ""
val defaultMailUrl = buildDefault("defaultMailUrl")
val defaultIssuerUrl = buildDefault("defaultIssuerUrl")
val defaultClientId = buildDefault("defaultClientId")

android {
    namespace = "de.openmail.mail"
    compileSdk = 35

    defaultConfig {
        applicationId = "de.openmail.mail"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
        buildConfigField("String", "DEFAULT_MAIL_URL", "\"$defaultMailUrl\"")
        buildConfigField("String", "DEFAULT_ISSUER_URL", "\"$defaultIssuerUrl\"")
        buildConfigField("String", "DEFAULT_CLIENT_ID", "\"$defaultClientId\"")
    }

    // Signierschlüssel nur aus der Umgebung (nie im Repo). Ohne Variablen bleibt der Release-Build unsigniert.
    val keystorePath = System.getenv("OPENMAIL_KEYSTORE")
    if (keystorePath != null) {
        signingConfigs {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("OPENMAIL_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("OPENMAIL_KEY_ALIAS")
                keyPassword = System.getenv("OPENMAIL_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // Klartext-HTTP nur im Debug-Build und nur gegen Loopback und 10.0.2.2 (Emulator-Host).
            buildConfigField("boolean", "ALLOW_CLEARTEXT", "true")
            buildConfigField("String", "UPDATE_API_BASE", "\"$updateApiBaseDebug\"")
        }
        release {
            buildConfigField("boolean", "ALLOW_CLEARTEXT", "false")
            buildConfigField("String", "UPDATE_API_BASE", "\"https://api.github.com\"")
            if (keystorePath != null) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.06.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.work:work-runtime-ktx:2.12.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
