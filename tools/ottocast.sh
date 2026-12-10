#!/bin/zsh
# Konfiguracja boksa Ottocast Play2Video Pro (Android 12, Allwinner H618) pod Auto Launcher — przez adb.
# Każdy krok da się cofnąć (patrz „undo”). Skrypt niczego nie flashuje i nie usuwa plików systemu.
#
#   tools/ottocast.sh <IP> status          # co jest teraz ustawione
#   tools/ottocast.sh <IP> install         # zezwól na instalację APK i zainstaluj build/AutoLauncher.apk
#   tools/ottocast.sh <IP> home            # Auto Launcher jako ekran główny (wyłącza launcher producenta)
#   tools/ottocast.sh <IP> timezone Europe/Warsaw
#   tools/ottocast.sh <IP> faster          # animacje 0.5×
#   tools/ottocast.sh <IP> debloat         # wyłącza kilka zbędnych aplikacji (lista niżej)
#   tools/ottocast.sh <IP> ha ha.env       # ustawienia Home Assistant (patrz tools/ha-config.sh)
#   tools/ottocast.sh <IP> undo            # przywraca launcher producenta i wyłączone aplikacje
#
# adb przez Wi-Fi działa na boksie zawsze na porcie 65535 (bez autoryzacji — dlatego trzymaj boks
# w zaufanej sieci). IP boksa: Ustawienia → Wi-Fi albo lista klientów w routerze.
set -euo pipefail

ip=${1:?podaj IP boksa}; cmd=${2:-status}; shift 2 2>/dev/null || true
adb=${ADB:-adb}
dev="$ip"; [[ $dev == *:* ]] || dev="$ip:65535"
here=${0:A:h}
PKG=pl.kakaki.autolauncher
STOCK=com.android.launcher3
# zbędne na boksie: sklep producenta, usługi drukowania, preinstalowany odtwarzacz IPTV
BLOAT=(com.cartizan.appstore com.android.bips com.android.printservice.recommendation com.nst.iptvsmarterstvbox)

a() { "$adb" -s "$dev" "$@"; }
sh() { a shell "$@"; }
ask() { read -q "?$1 [t/N] " && echo || { echo; echo "pominięto"; return 1; }; }

"$adb" connect "$dev" >/dev/null
a get-state >/dev/null || { echo "brak połączenia z $dev" >&2; exit 1; }

case $cmd in
  status)
    echo "model:        $(sh getprop ro.product.model)  Android $(sh getprop ro.build.version.release)"
    echo "instalacja:   persist.ly.app.install=$(sh getprop persist.ly.app.install)"
    echo "strefa czasu: $(sh getprop persist.sys.timezone)"
    echo "launcher:     $(sh pm list packages $PKG | head -1 | sed 's/package://')"
    echo "ekran główny: $(sh cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1)"
    echo "wyłączone:    $(sh pm list packages -d | sed 's/package://' | tr '\n' ' ')"
    ;;
  install)
    apk=${1:-$here/../build/AutoLauncher.apk}
    [[ -f $apk ]] || { echo "brak $apk — uruchom najpierw ./build.sh" >&2; exit 1; }
    sh setprop persist.ly.app.install true   # firmware domyślnie blokuje instalację APK spoza sklepu
    a install -r "$apk"
    # nazwa sieci Wi-Fi w statystykach wymaga od Androida 10 zgody na lokalizację
    sh pm grant $PKG android.permission.ACCESS_FINE_LOCATION 2>/dev/null || true
    ;;
  home)
    echo "Firmware uruchamia własny launcher ($STOCK) jawnie przy starcie i na przycisk Home,"
    echo "więc sama rola HOME nie wystarcza — launcher producenta zostanie WYŁĄCZONY (nie usunięty)."
    echo "Cofnięcie: tools/ottocast.sh $ip undo"
    ask "Kontynuować?" || exit 0
    sh cmd role add-role-holder android.app.role.HOME $PKG 0
    sh pm disable-user --user 0 $STOCK
    sh input keyevent HOME
    ;;
  timezone)
    tz=${1:-Europe/Warsaw}
    sh setprop persist.sys.timezone "$tz"
    echo "ustawiono $tz (pełny efekt po restarcie)"
    ;;
  faster)
    for k in window_animation_scale transition_animation_scale animator_duration_scale; do
      sh settings put global $k 0.5
    done
    ;;
  debloat)
    echo "Wyłączę: ${BLOAT[*]}"
    ask "Kontynuować?" || exit 0
    for p in $BLOAT; do sh pm disable-user --user 0 $p 2>/dev/null || true; done
    ;;
  ha)
    ADB_SERIAL=$dev "$here/ha-config.sh" "${1:?podaj plik, np. ha.env}"
    ;;
  undo)
    sh pm enable $STOCK
    sh cmd role add-role-holder android.app.role.HOME $STOCK 0
    for p in $BLOAT; do sh pm enable $p 2>/dev/null || true; done
    for k in window_animation_scale transition_animation_scale animator_duration_scale; do
      sh settings put global $k 1.0
    done
    echo "przywrócono launcher producenta i wyłączone aplikacje (Auto Launcher zostaje zainstalowany)"
    ;;
  *) echo "nieznane polecenie: $cmd" >&2; exit 1 ;;
esac
