import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.Properties

plugins {
    // Gleiche Kotlin-Version wie die Android-App: der Kern wird aus denselben Quelldateien gebaut.
    id("org.jetbrains.kotlin.jvm") version "2.2.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.0"
    id("org.jetbrains.compose") version "1.8.2"
}

val appVersion = (project.findProperty("versionName") as String?) ?: "0.1.0"
val updateRepo = (project.findProperty("updateRepo") as String?) ?: "xmarzl/openmail"
// Klartext-HTTP nur für die lokale Entwicklung (`-PallowCleartext=true`) und nur zu Loopback. Pakete sind immer HTTPS.
val allowCleartext = (project.findProperty("allowCleartext") as String?) == "true"
val updateApiBase = if (allowCleartext) (project.findProperty("updateApiBase") as String?) ?: "https://api.github.com" else "https://api.github.com"

// Vorgaben der Anmeldeseite. Im Repo leer. Eigene Werte (nie einchecken):
// ~/.config/openmail/desktop-defaults.properties oder -PdefaultMailUrl=... beim Bauen.
val userDefaults = Properties().apply {
    val f = File(System.getProperty("user.home"), ".config/openmail/desktop-defaults.properties")
    if (f.exists() && project.findProperty("neutral") != "true") f.inputStream().use { load(it) }
}
fun buildDefault(name: String): String = (project.findProperty(name) as String?) ?: userDefaults.getProperty(name) ?: ""

// --- Gemeinsamer Kern: Quelldateien der Android-App ohne Android-Bezug ------------------------------------------
// Keine Kopie im Repo. Die Dateien werden beim Bauen aus android-app/ geholt, Tests inklusive.
val androidMain = "../android-app/app/src/main/kotlin/de/openmail/mail"
val androidTest = "../android-app/app/src/test/kotlin/de/openmail/mail"
val sharedMain = listOf(
    "Errors.kt", "Format.kt", "JmapClient.kt", "LoginConfig.kt", "MailText.kt", "Model.kt", "Net.kt", "OAuthClient.kt",
    "ServerPolicy.kt", "TokenSource.kt", "UiLogic.kt", "UpdateChecker.kt",
)
val sharedTest = listOf(
    "Fakes.kt", "FormatTest.kt", "JmapBulkTest.kt", "JmapClientTest.kt", "LoginConfigTest.kt", "MailTextTest.kt", "OAuthClientTest.kt",
    "ServerPolicyTest.kt", "SessionTokenSourceTest.kt", "UiLogicTest.kt", "UpdateCheckerTest.kt",
)

val syncSharedMain by tasks.registering(Sync::class) {
    from(androidMain) { include(sharedMain) }
    into(layout.buildDirectory.dir("shared/main"))
    doLast {
        val missing = sharedMain.filter { !destinationDir.resolve(it).exists() }
        check(missing.isEmpty()) { "Kern-Dateien fehlen in android-app: $missing" }
    }
}
val syncSharedTest by tasks.registering(Sync::class) {
    from(androidTest) { include(sharedTest) }
    into(layout.buildDirectory.dir("shared/test"))
}

val generateBuildInfo by tasks.registering {
    val out = layout.buildDirectory.dir("generated/buildinfo")
    val values = mapOf(
        "VERSION_NAME" to appVersion,
        "UPDATE_REPO" to updateRepo,
        "UPDATE_API_BASE" to updateApiBase,
        "DEFAULT_MAIL_URL" to buildDefault("defaultMailUrl"),
        "DEFAULT_ISSUER_URL" to buildDefault("defaultIssuerUrl"),
        "DEFAULT_CLIENT_ID" to buildDefault("defaultClientId"),
    )
    inputs.properties(values)
    inputs.property("allowCleartext", allowCleartext)
    outputs.dir(out)
    doLast {
        fun lit(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""
        val file = out.get().file("de/openmail/desktop/BuildInfo.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            "package de.openmail.desktop\n\n/** Beim Bauen erzeugt (build.gradle.kts). */\nobject BuildInfo {\n" +
                values.entries.joinToString("") { "    const val ${it.key} = ${lit(it.value)}\n" } +
                "    const val ALLOW_CLEARTEXT = $allowCleartext\n}\n",
        )
    }
}

kotlin {
    jvmToolchain(21)
    sourceSets {
        main {
            kotlin.srcDir(syncSharedMain)
            kotlin.srcDir(generateBuildInfo)
        }
        test { kotlin.srcDir(syncSharedTest) }
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    // Schlüsselbund des Systems (macOS Keychain, Windows Credential Manager). Keine eigene Krypto.
    implementation("com.github.javakeyring:java-keyring:1.0.4")
    // HTML-Mails werden zu Text gemacht. Es gibt keinen Browser in der App.
    implementation("org.jsoup:jsoup:1.24.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation(compose.desktop.uiTestJUnit4)
}

tasks.test {
    useJUnit()
    // Bildschirmfotos der Ansichten (ohne Bildschirm gerendert): -Pscreenshots=<Ordner>
    (project.findProperty("screenshots") as String?)?.let { systemProperty("openmail.screenshots", it) }
}

// macOS verlangt eine Paketversion ab 1.0.0. Solange die App 0.x heißt, wird nur die Paketnummer angehoben.
val macPackageVersion = appVersion.substringBefore('-').split('.').let { p ->
    if ((p.getOrNull(0)?.toIntOrNull() ?: 0) == 0) "1.${p.getOrElse(1) { "0" }}.${p.getOrElse(2) { "0" }}" else appVersion.substringBefore('-')
}

compose.desktop {
    application {
        mainClass = "de.openmail.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "OpenMail"
            packageVersion = appVersion.substringBefore('-')
            description = "OpenMail: Mail-Programm für den eigenen Server (JMAP, OAuth)"
            vendor = "OpenMail"
            // Die ersten vier nennt `./gradlew suggestRuntimeModules`. java.naming und jdk.crypto.ec braucht TLS
            // (Hostnamen in Zertifikaten, elliptische Kurven). Gebaut wird mit JDK 21.
            modules("java.instrument", "java.net.http", "jdk.security.auth", "jdk.unsupported", "java.naming", "jdk.crypto.ec")
            macOS {
                bundleID = "de.openmail.desktop"
                packageVersion = macPackageVersion
                dmgPackageVersion = macPackageVersion
                packageBuildVersion = macPackageVersion
                iconFile.set(project.file("packaging/icon.icns"))
            }
            windows {
                // Fest und nie ändern: Windows erkennt daran, dass ein neues Paket dieselbe App aktualisiert.
                upgradeUuid = "a3be39bf-7d95-4f03-987f-9096033a5826"
                menuGroup = "OpenMail"
                shortcut = true
                perUserInstall = true
                iconFile.set(project.file("packaging/icon.ico"))
            }
            linux {
                iconFile.set(project.file("packaging/icon.png"))
            }
        }
    }
}
