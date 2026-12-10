#!/bin/zsh
# Sends Home Assistant connection settings (and optionally tiles) to Auto Launcher over adb.
#
#   tools/ha-config.sh ha.env            # ha.env: KEY=value file (template: tools/ha.env.example)
#   ADB_SERIAL=192.168.1.50:65535 tools/ha-config.sh ha.env
#
# Keep the file outside git (*.env is in .gitignore) — webhooks and the token are keys to your home.
# Messages in English, Polish or German (system language; force with AL_LANG=en|pl|de).
set -euo pipefail
source "${0:A:h}/lang.sh"
cfg=${1:-}
[[ -n $cfg ]] || { m "give a settings file, e.g. ha.env" "podaj plik z ustawieniami, np. ha.env" "Einstellungsdatei angeben, z. B. ha.env" >&2; exit 1; }
[[ -f $cfg ]] || { m "file not found: $cfg" "nie ma pliku: $cfg" "Datei nicht gefunden: $cfg" >&2; exit 1; }
adb=${ADB:-adb}
serial=()
[[ -n ${ADB_SERIAL:-} ]] && serial=(-s "$ADB_SERIAL")

args=()
while IFS= read -r line || [[ -n $line ]]; do
  [[ -z $line || $line == \#* ]] && continue
  key=${line%%=*}
  val=${line#*=}
  case $key in
    HA_LOCAL) k=ha_local ;;
    HA_REMOTE) k=ha_remote ;;
    HA_TOKEN) k=ha_token ;;
    HA_WEBHOOK_LOCAL) k=ha_hook_local ;;
    HA_WEBHOOK_CLOUD) k=ha_hook_cloud ;;
    HA_TILES) k=ha_tiles ;;        # JSON: [{"e":"cover.gate","n":"Gate","h":3}] (h=3: hold for 3 s)
    HA_MEDIUM) k=medium ;;         # medium tiles: ha:cover.gate|ha:light.living_room
    *) m "skipping unknown key: $key" "pomijam nieznany klucz: $key" "unbekannter Schlüssel übersprungen: $key" >&2; continue ;;
  esac
  [[ $val == *"'"* ]] && { m "value of $key contains an apostrophe — not supported" "wartość $key zawiera apostrof — nieobsługiwane" "Wert von $key enthält ein Apostroph — nicht unterstützt" >&2; exit 1; }
  args+=(--es "$k" "'$val'")
done < "$cfg"

(( ${#args} )) || { m "no values in $cfg" "brak wartości w $cfg" "keine Werte in $cfg" >&2; exit 1; }
# am runs in the device shell: values in single quotes so & ? = | in addresses pass unchanged
"$adb" "${serial[@]}" shell am broadcast -a pl.kakaki.autolauncher.CONFIG \
  -n pl.kakaki.autolauncher/.ConfigReceiver "${args[@]}"
