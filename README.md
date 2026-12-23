<p align="center"><img src="docs/banner.png" alt="TV Sound" width="480"></p>

# TV Sound

**TV Sound** ist ein quelloffener YouTube-Music-Client für **Amazon Fire TV** und **Android TV**,
komplett mit der Fernbedienung (D-Pad) bedienbar. Die TV-Oberfläche ist von
[SmartTube](https://github.com/yuliskov/SmartTube) inspiriert, die Daten- und Stream-Schicht basiert auf
[InnerTubeX](https://github.com/MetrolistGroup/innertubex).

> Früher „Music TV“. Repository, Paketname (`dev.musictv`) und APK-Name (`music-tv.apk`) bleiben gleich, damit Updates weiter funktionieren.

> **Installation auf dem Fire TV:** In der App **Downloader** einfach den Code **`3132481`** eingeben.
> (Kurzlink: [aftv.news/3132481](https://aftv.news/3132481) – zeigt immer auf die neueste Version.)

TV Sound ist **keine** gepatchte YouTube-Music-App, sondern ein eigener Client. Es wird keine App von Google
verändert oder weiterverteilt.

## Funktionen

- Startseite, Suche, Alben, Künstler und Playlists von YouTube Music
- Anmeldung mit dem eigenen Google-Konto: Bibliothek, Playlists, Likes
- Hintergrundwiedergabe mit Warteschlange und Autoplay (Radio)
- Wahl der Audioqualität (sparsam für den Fire TV Stick)
- Optimiert für Fire TV Stick (wenig RAM, 32-Bit-ARM, Android 7+)
- Eingebauter Updater: prüft einmal am Tag auf neue Versionen und installiert sie direkt am TV

## Installation auf dem Fire TV Stick

> Voraussetzung: Das GitHub-Repository `jimmyjules/music-tv` muss **öffentlich** sein, sonst kann der
> Fire TV die APK nicht herunterladen (und der In-App-Updater findet keine Updates).

1. **Entwickleroptionen freischalten**
   Einstellungen → **Mein Fire TV** → **Info** → den **Gerätenamen** (z. B. „Fire TV Stick 4K“)
   **7-mal** hintereinander anklicken, bis „Du bist jetzt Entwickler“ erscheint.
   Danach gibt es unter *Mein Fire TV* den Punkt **Entwickleroptionen**.
2. **Downloader installieren**
   Im Amazon Appstore nach **„Downloader“** (von AFTVnews, orangefarbenes Symbol) suchen und installieren.
3. **Downloader das Installieren erlauben**
   Einstellungen → Mein Fire TV → **Entwickleroptionen** → **Unbekannte Apps installieren** →
   **Downloader** auf **EIN** stellen.
   (Bei älteren Fire-OS-Versionen heißt der Punkt „Apps unbekannter Herkunft“ und gilt für alle Apps.)
4. **APK herunterladen**
   Downloader öffnen und ins URL-Feld den Code eingeben:

   ```
   3132481
   ```

   Alternativ die volle Adresse `https://github.com/jimmyjules/music-tv/releases/latest/download/music-tv.apk`
   (oder den Kurzlink `aftv.news/3132481`). Code und Adresse zeigen immer auf die neueste Version.
5. **Installieren**
   Nach dem Download auf **Installieren** klicken, danach **Öffnen**. Die APK im Downloader kann
   anschließend gelöscht werden.
6. **Updates**
   TV Sound prüft beim Start (höchstens einmal pro Tag) auf eine neue Version und fragt
   „Update verfügbar: x.y.z – Installieren / Später“. Manuell geht es unter *Einstellungen → App-Updates*.
   Beim ersten Update fragt Android nach der Erlaubnis, Apps zu installieren: unter
   Einstellungen → Mein Fire TV → Entwickleroptionen → Unbekannte Apps installieren → **TV Sound** einschalten.

Auf anderen Android-TV-Geräten funktioniert es genauso; die Einstellung „Unbekannte Apps installieren“
liegt dort meist unter *Einstellungen → Apps → Sicherheit & Einschränkungen*.

## Anmeldung

Für Bibliothek, Playlists und Likes kann man sich mit dem Google-Konto anmelden:

- **Mit Handy oder PC (empfohlen):** Die App zeigt eine Adresse im Heimnetz und einen QR-Code. Diese Seite
  auf dem Handy/PC (im selben WLAN) öffnen und der Anleitung folgen – so muss man nichts mit der
  Fernbedienung tippen.
- **Direkt am TV:** Anmeldung im Browser-Fenster der App mit der Fernbedienung.

Die Anmeldedaten bleiben nur auf dem Gerät gespeichert. Abmelden geht jederzeit unter *Konto*.

## Release erstellen

Releases werden automatisch von GitHub Actions gebaut, signiert und veröffentlicht. Standardweg: Versionsnummer in der Datei `VERSION` erhöhen und auf den Branch `release` pushen – der Workflow legt Tag und Release selbst an (existiert die Version schon, passiert nichts):

```bash
echo 0.2.0 > VERSION
git commit -am "Release 0.2.0"
git push origin HEAD:main HEAD:release
```

Alternativ: `git tag v0.2.0 && git push --tags` oder *Actions → Release → Run workflow* mit einer Versionsnummer.

Der Workflow (`.github/workflows/release.yml`):

- nimmt den Tag ohne „v“ als `versionName` (`v1.2.3` → `1.2.3`),
- berechnet `versionCode = MAJOR*10000 + MINOR*100 + PATCH` (`1.2.3` → `10203`; MINOR und PATCH müssen < 100 sein),
- baut eine signierte Release-APK und lädt sie als `music-tv.apk` **und** `music-tv-<version>.apk` (plus
  `SHA256SUMS.txt`) in ein GitHub-Release mit automatisch erzeugten Release-Notes hoch.

Tags mit Zusatz wie `v1.0.0-beta1` werden als *Pre-Release* veröffentlicht und **nicht** als „latest“
markiert – der Downloader-Link und der In-App-Updater bleiben dann auf der letzten stabilen Version.

### Benötigte Secrets

Unter *Settings → Secrets and variables → Actions → New repository secret* anlegen:

| Secret | Inhalt |
| --- | --- |
| `SIGNING_KEYSTORE_BASE64` | Keystore-Datei als Base64 |
| `SIGNING_STORE_PASSWORD` | Passwort des Keystores |
| `SIGNING_KEY_ALIAS` | Alias des Schlüssels (z. B. `musictv`) |
| `SIGNING_KEY_PASSWORD` | Passwort des Schlüssels |

Fehlt eines davon, bricht der Release-Workflow ab. Das ist Absicht: **Alle Releases müssen mit demselben
Schlüssel signiert sein**, sonst lehnt der Fire TV das Update ab („App nicht installiert“) und man müsste
die App deinstallieren (Anmeldung und Einstellungen gehen dabei verloren).

### Keystore erstellen (einmalig)

```bash
keytool -genkeypair -v -keystore release.jks -keyalg RSA -keysize 4096 -validity 36500 -alias musictv
base64 -w0 release.jks   # Ausgabe als SIGNING_KEYSTORE_BASE64 eintragen
```

(macOS: `base64 -i release.jks`.) Die Datei `release.jks` und die Passwörter **sicher aufbewahren** und
**niemals committen** (`*.jks` steht in `.gitignore`). Geht der Schlüssel verloren, können bestehende
Installationen nicht mehr aktualisiert werden.


### Signaturschlüssel (Bitwarden)

Der Signaturschlüssel liegt im **Bitwarden Secrets Manager** (Projekt „Defaultt“, Secrets `MUSICTV_SIGNING_*`). Der Release-Workflow holt ihn dort mit `bitwarden/sm-action` ab. In GitHub ist dafür nur **ein** Repository-Secret nötig: `BWS_ACCESS_TOKEN` (Access Token eines Machine Accounts mit Lesezugriff auf das Projekt) unter *Settings → Secrets and variables → Actions*. Alternativ funktionieren weiterhin die vier Secrets `SIGNING_KEYSTORE_BASE64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`.

## Lokal bauen

Voraussetzungen: JDK 21, Android SDK mit `platforms;android-37.2` und `build-tools;37.0.0`.

```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk (Paket dev.musictv.debug)
./gradlew testDebugUnitTest
./gradlew assembleRelease        # ohne Signing-Variablen mit dem Debug-Schlüssel signiert
```

Signiert lokal bauen: die Umgebungsvariablen `SIGNING_KEYSTORE_PATH`, `SIGNING_STORE_PASSWORD`,
`SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD` (und optional `APP_VERSION_NAME`, `APP_VERSION_CODE`) setzen.

Per ADB auf den Fire TV (Entwickleroptionen → ADB-Debugging an):

```bash
adb connect <IP-des-Fire-TV>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Jeder Push auf `main` und jeder Pull Request wird von `.github/workflows/build.yml` gebaut und getestet;
die APK liegt dann als Artefakt am Workflow-Lauf.

## Hinweis / Disclaimer

TV Sound ist ein inoffizielles Projekt und steht in **keiner Verbindung zu Google, YouTube oder
YouTube Music**. Es nutzt inoffizielle, nicht dokumentierte Schnittstellen, die sich jederzeit ändern
können. Nur für den privaten Gebrauch. „YouTube“ und „YouTube Music“ sind Marken von Google LLC.

## Lizenz und Credits

TV Sound steht unter der **GNU General Public License v3.0** – siehe [LICENSE](LICENSE).

- [InnerTubeX](https://github.com/MetrolistGroup/innertubex) (GPL-3.0) – YouTube-Music-API und Stream-Auflösung
- [Metrolist](https://github.com/mostafaalagamy/Metrolist) (GPL-3.0) – Referenz für Login, Wiedergabe und Bibliothek
- [SmartTube](https://github.com/yuliskov/SmartTube) (MIT) – Vorbild für die TV-Bedienung und den Updater

---

## English

**TV Sound** is an open-source (GPL-3.0) YouTube Music client for Amazon Fire TV and Android TV, built for
the D-pad remote. UX inspired by SmartTube, data layer built on InnerTubeX. It is not a modified Google app.

- **Install on Fire TV:** enable developer options (Settings → My Fire TV → About → click the device name 7×),
  install *Downloader* (AFTVnews) from the Amazon Appstore, allow it under Developer options → Install
  unknown apps, then enter the Downloader code **3132481** (= aftv.news/3132481 →
  `https://github.com/jimmyjules/music-tv/releases/latest/download/music-tv.apk`).
  Later updates are offered by the built-in updater.
- **Release:** bump `VERSION` and push to the `release` branch (or push a tag `v0.1.0`). Needs the secrets `SIGNING_KEYSTORE_BASE64`,
  `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`; versionCode =
  MAJOR*10000 + MINOR*100 + PATCH.
- **Build:** JDK 21 + Android SDK (platform 37.2, build-tools 37.0.0), `./gradlew assembleDebug`.

Not affiliated with Google or YouTube. Uses unofficial APIs. For personal use only.


## Logo

Das Logo (Fernseher mit Equalizer-Balken, `docs/logo.svg`) ist eigens für dieses Projekt gestaltet, enthält keine Marken oder Logos Dritter und steht wie der Code unter der GPL-3.0.
