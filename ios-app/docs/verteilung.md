# Verteilung der iOS-App

Stand: 31.12.2026.

**Wichtig:** Alle Zahlen, Fristen und Regeln von Apple in diesem Dokument sind Stand meines Wissens. Ich konnte sie hier nicht nachprüfen. Vor dem Start bei Apple nachlesen (developer.apple.com, App Store Connect Hilfe).

## Kurzantwort

Ja, eine iOS-App lässt sich ohne öffentlichen Eintrag im App Store installieren. Aber nie ganz ohne Apple: Jede App muss von Apple signiert sein, und fast jeder Weg braucht das bezahlte Apple Developer Program. Eine Datei zum Herunterladen wie die Android-APK gibt es auf iOS nicht.

Empfehlung: **TestFlight**. Heute gibt es noch kein installierbares Paket. Der CI-Lauf baut nur für den Simulator.

## Die Wege

| Weg | Wer kann installieren | Auflagen | Für OpenMail |
|---|---|---|---|
| **TestFlight, interne Tester** | bis 100 Mitglieder des eigenen Teams in App Store Connect | Developer Program. Keine Prüfung durch Apple. Ein Build läuft nach 90 Tagen ab. | Gut für den Inhaber und eigene Geräte. |
| **TestFlight, externe Tester** | bis 10.000 Tester, per Einladung oder öffentlichem Link | Developer Program. Der erste Build jeder Version geht durch die Beta-Prüfung von Apple (meist ein bis zwei Tage). Ein Build läuft nach 90 Tagen ab, also regelmäßig neu hochladen. | Empfohlen für Kunden, solange es keinen App-Store-Eintrag gibt. |
| **Ad Hoc** | bis 100 Geräte je Gerätetyp und Jahr, jedes mit seiner Gerätekennung (UDID) im Profil eingetragen | Developer Program. Datei (`.ipa`) von Hand verteilen. Das Profil läuft nach einem Jahr ab. Geräte lassen sich nur einmal im Jahr aus der Liste nehmen. | Nur für eine Handvoll eigener Geräte. Mühsam. |
| **Xcode direkt auf das eigene Gerät** | wer einen Mac mit Xcode und das Gerät am Kabel hat | Mit kostenloser Apple-ID läuft die App 7 Tage, dann neu aufspielen. Höchstens wenige Geräte und Apps. Mit Developer Program ein Jahr. | Nur zum Entwickeln und für die ersten Prüfungen auf einem echten iPhone. |
| **App Store, nicht gelistet** | jeder mit dem Link, die App erscheint nicht in der Suche | Developer Program, volle App-Prüfung, Antrag bei Apple. | Möglich, sobald die App fertig ist. Keine 90-Tage-Frist. |
| **App Store, öffentlich** | alle | Developer Program, volle App-Prüfung. In der EU zusätzlich Händlerangaben (DSA). | Späteres Ziel. |
| **Apple Business Manager (eigene Apps)** | Geräte von Firmen, die die App zugewiesen bekommen | Developer Program, App-Prüfung, die Kundenfirma braucht ein Konto bei Apple Business Manager. | Denkbar für Firmenkunden. |
| **Enterprise-Programm (firmenintern)** | nur eigene Mitarbeiter | Eigenes Programm, an Bedingungen geknüpft (große Firma, nur intern). Verteilung an Kunden ist verboten. | Nicht passend. |
| **EU: alternative Marktplätze und Web-Verteilung** | Nutzer in der EU | Geht nur mit Developer Program und Zustimmung zu den EU-Sonderbedingungen. Die App wird trotzdem von Apple geprüft und beglaubigt (Notarisierung). Web-Verteilung verlangt nach meinem Stand unter anderem ein Konto in gutem Stand seit zwei Jahren und eine App mit über einer Million Erstinstallationen in der EU im Vorjahr. Eigene Gebührenregeln. | Hohe Auflagen. Für OpenMail heute nicht erreichbar. |

Was es nicht gibt:
- Installieren aus einer Datei von einer Webseite, ohne dass Apple beteiligt ist.
- Selbst-Update der App. Updates kommen über TestFlight oder den App Store. Das System installiert sie, auf Wunsch automatisch.

## Was der Inhaber tun muss

1. **Apple Developer Program** abschließen (rund 99 US-Dollar im Jahr). Als Firma: mit D-U-N-S-Nummer, dann steht der Firmenname als Anbieter da. Als Einzelperson: der eigene Name.
2. In App Store Connect eine **App anlegen**: Bundle-ID `de.openmail.ios` (vorher unter „Identifiers“ als App-ID eintragen), Name, Sprache Deutsch. Der Name „OpenMail“ kann vergeben sein, dann einen freien Namen wählen. Die Bundle-ID danach nie mehr ändern.
3. **Signieren.** Zwei Möglichkeiten:
   - Am Mac: Xcode mit dem Konto anmelden, „Automatically manage signing“. Archivieren, hochladen.
   - Im CI: einen **App-Store-Connect-API-Schlüssel** anlegen (Rolle „App Manager“). Damit kann `xcodebuild` Zertifikat und Profil selbst holen und der Upload läuft ohne Passwort.
4. Für TestFlight: Tester einladen. Für externe Tester einmal die Angaben zur Beta-Prüfung ausfüllen (Kontakt, Testzugang).
5. Fragen zu **Verschlüsselung und Export** beantworten. Die App nutzt nur HTTPS des Systems. Im `Info.plist` steht `ITSAppUsesNonExemptEncryption = false`. Ob das für die eigene Lage reicht, bei Apple nachlesen.
6. Für den App Store später: Datenschutzangaben, Datenschutzerklärung, in der EU die Händlerangaben. Siehe `../../apple-mail-bridge/docs/recherche/plattformen-verteilung.md`.

## Geheimnisse für GitHub Actions

Noch nicht angelegt. Der Upload-Schritt ist **nie gelaufen** und steht deshalb auch nicht im Ablauf. Geplant (Namen als Vorschlag):

| Geheimnis | Inhalt |
|---|---|
| `ASC_KEY_ID` | Kennung des API-Schlüssels |
| `ASC_ISSUER_ID` | Kennung des Ausstellers (Issuer) aus App Store Connect |
| `ASC_KEY_P8` | Inhalt der Schlüsseldatei `.p8` |
| `APPLE_TEAM_ID` | Team-Kennung des Kontos |

Geplante Schritte, ungeprüft:

```
xcodegen generate
xcodebuild -project OpenMail.xcodeproj -scheme OpenMail -configuration Release \
  -destination 'generic/platform=iOS' -archivePath build/OpenMail.xcarchive \
  -allowProvisioningUpdates -authenticationKeyPath key.p8 \
  -authenticationKeyID "$ASC_KEY_ID" -authenticationKeyIssuerID "$ASC_ISSUER_ID" \
  DEVELOPMENT_TEAM="$APPLE_TEAM_ID" archive
xcodebuild -exportArchive -archivePath build/OpenMail.xcarchive -exportOptionsPlist ExportOptions.plist \
  -exportPath build/export -allowProvisioningUpdates (gleiche Schlüssel-Angaben)
```

Mit `method = app-store-connect` und `destination = upload` in `ExportOptions.plist` lädt der zweite Befehl direkt hoch. Die Schlüsseldatei gehört nie ins Repo. Der Lauf darf nur von Hand oder bei einem Versions-Tag starten, nie bei jedem Push.

Dazu nötig: Bei jedem Upload muss `CURRENT_PROJECT_VERSION` steigen (`App/project.yml`).

## Was vor dem ersten TestFlight-Build fehlt

- Ein echtes iPhone: Anmeldung, Schlüsselbund, Hintergrundabfrage und Benachrichtigung sind dort ungeprüft (`sicherheit.md`).
- Anmeldung gegen den eigenen Stalwart-Server über HTTPS.
- Vorgaben für Serveradressen: Die Felder der Anmeldung sind im Bau leer. Kunden müssten die Adresse tippen. Offen, ob ein eigener Build je Kunde oder ein QR-Code gewünscht ist.
- Für die Beta-Prüfung braucht Apple einen Testzugang. Der Demo-Modus ist im Release-Build nicht enthalten. Offen: Testkonto auf einem Testserver.
