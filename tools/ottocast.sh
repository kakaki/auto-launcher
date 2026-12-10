#!/bin/zsh
# Sets up an Ottocast Play2Video Pro box (Android 12, Allwinner H618) for Auto Launcher — over adb.
# Every step can be undone (see "undo"). The script flashes nothing and deletes no system files.
#
#   tools/ottocast.sh <IP> status          # what is set right now
#   tools/ottocast.sh <IP> install         # allow APK installs and install build/AutoLauncher.apk
#   tools/ottocast.sh <IP> home            # Auto Launcher as the home screen (disables the vendor launcher)
#   tools/ottocast.sh <IP> timezone Europe/Berlin
#   tools/ottocast.sh <IP> faster          # 0.5× animations
#   tools/ottocast.sh <IP> debloat         # disables a few unneeded apps (list below)
#   tools/ottocast.sh <IP> ha ha.env       # Home Assistant settings (see tools/ha-config.sh)
#   tools/ottocast.sh <IP> undo            # restores the vendor launcher and disabled apps
#
# Wi-Fi adb on the box always uses port 65535 (no authorization — keep the box on a trusted network).
# Box IP: Settings → Wi-Fi, or the client list in your router.
# Messages in English, Polish or German (system language; force with AL_LANG=en|pl|de).
set -euo pipefail
here=${0:A:h}
source "$here/lang.sh"

ip=${1:-}; [[ -n $ip ]] || { m "usage: tools/ottocast.sh <box IP> {status|install|home|timezone|faster|debloat|ha|undo}" \
  "użycie: tools/ottocast.sh <IP boksa> {status|install|home|timezone|faster|debloat|ha|undo}" \
  "Aufruf: tools/ottocast.sh <IP der Box> {status|install|home|timezone|faster|debloat|ha|undo}" >&2; exit 1; }
cmd=${2:-status}; shift 2 2>/dev/null || true
adb=${ADB:-adb}
dev="$ip"; [[ $dev == *:* ]] || dev="$ip:65535"
PKG=pl.kakaki.autolauncher
STOCK=com.android.launcher3
# unneeded on the box: vendor app store, print services, preinstalled IPTV player
BLOAT=(com.cartizan.appstore com.android.bips com.android.printservice.recommendation com.nst.iptvsmarterstvbox)

# label padded to 15 characters (counts letters, not bytes, so ą/ü line up)
row() { local LC_ALL=en_US.UTF-8 l="$1"; print -r -- "${(r:15:)l}$2"; }
a() { "$adb" -s "$dev" "$@"; }
sh() { a shell "$@"; }

"$adb" connect "$dev" >/dev/null
a get-state >/dev/null || { m "cannot connect to $dev" "brak połączenia z $dev" "keine Verbindung zu $dev" >&2; exit 1; }

case $cmd in
  status)
    row "$(m model: model: Modell:)" "$(sh getprop ro.product.model)  Android $(sh getprop ro.build.version.release)"
    row "$(m 'APK install:' 'instalacja:' 'APK-Install:')" "persist.ly.app.install=$(sh getprop persist.ly.app.install)"
    row "$(m 'time zone:' 'strefa czasu:' 'Zeitzone:')" "$(sh getprop persist.sys.timezone)"
    row "launcher:" "$(sh pm list packages $PKG | head -1 | sed 's/package://')"
    row "$(m 'home screen:' 'ekran główny:' 'Startbildsch.:')" "$(sh cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1)"
    row "$(m disabled: wyłączone: deaktiviert:)" "$(sh pm list packages -d | sed 's/package://' | tr '\n' ' ')"
    ;;
  install)
    apk=${1:-$here/../build/AutoLauncher.apk}
    [[ -f $apk ]] || { m "$apk not found — run ./build.sh first" "brak $apk — uruchom najpierw ./build.sh" "$apk nicht gefunden — zuerst ./build.sh ausführen" >&2; exit 1; }
    sh setprop persist.ly.app.install true   # the firmware blocks APK installs outside its store by default
    a install -r "$apk"
    # since Android 10 the Wi-Fi name (shown in stats) needs location permission
    sh pm grant $PKG android.permission.ACCESS_FINE_LOCATION 2>/dev/null || true
    ;;
  home)
    m "The firmware starts its own launcher ($STOCK) explicitly at boot and on the Home button," \
      "Firmware uruchamia własny launcher ($STOCK) jawnie przy starcie i na przycisk Home," \
      "Die Firmware startet ihren eigenen Launcher ($STOCK) explizit beim Booten und bei Home,"
    m "so the HOME role alone is not enough — the vendor launcher will be DISABLED (not removed)." \
      "więc sama rola HOME nie wystarcza — launcher producenta zostanie WYŁĄCZONY (nie usunięty)." \
      "daher reicht die HOME-Rolle allein nicht — der Hersteller-Launcher wird DEAKTIVIERT (nicht entfernt)."
    m "Undo: tools/ottocast.sh $ip undo" "Cofnięcie: tools/ottocast.sh $ip undo" "Rückgängig: tools/ottocast.sh $ip undo"
    ask "$(m 'Continue?' 'Kontynuować?' 'Fortfahren?')" || exit 0
    sh cmd role add-role-holder android.app.role.HOME $PKG 0
    sh pm disable-user --user 0 $STOCK
    sh input keyevent HOME
    ;;
  timezone)
    tz=${1:-Europe/Berlin}
    sh setprop persist.sys.timezone "$tz"
    m "set to $tz (fully applied after reboot)" "ustawiono $tz (pełny efekt po restarcie)" "$tz gesetzt (vollständig nach Neustart)"
    ;;
  faster)
    for k in window_animation_scale transition_animation_scale animator_duration_scale; do
      sh settings put global $k 0.5
    done
    m "animations 0.5×" "animacje 0.5×" "Animationen 0,5×"
    ;;
  debloat)
    m "Will disable: ${BLOAT[*]}" "Wyłączę: ${BLOAT[*]}" "Wird deaktiviert: ${BLOAT[*]}"
    ask "$(m 'Continue?' 'Kontynuować?' 'Fortfahren?')" || exit 0
    for p in $BLOAT; do sh pm disable-user --user 0 $p 2>/dev/null || true; done
    ;;
  ha)
    f=${1:-}; [[ -n $f ]] || { m "give a settings file, e.g. ha.env" "podaj plik, np. ha.env" "Einstellungsdatei angeben, z. B. ha.env" >&2; exit 1; }
    ADB_SERIAL=$dev "$here/ha-config.sh" "$f"
    ;;
  undo)
    sh pm enable $STOCK
    sh cmd role add-role-holder android.app.role.HOME $STOCK 0
    for p in $BLOAT; do sh pm enable $p 2>/dev/null || true; done
    for k in window_animation_scale transition_animation_scale animator_duration_scale; do
      sh settings put global $k 1.0
    done
    m "vendor launcher and disabled apps restored (Auto Launcher stays installed)" \
      "przywrócono launcher producenta i wyłączone aplikacje (Auto Launcher zostaje zainstalowany)" \
      "Hersteller-Launcher und deaktivierte Apps wiederhergestellt (Auto Launcher bleibt installiert)"
    ;;
  *) m "unknown command: $cmd" "nieznane polecenie: $cmd" "unbekannter Befehl: $cmd" >&2; exit 1 ;;
esac
