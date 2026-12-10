# Auto Launcher

[English](README.md) · [Polski](README.pl.md) · **Deutsch**

Ein schlanker, schneller Android-Launcher für Multimedia-Boxen im Auto (CarPlay / Android Auto → Android)
und Tablets im Auto — mit eingebauten **Home-Assistant**-Kacheln: Tor und Garage direkt vom
Autobildschirm öffnen, auch von unterwegs.

![Apps](docs/screenshots/de/01-apps.png)

> Unabhängiges Projekt, nicht verbunden mit Ottocast, Apple, Google oder Home Assistant.
> Produktnamen dienen nur der Beschreibung der Kompatibilität.

## Wo es läuft

- **Ottocast Play2Video Pro** (Android 12, Allwinner H618, Bildschirm 1920×720) — hier entstanden
  und täglich im Einsatz. Anleitung und Skript: [docs/ottocast.de.md](docs/ottocast.de.md).
- **Tablets und andere Geräte mit Android 10+** im Querformat — das Layout passt sich dem Bildschirm an
  (getestet im Tablet-Emulator mit 2560×1600). Auf hohen Bildschirmen werden Widgets in 2–3 Reihen angeordnet.

![Widgets auf dem Tablet](docs/screenshots/de/09-tablet-widgets.png)

## Funktionen

**Startbildschirm**
- große Uhr und Datum, Verknüpfungen (Play Store, WLAN, Bluetooth, Einstellungen)
- RAM, Speicher, CPU-Temperatur, Laufzeit, WLAN-Signalstärke
- App-Raster: Favoriten zuerst, Apps ausblenden, Reihenfolge per **Drag & Drop**
- Menü bei langem Drücken: Favorit, ausblenden, App-Info, deinstallieren
- **Ordner**: App lange drücken → *Zu Ordner hinzufügen*; der Ordner öffnet sich als kleines Fenster

| Apps bearbeiten | App-Menü |
|---|---|
| ![Bearbeiten](docs/screenshots/de/04-apps-edit.png) | ![Menü](docs/screenshots/de/07-menu.png) |

**Android-Widgets** — das Widget-Panel nimmt normale Widgets beliebiger Apps auf (Uhr, Wetter,
Musik, Home Assistant…), groß oder mittel und in eigener Reihenfolge. Auf Tablets und den meisten
Geräten funktionieren sie ganz normal.

**Home-Assistant-Kacheln (REST-API / Webhook)**
- Live-Status (alle 5 s): offen / geschlossen / in Bewegung, an / aus
- Tippen zum Umschalten; Tore und Schlösser erfordern **3 Sekunden Halten** (damit nichts versehentlich öffnet)
- zuerst das Heimnetz, sonst die externe Adresse (z. B. Nabu Casa) — funktioniert auch über den Handy-Hotspot
- große oder mittlere Kacheln (zwei übereinander), in einem Panel mit Android-Widgets
- alles auf dem Bildschirm einstellbar: Entitätenliste mit Suche, Name, Größe, Reihenfolge
- auch **Sensoren** (Temperatur, Feuchtigkeit, Tür/Fenster), **Kameras** (Standbild, Tippen für Vollbild),
  **Szenen und Skripte** (ein Tippen)

| Widgets | Widgets bearbeiten |
|---|---|
| ![Widgets](docs/screenshots/de/02-widgets.png) | ![Widgets bearbeiten](docs/screenshots/de/03-widgets-edit.png) |

**Letzte Apps** (Taste mit zwei Rechtecken) — zwischen zuletzt genutzten Apps wechseln und sie schließen
(✕ oder *Alle schließen*). Auf Ottocast tut die System-Taste „Letzte“ nichts, weil sie zum deaktivierten
Launcher3 gehört. Erfordert Zugriff auf Nutzungsdaten (Android-Einstellung oder
`adb shell appops set pl.kakaki.autolauncher GET_USAGE_STATS allow`).

**Fahrmodus** (Auto-Taste) — bis zu 4 große Tasten (HA-Kacheln oder Apps) über das ganze Panel.

**Auf dem Bildschirm** (Einstellungen: Stift → Zahnrad)
- **Tor bei Ankunft** — sobald sich das Gerät mit dem WLAN zu Hause verbindet, erscheint ein großes
  Banner *Tor öffnen?* (erst nach mindestens 3 Minuten außer Haus, WLAN-Aussetzer lösen es nicht aus). Nichts öffnet sich von selbst: die Taste muss 2 Sekunden gehalten werden.
- **Läuft gerade** — Titel, Cover und ⏮ ⏯ ⏭ jeder Musik-App, im linken Panel (verschwindet eine Minute nach der Pause).
- **Home-Assistant-Benachrichtigungen** — Nachrichten der HA-App als Banner
  (z. B. *Tor seit 10 Minuten offen*). Musik und Benachrichtigungen benötigen Benachrichtigungszugriff
  (Android-Einstellung; es wird nichts gesendet).
- **Wetter** unter dem Datum, aus einer Home-Assistant-Entität `weather.*`.
- **Nachtmodus** — nach Uhrzeit oder immer: Design OLED-Schwarz und gedimmter Bildschirm.
- **Sicherung** — Export / Import aller Einstellungen in eine Datei (oder per adb: `tools/backup.sh`).
- **Sprache an Home Assistant** (blaues Mikrofon) — Befehl sprechen oder eingeben (*Schalte das Licht in der Garage ein*);
  er geht an HA Assist, die Antwort erscheint als Banner und wird vorgelesen. Braucht Mikrofon und Spracherkennung.
- **Lautstärke und Helligkeit** — auf die Uhr oder die Statuskachel tippen.
- **Wettervorhersage** — auf die Wetterzeile tippen: nächste Stunden und Tage.
- **Musik** — Fortschrittsbalken; Karte gedrückt halten, um die Musikquelle zu wählen.
- **Bildschirmschoner** — nach N Minuten ohne Berührung: große Uhr, Wetter, aktueller Titel; nachts gedimmt.
- **Fahrmodus automatisch** — eine Minute nach Verlassen des WLANs zu Hause öffnet sich das Fahr-Panel, zu Hause die Apps.
- **Beim Start** — einmal nach dem Einschalten Musik fortsetzen und/oder eine App öffnen (z. B. ABRP).
- **Warnungen** — Banner bei CPU über 85 °C oder weniger als 300 MB freiem Speicher, mit Abkürzung zum Schließen von Apps.
- **Aktualisierungen** — prüft alle 12 Std. die GitHub-Releases (abschaltbar) und installiert eine neue Version in der App;
  Android fragt jedes Mal nach Bestätigung.
- **Profile** — z. B. *Standard* und *Reise*, jedes mit eigenen Apps, Kacheln, Design und Einstellungen; Wechsel in den Einstellungen oder durch Halten der Uhr.
- **Kalender** — der nächste Termin aus den Home-Assistant-Kalendern neben dem Wetter; Antippen zeigt die ganze Woche.
- **Hausstatus** — Türen, Fenster, Tor, Schlösser, Alarm oder Lichter wählen: 🏠 ✓, wenn alles zu und aus ist,
  und eine Warnung 1,5 Min. nach Verlassen des WLANs zu Hause, wenn noch etwas offen ist.
- **Nachtmodus nach Sonnenuntergang** — folgt `sun.sun` aus Home Assistant statt festen Uhrzeiten.
- **Datenverbrauch** — Megabytes, die diesen Monat unterwegs (Hotspot) verbraucht wurden, in der WLAN-Zeile; Statuskachel halten für Details.
- **Sicherung in Home Assistant** — Einstellungen werden automatisch in den HA-Benutzerdaten gespeichert (ohne HA-Adresse und Token)
  und nach einem Geräte-Reset mit einem Tippen wiederhergestellt.

**Sprachen** — Deutsch, Englisch, Polnisch (nach Systemsprache).

**Aussehen** — 8 Designs (Nacht, Graphit, Ozean, Sonnenuntergang, Wald, Violett, OLED-Schwarz, Hintergrundbild).

![Designs](docs/screenshots/de/06-themes.png)

## Installation

1. `AutoLauncher.apk` unter [Releases](../../releases) herunterladen oder selbst bauen (siehe unten).
2. Installieren: `adb install AutoLauncher.apk` (oder die Datei auf dem Gerät öffnen und Installation aus dieser Quelle erlauben).
3. **Home** drücken und **Auto Launcher** als Startbildschirm wählen
   (oder Einstellungen → Apps → Standard-Apps → Startbildschirm).

Auf Boxen, die ihren eigenen Launcher erzwingen (z. B. Ottocast), siehe [docs/ottocast.de.md](docs/ottocast.de.md).

## Home Assistant

Im Widget-Panel: **Stift → blaues Haus-Symbol**. Einzugeben:

- Heimadresse (z. B. `http://192.168.1.10:8123`) und optional eine externe (z. B. Nabu Casa),
- ein **langlebiges Zugangstoken** (HA → Profil → Sicherheit → Langlebige Zugangstoken),
- optional Webhooks — ein Ausweichweg ohne Token.

Lange Adressen muss man nicht am Autobildschirm tippen — man kann sie per adb vom Computer senden:

```bash
cp tools/ha.env.example ha.env   # Werte ausfüllen
tools/ha-config.sh ha.env
```

Sichern und Wiederherstellen aller Einstellungen (die Datei enthält das HA-Token — privat halten):

```bash
tools/backup.sh export mein-launcher.json
tools/backup.sh import mein-launcher.json
```

Benachrichtigungszugriff (Musikleiste, HA-Benachrichtigungen) in den Android-Einstellungen oder per adb:

```bash
adb shell cmd notification allow_listener pl.kakaki.autolauncher/.NotifService
```

Kacheln lassen sich genauso senden (`HA_TILES`, `HA_MEDIUM` — siehe `tools/ha.env.example`).
Die Daten bleiben nur auf dem Gerät (im Code gibt es keine Adressen oder Schlüssel). Der
Konfigurationsempfänger nimmt Daten nur über adb an — andere Apps können die HA-Adresse nicht ändern.

> **Warum eigene Kacheln, wenn der Launcher Widgets kann?** Auf einem Tablet fügt man einfach das
> offizielle Widget der Home-Assistant-App hinzu. Auf Ottocast (und anderen Allwinner-Boxen) stellt der
> Hintergrundmanager AWBMS (`blockBroadcast: true`) Apps außerhalb der Whitelist des Herstellers keine
> Broadcasts zu — deren Widgets bleiben leer, aktualisieren sich nicht und reagieren nicht auf Tippen;
> die Liste lässt sich nur mit Root ändern. Deshalb hat der Launcher eingebaute Kacheln, die direkt mit
> HA sprechen: per REST-API mit Token (Live-Status) oder ohne Token per Webhook.

## Bauen

Ohne Gradle — es genügen das Android SDK (build-tools 36, Plattform 37) und ein JDK (z. B. aus Android Studio):

```bash
./build.sh                  # → build/AutoLauncher.apk
adb install -r build/AutoLauncher.apk
```

Beim ersten Build entsteht ein Test-Signaturschlüssel `keys/launcher.jks` (nicht in git).

Demo-Modus für Screenshots (Beispielkacheln, ohne HA-Verbindung):

```bash
adb shell am start -n pl.kakaki.autolauncher/.MainActivity --ez demo true
```

Mit `--ez arrive true` oder `--ez notify true` erscheint das Ankunfts- bzw. Benachrichtigungsbanner.

## Sicherheit im Auto

Während der Fahrt keine Videos ansehen und den Bildschirm nicht bedienen — das ist gefährlich und in
vielen Ländern verboten. Videos nur im Stand oder für Mitfahrer.

## Lizenz

[MIT](LICENSE)
