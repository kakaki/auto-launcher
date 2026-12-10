#!/bin/zsh
# Wysyła ustawienia połączenia z Home Assistant do Auto Launchera przez adb.
#
#   tools/ha-config.sh ha.env            # ha.env: plik KLUCZ=wartość (wzór: tools/ha.env.example)
#   ADB_SERIAL=192.168.1.50:5555 tools/ha-config.sh ha.env
#
# Plik z wartościami trzymaj poza gitem (*.env jest w .gitignore) — webhook i token to klucze do domu.
set -euo pipefail
cfg=${1:?podaj plik z ustawieniami, np. ha.env}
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
    HA_TILES) k=ha_tiles ;;        # JSON: [{"e":"cover.brama","n":"Brama","h":3}] (h=3: przytrzymanie 3 s)
    HA_MEDIUM) k=medium ;;         # średnie kafelki: ha:cover.brama|ha:light.salon
    *) echo "pomijam nieznany klucz: $key" >&2; continue ;;
  esac
  [[ $val == *"'"* ]] && { echo "wartość $key zawiera apostrof — nieobsługiwane" >&2; exit 1; }
  args+=(--es "$k" "'$val'")
done < "$cfg"

(( ${#args} )) || { echo "brak wartości w $cfg" >&2; exit 1; }
# am działa w powłoce urządzenia: wartości w apostrofach, żeby & ? = w adresach przeszły bez zmian
"$adb" "${serial[@]}" shell am broadcast -a pl.kakaki.autolauncher.CONFIG \
  -n pl.kakaki.autolauncher/.ConfigReceiver "${args[@]}"
