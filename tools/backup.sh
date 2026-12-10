#!/bin/zsh
# Backs up or restores all Auto Launcher settings over adb
# (tiles, order, folders, driving buttons, theme, night mode, HA connection).
#
#   tools/backup.sh export [file]     # default: auto-launcher-backup.json
#   tools/backup.sh import file
#   ADB_SERIAL=192.168.1.50:65535 tools/backup.sh export
#
# The file contains your Home Assistant token and webhooks — keep it private, never commit it.
# Messages in English, Polish or German (system language; force with AL_LANG=en|pl|de).
set -euo pipefail
source "${0:A:h}/lang.sh"
adb=${ADB:-adb}
serial=()
[[ -n ${ADB_SERIAL:-} ]] && serial=(-s "$ADB_SERIAL")
recv=pl.kakaki.autolauncher/.ConfigReceiver

case ${1:-} in
  export)
    out=${2:-auto-launcher-backup.json}
    res=$("$adb" "${serial[@]}" shell am broadcast -n $recv --ez export true | tail -1)
    b64=${res#*data=\"}
    b64=${b64%\"*}
    [[ $res == *data=* && -n $b64 ]] || { m "no answer from the launcher: $res" "brak odpowiedzi launchera: $res" "keine Antwort vom Launcher: $res" >&2; exit 1; }
    umask 077
    print -rn -- "$b64" | base64 -D > "$out" 2>/dev/null || true
    chmod 600 "$out"
    grep -q '"pl.kakaki.autolauncher"' "$out" 2>/dev/null || {
      rm -f "$out"
      m "the launcher did not return a backup (version 4.0 or newer needed)" \
        "launcher nie zwrócił kopii (potrzebna wersja 4.0 lub nowsza)" \
        "der Launcher hat keine Sicherung geliefert (Version 4.0 oder neuer nötig)" >&2
      exit 1
    }
    m "saved: $out (contains the HA token — keep it private)" \
      "zapisano: $out (zawiera token HA — trzymaj prywatnie)" \
      "gespeichert: $out (enthält das HA-Token — privat halten)"
    ;;
  import)
    in=${2:-}
    [[ -f $in ]] || { m "file not found: $in" "nie ma pliku: $in" "Datei nicht gefunden: $in" >&2; exit 1; }
    grep -q '"pl.kakaki.autolauncher"' "$in" || { m "not an Auto Launcher backup: $in" "to nie jest kopia Auto Launchera: $in" "keine Auto-Launcher-Sicherung: $in" >&2; exit 1; }
    ask "$(m "Replace ALL launcher settings on the device with $in?" "Zastąpić WSZYSTKIE ustawienia launchera na urządzeniu plikiem $in?" "ALLE Launcher-Einstellungen auf dem Gerät durch $in ersetzen?")" || exit 0
    b64=$(base64 < "$in" | tr -d '\n')
    "$adb" "${serial[@]}" shell am broadcast -n $recv --es import_b64 "'$b64'" | tail -1
    "$adb" "${serial[@]}" shell am force-stop pl.kakaki.autolauncher
    "$adb" "${serial[@]}" shell am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null
    m "done — launcher restarted" "gotowe — launcher uruchomiony ponownie" "fertig — Launcher neu gestartet"
    ;;
  *)
    m "usage: tools/backup.sh export [file] | import file" \
      "użycie: tools/backup.sh export [plik] | import plik" \
      "Verwendung: tools/backup.sh export [Datei] | import Datei" >&2
    exit 1
    ;;
esac
