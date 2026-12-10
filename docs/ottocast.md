# Auto Launcher na Ottocast Play2Video Pro

Instrukcja dla boksa **Ottocast Play2Video Pro** (Android 12, Allwinner H618, 2 GB RAM,
ekran 1920×720). Wszystko robi się przez adb z komputera — bez roota, bez flashowania.
Każdy krok da się cofnąć.

> Na własną odpowiedzialność: zmiany w oprogramowaniu mogą wpłynąć na gwarancję.
> Nie odinstalowuj aplikacji producenta odpowiedzialnych za CarPlay / Android Auto
> (`com.ap.play`, `com.android.auto`, `com.liaoyuan.mylink`).

## 1. Połączenie adb

Boks ma adb przez Wi-Fi na porcie **65535**, domyślnie włączone i **bez autoryzacji**
(trzymaj go w zaufanej sieci). Komputer i boks muszą być w tej samej sieci.

```bash
adb connect 192.168.1.50:65535      # IP boksa: Ustawienia → Wi-Fi albo router
adb devices
```

Podgląd i sterowanie ekranem z komputera: [scrcpy](https://github.com/Genymobile/scrcpy)
(`scrcpy -s 192.168.1.50:65535`).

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

- **Kabel USB = CarPlay.** W aucie boks udaje iPhone'a, więc adb po USB nie działa
  (przełącza się w menu inżynierskim: Ustawienia → Informacje → 5× wersja systemu).
  Wygodniej zostać przy adb przez Wi-Fi.
- **Widżety aplikacji Home Assistant nie działają** — menedżer tła Allwinnera (AWBMS)
  blokuje im broadcasty, a zmiana białej listy wymaga roota. Stąd własne kafelki HA w launcherze.
- **Gdy coś pójdzie nie tak** i boks nie ma ekranu głównego: `tools/ottocast.sh <IP> undo`
  albo ręcznie `adb shell pm enable com.android.launcher3`.
