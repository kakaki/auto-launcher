# Auto Launcher na Ottocast Play2Video Pro

[English](ottocast.md) · **Polski** · [Deutsch](ottocast.de.md)

Instrukcja dla boksa **Ottocast Play2Video Pro** (Android 12, Allwinner H618, 2 GB RAM,
ekran 1920×720). Wszystko robi się przez adb z komputera — bez roota, bez flashowania.
Każdy krok da się cofnąć.

> Na własną odpowiedzialność: zmiany w oprogramowaniu mogą wpłynąć na gwarancję.
> Nie odinstalowuj aplikacji producenta odpowiedzialnych za CarPlay / Android Auto
> (`com.ap.play`, `com.android.auto`, `com.liaoyuan.mylink`).

## 1. Połączenie adb

Boks ma dwa tryby adb. Wystarczy jeden; najwygodniejszy jest Wi-Fi.

### A. Przez Wi-Fi (zalecane)

1. Na ekranie auta połącz boks z Wi-Fi (Ustawienia → Wi-Fi) — tą samą siecią co komputer
   (w domu albo hotspot z telefonu).
2. Odczytaj IP boksa (Ustawienia → Wi-Fi → nazwa sieci albo lista klientów w routerze).
3. Połącz się — port to zawsze **65535**:

```bash
adb connect 192.168.1.50:65535
adb devices                          # powinno pokazać: 192.168.1.50:65535  device
```

adb przez sieć działa **bez autoryzacji** (nie ma okienka „Zezwolić na debugowanie?”),
więc trzymaj boks tylko w zaufanych sieciach.

### B. Przez kabel USB (gdy Wi-Fi nie wchodzi w grę)

Port USB boksa normalnie udaje iPhone'a dla CarPlay, więc komputer go nie widzi jako urządzenia adb.
Przełącza się to w ukrytym menu producenta:

1. Ustawienia → Informacje → **5×** stuknij w wersję systemu → *Engineering Mode*.
2. *Factory production setup* → kod **126** → *Back Entry* → **ADB USB Switch**.
3. Podłącz boks kablem do komputera:

```bash
adb devices                          # urządzenie „Play2VideoPro-…”
```

Ten sam przełącznik ustawia też komenda (przydatna, żeby wrócić do Wi-Fi, gdy już masz adb):

```bash
adb shell setprop persist.ly.adb.config usb    # adb po kablu
adb shell setprop persist.ly.adb.config wifi   # adb przez sieć, USB znów dla CarPlay (domyślnie)
```

> **Ważne:** w trybie adb po USB **CarPlay / Android Auto w aucie nie działa**. Po skończonej
> konfiguracji wróć do `wifi` (menu albo komenda wyżej) i zrestartuj boks, zanim podłączysz go do auta.

### Podgląd ekranu na komputerze

[scrcpy](https://github.com/Genymobile/scrcpy) pokazuje i steruje ekranem boksa z komputera
(Cmd+C / Cmd+V działa między komputerem a boksem — przydatne do wklejania adresów i tokenów):

```bash
scrcpy -s 192.168.1.50:65535 --no-audio
```

## 2. Skrypt

```bash
./build.sh                                   # albo pobierz APK z Releases do build/
tools/ottocast.sh 192.168.1.50 status        # co jest ustawione
tools/ottocast.sh 192.168.1.50 install       # zezwala na instalację APK i instaluje launcher
tools/ottocast.sh 192.168.1.50 home          # Auto Launcher jako ekran główny
tools/ottocast.sh 192.168.1.50 timezone Europe/Warsaw
tools/ottocast.sh 192.168.1.50 faster        # animacje 0.5× (opcjonalnie)
tools/ottocast.sh 192.168.1.50 debloat       # wyłącza zbędne aplikacje (opcjonalnie)
tools/ottocast.sh 192.168.1.50 ha ha.env     # ustawienia Home Assistant (opcjonalnie)
```

Komunikaty skryptu są w języku systemu (angielski, polski, niemiecki); wymuszenie: `AL_LANG=pl`.

Cofnięcie wszystkiego (launcher producenta wraca jako ekran główny):

```bash
tools/ottocast.sh 192.168.1.50 undo
```

## 3. Co robi każdy krok (ręczne komendy)

| Krok | Komenda | Cofnięcie |
|---|---|---|
| Zezwolenie na instalację APK (firmware domyślnie blokuje) | `adb shell setprop persist.ly.app.install true` | `adb shell setprop persist.ly.app.install false` |
| Instalacja launchera | `adb install -r AutoLauncher.apk` | `adb uninstall pl.kakaki.autolauncher` |
| Ekran główny | `adb shell cmd role add-role-holder android.app.role.HOME pl.kakaki.autolauncher 0` | `adb shell cmd role add-role-holder android.app.role.HOME com.android.launcher3 0` |
| Wyłączenie launchera producenta (firmware uruchamia go na siłę przy starcie i na Home) | `adb shell pm disable-user --user 0 com.android.launcher3` | `adb shell pm enable com.android.launcher3` |
| Strefa czasowa (fabrycznie bywa Africa/Blantyre → zegar o godzinę obok) | `adb shell setprop persist.sys.timezone Europe/Warsaw` | ta sama komenda z poprzednią wartością |
| Szybsze animacje | `adb shell settings put global window_animation_scale 0.5` (też `transition_animation_scale`, `animator_duration_scale`) | wartość `1.0` |
| Wyłączenie zbędnych aplikacji | `adb shell pm disable-user --user 0 <pakiet>` | `adb shell pm enable <pakiet>` |

Pakiety wyłączane przez `debloat`: `com.cartizan.appstore` (sklep producenta),
`com.android.bips`, `com.android.printservice.recommendation` (drukowanie),
`com.nst.iptvsmarterstvbox` (preinstalowany odtwarzacz IPTV).

## 4. Dobrze wiedzieć

- **Kabel USB = CarPlay.** Po konfiguracji ustaw adb z powrotem na Wi-Fi (`persist.ly.adb.config wifi`),
  inaczej boks nie połączy się z autem.
- **Widżety aplikacji Home Assistant nie działają** — menedżer tła Allwinnera (AWBMS)
  blokuje im broadcasty, a zmiana białej listy wymaga roota. Stąd własne kafelki HA w launcherze.
- **Brama przy powrocie** potrzebuje nazwy sieci Wi-Fi, a Android podaje ją tylko z uprawnieniem
  do lokalizacji (`tools/ottocast.sh … install` je nadaje).
- **Pasek muzyki i powiadomienia z HA** wymagają dostępu do powiadomień:
  `adb shell cmd notification allow_listener pl.kakaki.autolauncher/.NotifService`
  (cofnięcie: `disallow_listener`).
- **Systemowy przycisk „ostatnie” nic nie robi** (należy do wyłączonego Launcher3) — użyj przycisku
  ostatnich aplikacji w launcherze; wymaga `adb shell appops set pl.kakaki.autolauncher GET_USAGE_STATS allow`.
- **Przed resetem lub przy nowym boksie** zapisz ustawienia: `tools/backup.sh export` (potem `import`).
- **Gdy coś pójdzie nie tak** i boks nie ma ekranu głównego: `tools/ottocast.sh <IP> undo`
  albo ręcznie `adb shell pm enable com.android.launcher3`.
