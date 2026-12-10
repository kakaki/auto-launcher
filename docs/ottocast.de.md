# Auto Launcher auf Ottocast Play2Video Pro

[English](ottocast.md) · [Polski](ottocast.pl.md) · **Deutsch**

Anleitung für die Box **Ottocast Play2Video Pro** (Android 12, Allwinner H618, 2 GB RAM,
Bildschirm 1920×720). Alles geschieht per adb vom Computer — ohne Root, ohne Flashen.
Jeder Schritt lässt sich rückgängig machen.

> Auf eigene Verantwortung: Softwareänderungen können die Garantie beeinflussen.
> Deinstalliere keine Hersteller-Apps, die für CarPlay / Android Auto zuständig sind
> (`com.ap.play`, `com.android.auto`, `com.liaoyuan.mylink`).

## 1. adb-Verbindung

Die Box hat zwei adb-Modi. Einer genügt; am bequemsten ist WLAN.

### A. Über WLAN (empfohlen)

1. Auf dem Autobildschirm die Box mit dem WLAN verbinden (Einstellungen → WLAN) — dasselbe Netz wie der Computer
   (zu Hause oder Handy-Hotspot).
2. IP der Box ablesen (Einstellungen → WLAN → Netzname oder Client-Liste im Router).
3. Verbinden — der Port ist immer **65535**:

```bash
adb connect 192.168.1.50:65535
adb devices                          # sollte zeigen: 192.168.1.50:65535  device
```

adb über das Netz funktioniert **ohne Autorisierung** (kein Fenster „USB-Debugging zulassen?“),
daher die Box nur in vertrauenswürdigen Netzen betreiben.

### B. Über USB-Kabel (wenn WLAN nicht in Frage kommt)

Der USB-Port der Box gibt sich normalerweise für CarPlay als iPhone aus, daher erkennt der Computer sie nicht als adb-Gerät.
Umgeschaltet wird das im versteckten Herstellermenü:

1. Einstellungen → Über → **5×** auf die Systemversion tippen → *Engineering Mode*.
2. *Factory production setup* → Code **126** → *Back Entry* → **ADB USB Switch**.
3. Box per Kabel mit dem Computer verbinden:

```bash
adb devices                          # Gerät „Play2VideoPro-…“
```

Denselben Schalter setzt auch ein Befehl (praktisch, um zu WLAN zurückzukehren, wenn adb schon läuft):

```bash
adb shell setprop persist.ly.adb.config usb    # adb per Kabel
adb shell setprop persist.ly.adb.config wifi   # adb über Netz, USB wieder für CarPlay (Standard)
```

> **Wichtig:** Im USB-adb-Modus **funktioniert CarPlay / Android Auto im Auto nicht**. Nach der
> Einrichtung zurück auf `wifi` stellen (Menü oder Befehl oben) und die Box neu starten, bevor sie ans Auto kommt.

### Bildschirm am Computer

[scrcpy](https://github.com/Genymobile/scrcpy) zeigt und steuert den Bildschirm der Box vom Computer aus
(Strg/Cmd+C / V funktioniert zwischen Computer und Box — praktisch zum Einfügen von Adressen und Tokens):

```bash
scrcpy -s 192.168.1.50:65535 --no-audio
```

## 2. Skript

```bash
./build.sh                                   # oder APK aus Releases nach build/ laden
tools/ottocast.sh 192.168.1.50 status        # was eingestellt ist
tools/ottocast.sh 192.168.1.50 install       # erlaubt APK-Installation und installiert den Launcher
tools/ottocast.sh 192.168.1.50 home          # Auto Launcher als Startbildschirm
tools/ottocast.sh 192.168.1.50 timezone Europe/Berlin
tools/ottocast.sh 192.168.1.50 faster        # Animationen 0,5× (optional)
tools/ottocast.sh 192.168.1.50 debloat       # deaktiviert unnötige Apps (optional)
tools/ottocast.sh 192.168.1.50 ha ha.env     # Home-Assistant-Einstellungen (optional)
```

Die Meldungen des Skripts folgen der Systemsprache (Englisch, Polnisch, Deutsch); erzwingen mit `AL_LANG=de`.

Alles rückgängig machen (der Hersteller-Launcher wird wieder Startbildschirm):

```bash
tools/ottocast.sh 192.168.1.50 undo
```

## 3. Was jeder Schritt macht (manuelle Befehle)

| Schritt | Befehl | Rückgängig |
|---|---|---|
| APK-Installation erlauben (von der Firmware standardmäßig blockiert) | `adb shell setprop persist.ly.app.install true` | `adb shell setprop persist.ly.app.install false` |
| Launcher installieren | `adb install -r AutoLauncher.apk` | `adb uninstall pl.kakaki.autolauncher` |
| Startbildschirm | `adb shell cmd role add-role-holder android.app.role.HOME pl.kakaki.autolauncher 0` | `adb shell cmd role add-role-holder android.app.role.HOME com.android.launcher3 0` |
| Hersteller-Launcher deaktivieren (die Firmware startet ihn beim Booten und bei Home erzwungen) | `adb shell pm disable-user --user 0 com.android.launcher3` | `adb shell pm enable com.android.launcher3` |
| Zeitzone (ab Werk oft Africa/Blantyre → Uhr geht eine Stunde falsch) | `adb shell setprop persist.sys.timezone Europe/Berlin` | derselbe Befehl mit dem vorherigen Wert |
| Schnellere Animationen | `adb shell settings put global window_animation_scale 0.5` (auch `transition_animation_scale`, `animator_duration_scale`) | Wert `1.0` |
| Unnötige Apps deaktivieren | `adb shell pm disable-user --user 0 <paket>` | `adb shell pm enable <paket>` |

Von `debloat` deaktivierte Pakete: `com.cartizan.appstore` (Hersteller-App-Store),
`com.android.bips`, `com.android.printservice.recommendation` (Drucken),
`com.nst.iptvsmarterstvbox` (vorinstallierter IPTV-Player).

## 4. Gut zu wissen

- **USB-Kabel = CarPlay.** Nach der Einrichtung adb wieder auf WLAN stellen (`persist.ly.adb.config wifi`),
  sonst verbindet sich die Box nicht mit dem Auto.
- **Widgets der Home-Assistant-App funktionieren nicht** — der Allwinner-Hintergrundmanager (AWBMS)
  blockiert ihre Broadcasts, und die Whitelist lässt sich nur mit Root ändern. Daher die eigenen HA-Kacheln im Launcher.
- **Tor bei Ankunft** braucht den WLAN-Namen, den Android nur mit Standortberechtigung liefert
  (`tools/ottocast.sh … install` erteilt sie).
- **Musikleiste und HA-Benachrichtigungen** benötigen Benachrichtigungszugriff:
  `adb shell cmd notification allow_listener pl.kakaki.autolauncher/.NotifService`
  (rückgängig: `disallow_listener`).
- **Die System-Taste „Letzte“ tut nichts** (sie gehört zum deaktivierten Launcher3) — die Taste für letzte
  Apps im Launcher verwenden; sie braucht `adb shell appops set pl.kakaki.autolauncher GET_USAGE_STATS allow`.
- **Vor einem Zurücksetzen oder bei einer neuen Box** Einstellungen sichern: `tools/backup.sh export` (danach `import`).
- **Wenn etwas schiefgeht** und die Box keinen Startbildschirm hat: `tools/ottocast.sh <IP> undo`
  oder manuell `adb shell pm enable com.android.launcher3`.
