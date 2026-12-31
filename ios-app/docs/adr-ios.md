# ADR: iOS-App

Stand: 31.12.2026. Entscheidungen der iOS-Session. Änderbar durch den Inhaber.

## Entscheidung 1: native App in Swift und SwiftUI, ab iOS 17

- Gewählt: Swift, SwiftUI, Mindestversion iOS 17. iPhone und iPad aus einem Ziel.
- Verworfen: Compose Multiplatform für iOS, eine Web-Ansicht als App.

Gründe:
- Schlüsselbund, Hintergrundaufgaben, Benachrichtigungen und die gehärtete Web-Ansicht sind Systembausteine von Apple. Aus Swift sind sie direkt erreichbar.
- iOS 17 bringt `@Observable`, `NavigationStack` und die Hintergrundaufgabe als SwiftUI-Baustein. Das spart Code.
- Die Desktop-App nutzt Compose. Für iOS müsste der Kotlin-Kern erst von der JVM gelöst werden (Entscheidung 2).

Folgen:
- Die Oberfläche ist ein drittes Mal geschrieben (Android, Desktop, iOS). Texte und Farben sind von Hand angeglichen.
- Geräte unter iOS 17 bleiben außen vor.

## Entscheidung 2: Das Protokoll ist in Swift neu geschrieben

- Gewählt: `Kern/` als Swift-Paket `OpenMailKern`, nur Foundation. Eng am Kotlin-Kern entlang: gleiche Regeln, gleiche Fehlertexte, die Testfälle übertragen.
- Verworfen für jetzt: den Kotlin-Kern der Android-App einbinden. Den Rust-Kern der Bridge einbinden.

Gründe:
- Der Kotlin-Kern hängt an der JVM: OkHttp, `java.time`, `java.io`, `java.net`. Auf iOS läuft er so nicht. Kotlin Multiplatform verlangt zuerst den Umbau auf Ktor oder eine eigene Netzschicht, auf `kotlinx-datetime` und auf Okio.
- Der Rust-Kern (`apple-mail-bridge/kern`) arbeitet blockierend (`ureq`). Die App braucht Abbruch und `async`. Dazu kämen UniFFI, Cross-Kompilierung für Gerät und Simulator und ein XCFramework im Bau.
- Der Umfang ist klein: Sitzung, Postfächer, Liste, Lesen, Ändern, Senden, Anhang, Quota. Rund 1.600 Zeilen mit Tests.
- Die Tests des Kerns laufen ohne Apple-Geräte, auch unter Linux. Das hat diese Session genutzt.

Folgen:
- Das Protokoll gibt es jetzt dreimal: Rust (Bridge), Kotlin (Android, Desktop), Swift (iOS). Eine Regeländerung muss an drei Stellen ankommen. Die übertragenen Tests fangen Abweichungen nur dort, wo es einen Test gibt.
- Bekannte Abweichungen vom Kotlin-Kern:
  - Klartext-Ausnahme nur für `127.0.0.1`, `localhost`, `::1`. Der Android-Emulator-Host `10.0.2.2` entfällt. Die App selbst erlaubt nie Klartext.
  - Konten der Sitzung: das Hauptkonto zuerst, die übrigen nach ID sortiert (JSON-Reihenfolge geht in Foundation verloren). Die Oberfläche sortiert ohnehin selbst.
  - Der Anhang wird im Speicher geladen (höchstens 50 MB), dann geschrieben. Android schreibt im Strom.
  - `linkHost` zerlegt die Adresse von Hand und kodiert Sonderzeichen-Domains mit eigenem Punycode (RFC 3492, nur Kleinschreibung, kein volles UTS 46). Grund: gleiches Ergebnis auf jeder Foundation-Version.
  - Weiterleitungen folgt die App nur zum selben Ursprung (Schema, Host, Port).
  - Update-Prüfer und Update-Regeln entfallen (Entscheidung 8).
- Offene Frage: ein gemeinsamer Kern für alle Apps. Zwei Wege: Kotlin Multiplatform (Kern von der JVM lösen, dann Android, Desktop und iOS aus einer Quelle) oder Rust mit UniFFI (Kern asynchron machen, dann auch die Bridge). Beide sind größer als diese App. Entscheidung liegt beim Inhaber.

## Entscheidung 3: Netz über `URLSession` hinter einer Schnittstelle

- `HTTPTransport` hat eine Methode. `URLSessionTransport` ist die echte Fassung, Tests und Demo-Modus nutzen einen Schein-Transport.
- Flüchtige Sitzung: keine Cookies, kein Cache. Systemvertrauen für Zertifikate, kein Pinning.
- Antworten sind begrenzt: 16 MB für Protokoll, 50 MB für Anhänge.

## Entscheidung 4: Anmeldung per OAuth Device Flow

- Wie Android und Desktop (RFC 8628, Discovery nach RFC 8414 oder OpenID Connect, Registrierung nach RFC 7591).
- Die App zeigt den Code und öffnet die Anmeldeseite im Browser des Systems. Das Passwort sieht die App nie.
- Kein Redirect zurück in die App, also kein eigenes URL-Schema, das eine fremde App abfangen könnte.
- Offen wie bei Android: Auth Code mit PKCE, falls ein Anbieter kein Device-Grant bietet. Auf iOS wäre `ASWebAuthenticationSession` der Weg.

## Entscheidung 5: Tokens im Schlüsselbund

- Ein Eintrag (`kSecClassGenericPassword`), Inhalt JSON: Mailserver, Anmeldeserver, Client-ID, Access-Token, Refresh-Token.
- `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`, `kSecAttrSynchronizable` aus. Folge: nicht in iCloud, nicht in einem Backup auf ein anderes Gerät.
- „Nach dem ersten Entsperren“ statt „nur entsperrt“: Die Hintergrundabfrage läuft auch bei gesperrtem Gerät. Preis: Ein Angreifer mit dem entsperrten oder seit dem Start einmal entsperrten Gerät und einem Weg am System vorbei käme an den Eintrag.
- Erneuern unter einer prozessweiten Sperre (`AsyncLock`), weil Oberfläche und Hintergrundabfrage je eine eigene Token-Quelle haben.
- Der Schlüsselbund überlebt das Löschen der App. Ein neu installiertes OpenMail fände die alte Anmeldung. Offen: beim ersten Start nach einer Neuinstallation löschen.

## Entscheidung 6: HTML-Ansicht als Vorgabe, gehärtet

Vorgabe des Inhabers vom 31.12.2026: HTML zuerst, Text über den Umschalter „Text-Ansicht“.

- `SafeHtmlView` ist ein `WKWebView` mit vier Sperren, jede für sich:
  1. JavaScript der Seite aus (`allowsContentJavaScript = false`).
  2. Inhaltsregel (`WKContentRuleList`): jeder Abruf wird geblockt, nur `data:` ist ausgenommen. Erst wenn die Regel sitzt, wird geladen. Lässt sie sich nicht einrichten, bleibt die Ansicht leer und sagt das.
  3. CSP im Dokument: `default-src 'none'`, nur Inline-Stile und `data:`-Bilder (`safeHtmlDocument`, gleicher Text wie Android).
  4. Keine Navigation: Jeder Link-Tipp wird abgebrochen und nur als Ziel an die Link-Karte gereicht.
- Dazu: flüchtiger Datenspeicher, keine Link-Vorschau, keine Datenerkennung (Telefonnummern, Adressen), keine neuen Fenster.
- Die Höhe folgt dem Inhalt über die Größe des Rollbereichs, ohne JavaScript.
- Verworfen: HTML selbst zeichnen wie die Desktop-App (`HtmlBlocks.kt`). Das wäre viel Code. Auf iOS gibt es die Web-Ansicht des Systems, und Apple pflegt sie.

Folgen:
- Bilder aus dem Netz erscheinen nie. Einen Schalter „Bilder laden“ gibt es nicht.
- Die Web-Ansicht läuft in einem eigenen Prozess von Apple. Lücken in WebKit schließt nur ein iOS-Update.

## Entscheidung 7: Neue Mails per Hintergrundabfrage, kein Push

- Gewählt: `BGAppRefreshTask` und eine lokale Meldung. Die Meldung nennt nur die Anzahl („Neue Nachricht“, „3 neue Nachrichten“).
- Verworfen für jetzt: Push über Apple (APNs).

Gründe:
- Push braucht einen Dienst, der beim Eintreffen einer Mail eine Nachricht an Apple schickt. Dazu gehören ein Schlüssel von Apple und ein Baustein am Server (zum Beispiel JMAP-Push nach RFC 8620 Abschnitt 7.2 mit einem Relais). Den gibt es nicht.
- Eine Dauerverbindung im Hintergrund erlaubt iOS nicht.

Folgen, ehrlich:
- iOS bestimmt, wann die App im Hintergrund läuft. Das hängt von der Nutzung, dem Akku und dem Netz ab. Es können Stunden vergehen. Wird die App im App-Umschalter weggewischt, weckt iOS sie nicht mehr.
- Ein Prüfintervall wie bei Android gibt es nicht. Die App bittet um „frühestens in 15 Minuten“.
- Wer Mails sofort sehen muss, braucht Push. Offene Frage für den Inhaber und den Server-Baustein.
- Die erste Prüfung je Konto merkt nur den Zustand und meldet keine alten Mails (`NewMailDetector`, wie Android).

## Entscheidung 8: Keine Update-Suche in der App

- iOS erlaubt einer App nicht, sich selbst zu ersetzen. Updates kommen über TestFlight oder den App Store, das System installiert sie.
- Die Einstellungen zeigen nur die Version und einen Hinweis. Der `UpdateChecker` des Kotlin-Kerns ist nicht übertragen.
- Weg und Auflagen: `verteilung.md`.

## Entscheidung 9: Demo-Modus mit Schein-Server

- Das Startargument `-demo` ersetzt Netz und Schlüsselbund durch `DemoServer` (im Arbeitsspeicher, Testdaten `example.test`). `-demoScreen <name>` öffnet direkt eine Ansicht.
- Zweck: Bildschirmfotos im CI ohne Netz und ohne Bedienung, und Tests des ganzen Wegs (anmelden, lesen, löschen, senden, sperren) gegen denselben Schein-Server.
- Der Schalter steht in `#if DEBUG`. Im Release-Build fehlt der Zweig. Der Schein-Server selbst ist im Paket `OpenMailDemo` und wird mitgelinkt, aber nie benutzt.
- Verworfen: XCUITest für die Bilder. Langsamer und im CI wackeliger. Preis: Es gibt keinen Test, der die Oberfläche wirklich bedient.
- Das Bilder-Skript prüft nach jedem Bild, ob die App noch läuft. Ein Absturz lässt den CI-Lauf scheitern und zeigt den Absturzbericht.
- `-demoScreen schluesselbund` prüft den echten Schlüsselbund mit einem eigenen Eintrag und erfundenen Werten. Dafür braucht der Simulator-Bau die Ad-hoc-Signatur.

## Entscheidung 10: Projektdatei aus XcodeGen

- `App/project.yml` beschreibt das Projekt. `xcodegen generate` erzeugt `OpenMail.xcodeproj`. Die Projektdatei und das `Info.plist` sind nicht eingecheckt.
- Grund: Eine `.xcodeproj` von Hand zu schreiben ist fehleranfällig, und hier gibt es kein Xcode. XcodeGen ist ein Werkzeug zum Bauen (MIT-Lizenz), keine Abhängigkeit der App.

## Entscheidung 11: Oberfläche

- Startansicht ist der Posteingang mit eigener oberer Leiste wie bei Android: Menü, Konto mit Auswahl, Glocke mit Plakette, Aktualisieren. Das seitliche Menü ist ein eigener Baustein.
- Lesen, Einstellungen und „Neue Nachrichten“ liegen in einem `NavigationStack`: Zurück-Knopf und Wischen vom Rand wie auf iOS üblich. Schreiben ist ein Blatt von unten.
- Wischen nach links löscht (mit „Rückgängig“), langes Drücken startet die Mehrfachauswahl, Ziehen nach unten aktualisiert.
- Farben: Material 3, Standard-Schema, hell und dunkel nach System (`Theme.swift`). Symbole kommen aus SF Symbols, nicht aus den Material-Symbolen.
- Die Kreisfarbe eines Absenders wird wie in Kotlin berechnet (`String.hashCode`), damit sie in allen Apps gleich ist.
