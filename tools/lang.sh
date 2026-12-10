# Message language for the tools: English (default), Polish, German.
# Taken from AL_LANG, LC_ALL, LC_MESSAGES or LANG (e.g. pl_PL.UTF-8), on macOS also the system locale.
# Force it with e.g.  AL_LANG=de tools/ottocast.sh ...
_l=${AL_LANG:-${LC_ALL:-${LC_MESSAGES:-${LANG:-}}}}
if [[ -z $_l || $_l == C* || $_l == POSIX* ]] && [[ $OSTYPE == darwin* ]]; then
  _l=$(defaults read -g AppleLocale 2>/dev/null || true)
fi
case ${_l:l} in pl*) L=pl ;; de*) L=de ;; *) L=en ;; esac
unset _l
# m "English" "Polski" "Deutsch" — prints the text in the current language
m() { case $L in pl) print -r -- "$2" ;; de) print -r -- "$3" ;; *) print -r -- "$1" ;; esac }
# ask "question" — yes/no; accepts y / t / j (yes, tak, ja)
ask() {
  local r
  printf '%s [%s] ' "$1" "$(m y/N t/N j/N)"
  read -r r || true
  [[ ${r:l} == (y|yes|t|tak|j|ja) ]] && return 0
  m "skipped" "pominięto" "übersprungen"; return 1
}
