#!/usr/bin/env bash
# Unittests voor de hook .claude/hooks/bash-prompt-voorkomen.sh en zijn lezer
# bash-prompt-voorkomen.pl. Wat tegengehouden moet worden, volgt uit metingen met `claude -p` in
# bypass-modus; de gevallen onder "Claude Code laat door" zijn zo gemeten.

set -euo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO_ROOT=$(cd "$HERE/../.." && pwd)
readonly HERE REPO_ROOT
readonly HOOK="$REPO_ROOT/.claude/hooks/bash-prompt-voorkomen.sh"

werkmap=$(mktemp -d)
trap 'rm -rf "$werkmap"' EXIT

asserties=0
mislukt=0

ok() {
    asserties=$((asserties + 1))
    echo "OK: $1"
}

fout() {
    mislukt=1
    echo "FOUT: $1"
}

# draai <commando>: zet STATUS en UITVOER. Een hook die hangt, faalt hier in plaats van de suite
# te laten hangen.
draai() {
    STATUS=0
    UITVOER=$(jq -n --arg c "$1" '{tool_name: "Bash", tool_input: {command: $c}}' |
        timeout 5 bash "$HOOK" 2>&1) || STATUS=$?
}

# verwacht <wat> <status> [tekst die in de uitvoer moet staan]...
verwacht() {
    local wat=$1 status=$2
    shift 2

    if [[ "$STATUS" -eq 124 ]]; then
        fout "$wat — de hook liep langer dan 5 seconden"
        return
    fi

    if [[ "$STATUS" -ne "$status" ]]; then
        fout "$wat — exit $STATUS, verwacht $status. Uitvoer: $UITVOER"
        return
    fi

    for tekst in "$@"; do
        if [[ "$UITVOER" != *"$tekst"* ]]; then
            fout "$wat — '$tekst' ontbreekt in: $UITVOER"
            return
        fi
    done

    if [[ "$status" -eq 0 && -n "$UITVOER" ]]; then
        fout "$wat — doorgelaten, maar met uitvoer: $UITVOER"
        return
    fi

    ok "$wat"
}

# tegen <commando> [tekst]... en door <commando>: kort voor draai + verwacht.
tegen() {
    local c=$1
    shift
    draai "$c"
    verwacht "tegen: $c" 2 "$@"
}

door() {
    draai "$1"
    verwacht "door: $1" 0
}

# --- twee sluithaakjes: einde van een subshell tegen het einde van $(...) ---

# De vorm die review-agents liet hangen.
tegen 'D=$(mktemp -d /tmp/s/r2.XXXX 2>/dev/null || (mkdir -p /tmp/s && mktemp -d /tmp/s/r2.XXXX)); echo $D' \
    "Twee sluithaakjes" "mktemp -d X/naam.XXXX"
tegen 'x=$(false || (echo b)); echo "$x"' "Twee sluithaakjes"
tegen 'x=$( (echo a))' "Twee sluithaakjes"
tegen 'echo "$(ls || (cd /tmp; ls))"' "Twee sluithaakjes"
tegen 'a=$(echo $(b || (c)))' "Twee sluithaakjes"
tegen 'x=$((echo a) | cat)' "opent hier een subshell" "\$( ("
tegen 'n=$((cd /tmp && ls) | wc -l); rm -rf "$Q"/*' "opent hier een subshell" "rm-doel '\$Q/*'"

draai 'D=$(ls || (pwd)); E=$(ls || (pwd))'

if [[ "$STATUS" -eq 2 && $(grep -c "Twee sluithaakjes" <<<"$UITVOER") -eq 2 ]]; then
    ok "twee keer dezelfde vorm: elk fragment apart"
else
    fout "twee keer dezelfde vorm: elk fragment apart — $UITVOER"
fi

# Claude Code laat door.
door 'x=$(false || (echo b) ); echo "$x"'
door 'x=$( (echo a) )'
door 'x=$( (echo a) | cat)'
door 'x=`false || (echo b)`'
door 'x=$(echo $(false || (echo c) ) )'
door 'p=$( (gh pr checks 1; gh pr checks 2) 2>/dev/null | grep -c pending)'
door '(cd /tmp && ls)'
door 'ls && ( (cd /tmp; make) ) || true'
door 'mkdir -p /tmp/s && D=$(mktemp -d /tmp/s/r4-XXXX) && echo "$D"'

# Wat geen subshell is.
door 'n=$(( (3 + 4) * 2 )); echo $n'
door 'x=$( ((n > 1)) && echo groot )'
door 'a=(een twee); echo "${a[@]}"'
door 'diff <(sort a) <(sort b); x=$(diff <(sort a) <(sort b))'
door 'x=$(echo "(geen subshell))")'
door "x=\$(echo '(ook geen))' || echo \\(\\))"
door 'x=$(case a in a) echo een;; esac)'
door '[[ $x == @(a|b) ]] && echo ja'
door 'ls # $(a || (b))'

draai 'python3 - <<'"'"'EOF'"'"'
x = "$(a || (b))"
EOF
x=$(a || (b))'
verwacht "heredoc-inhoud telt niet, de regel erna wel" 2 "in: \$(a || (b))"

# --- rm met een doel dat leeg uitkomt op / of /* ---

tegen 'D=$(echo /tmp/x); rm -rf "$D"/*' "rm-doel '\$D/*'" "als \$D leeg is" "'/*'"
tegen 'rm -rf "$DIR"/*' "als \$DIR leeg is"
tegen 'rm -rf "$X/"' "wordt het doel '/'"
tegen 'rm -rf "$X"/.*' "'/.*'"
tegen 'rm -rf "$A$B"/*' "als \$A \$B leeg is"
tegen 'for f in a b; do rm -rf "$f"/*; done' "als \$f leeg is"
tegen 'select f in a b; do rm -rf "$f"/*; done' "als \$f leeg is"
tegen 'D=/tmp/x; read -r D; rm -rf "$D"/*' "als \$D leeg is"
tegen 'M=/tmp/x; mapfile M < f; rm -rf "$M"/*' "als \$M leeg is"
tegen 'D=/tmp/x; unset D; rm -rf "$D"/*' "als \$D leeg is"
tegen '(D=/tmp/x); rm -rf "$D"/*' "als \$D leeg is"
tegen 'x=$(D=/tmp/x); rm -rf "$D"/*' "als \$D leeg is"
tegen 'X=/tmp/x rm -rf "$X"/*' "als \$X leeg is"
tegen 'S=$(ls); M=$S; rm -rf "$M"/*' "als \$M leeg is"
tegen 'rm -rf "${X:-$Y}"/*' "als \${X:-\$Y} leeg is"
tegen 'rm -rf "${X:-""}"/*' "als \${X:-\"\"} leeg is"
tegen 'rm -rf "${X:+/tmp}"/*'
tegen 'rm -rf "${X: -1}"/*'
tegen 'rm -rf "${!X}"/*'
tegen 'rm -rf "$1"/*' "als \$1 leeg is"
tegen 'rm -rf "${1}"/*'
tegen 'rm -rf "$@"/*'
tegen 'P=; P+=$(pwd); rm -rf "$P"/*' "als \$P leeg is"
tegen 'if true; then rm -rf "$X"/*; fi'
tegen '! rm -rf "$X"/*'
tegen 'echo ok && sudo -E rm -rf "$X"/*'
tegen 'sudo -u root rm -rf "$X"/*'
tegen 'nice -n 5 rm -rf "$X"/*'
tegen 'timeout -s KILL 5 rm -rf "$X"/*'
tegen 'env -u Y Z=1 rm -rf "$X"/*'
tegen 'exec rm -rf "$X"/*'
tegen 'command rm -rf "$X"/*'
tegen '/bin/rm -rf "$X"/*'
tegen 'rmdir "$leeg"/'
tegen 'x=$(rm -rf "$Y"/*)'
tegen 'opruimen() { rm -rf "$Y"/*; }; opruimen'
tegen 'function opruimen { rm -rf "$Y"/*; }'
tegen 'rm	-rf	"$X"/*'
tegen 'echo a#b; rm -rf "$X"/*'
tegen 'rm -rf /tmp/a &>/dev/null "$X"/*'
tegen '2>/dev/null rm -rf "$X"/*'
tegen '>&2 rm -rf "$X"/*'
tegen "echo \$'it\\'s'; rm -rf \"\$X\"/*"
tegen 'a=(")" y); rm -rf "$X"/*'
tegen 'a=("x\"" y); rm -rf "$X"/*'
tegen 'a=(\( y); rm -rf "$X"/*'

draai 'rm -rf "$A"/* "$B"/* /tmp/vast'
verwacht "meerdere doelen: elk genoemd" 2 "rm-doel '\$A/*'" "rm-doel '\$B/*'"

draai 'rm -rf "$X"/* "$X"/*'

if [[ "$STATUS" -eq 2 && $(grep -c "rm-doel" <<<"$UITVOER") -eq 1 ]]; then
    ok "hetzelfde doel twee keer: één melding"
else
    fout "hetzelfde doel twee keer: één melding — $UITVOER"
fi

draai $'rm -rf "${D:+a\tb}"/*'
verwacht "tab in het doel breekt de melding niet" 2 "rm-doel '\${D:+a b}/*'"

tegen 'rm -rf "$(pwd)"' "doel met \$(...)"
tegen 'rm -rf `pwd`/x' "doel met \$(...)"
tegen 'rm -rf "`pwd`/x"' "doel met \$(...)"
tegen 'rm -rf "${X:-$(pwd)}"' "doel met \$(...)"
tegen 'rm -f "$(printf x)" 2>/dev/null || true' "doel met \$(...)"

# Claude Code laat door: een lege variabele laat geen / of /* over.
door 'T=$(mktemp -d); rm -rf "$T"'
door 'rm -f "$X_ONGEZET"'
door 'rm -f "$X/zzqq"'
door 'rm -f "/zzqq_$X"'
door 'D=$PWD/weg; rm -f "$D"'
door 'M=$HOME/x; rm -f "$M"/x'
door 'for f in *.tmp; do rm -f "$f"; done'
door 'rm -f /tmp/x/$naam.txt'
door 'M=/tmp/claude/mut; rm -rf "$M"/*; mkdir -p $M'
door 'S=/tmp/s; M=$S/mut; rm -rf "$M"/*'
door 'export W=/tmp/w && rm -rf "$W"/*'
door 'M=/tmp/m; for i in a; do rm -rf "$M"/*; done'
door 'rm -rf "${DIR:?}"/*'
door 'rm -rf "${DIR?}"/*'
door 'rm -rf "${DIR:?geen map}/x"'
door 'rm -f "${X:-/tmp/standaard}"/*'
door 'rm -rf "${X:=/tmp/w}"/*'
door 'rm -rf "${#X}"/*'
door 'rm -f /tmp/x.$$/*'
door 'rm -f /tmp/x.$((i+1))/*'
door 'rm -rf /tmp/vast/*'
door 'rm -f "/tmp/\$X"/*'
door 'git rm "$f"/*'
door 'podman rm -f "$cid"/*'
door 'echo "rm -rf $X/*"'
door "sed -i 's/rm -rf \$X\\/\\*//' f.sh"
door "trap 'rm -rf \"\$D\"/*' EXIT"
door 'rm -rf /tmp/x 2>/dev/null; ls >"$OUT"/*'
door $'cat > s.sh <<EOF\nrm -rf "$X"/*\nEOF'

# Na een heredoc gaat het lezen verder; een kapotte eindmarkering zou de rest inslikken.
tegen $'cat <<EOF\nx\nEOF\nrm -rf "$Y"/*'
tegen $'cat << EOF\nx\nEOF\nrm -rf "$Y"/*'
tegen $'cat <<\'EOF\'\nx\nEOF\nrm -rf "$Y"/*'
tegen $'cat <<"EOF"\nx\nEOF\nrm -rf "$Y"/*'
tegen $'cat <<-EOF\n\tx\n\tEOF\nrm -rf "$Y"/*'
tegen $'cat <<<"$x"\nrm -rf "$Y"/*'

# --- rm als tekst, in een commando met een functie, lus of "$(...)" ---

tegen "f(){ printf '%s\\n' \"\$1\"; }; f 'echo a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "for c in 'echo a; rm -rf \"\$X\"/*'; do printf '%s\\n' \"\$c\"; done" "Tekst die op een rm lijkt"
tegen "printf '%s\\n' \"\$(echo b)\" 'echo a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "printf '%s\\n' \"\`echo b\`\" 'echo a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "while false; do :; done; printf '%s\\n' 'echo a && rm -rf \"\$D\"/*'" "Tekst die op een rm lijkt"
tegen "function f { :; }; printf '%s\\n' 'a | rm -rf \"\$D\"/.*'" "Tekst die op een rm lijkt"

# Met een functie of lus erin kent Claude Code alleen wat daarvóór is toegekend.
tegen 'f() { local M=/tmp/m; rm -rf "$M"/*; }' "Tekst die op een rm lijkt"
tegen 'f () { M=/tmp/m; rm -rf "$M"/*; }; f' "Tekst die op een rm lijkt"
tegen 'f() { :; }; M=/tmp/m; rm -rf "$M"/*' "Tekst die op een rm lijkt"
tegen 'for i in a; do M=/tmp/m; rm -rf "$M"/*; done' "Tekst die op een rm lijkt"
door 'M=/tmp/m; f() { :; }; for i in a; do rm -rf "$M"/*; done'

# De echte rm in zo'n commando: één melding, niet ook nog als tekst.
draai 'for f in a; do rm -rf "$f"/*; done'
verwacht "echte rm in een lus: alleen de rm-melding" 2 "rm-doel"

if [[ "$UITVOER" == *"Tekst die op een rm lijkt"* ]]; then
    fout "echte rm in een lus — ook als tekst gemeld: $UITVOER"
else
    ok "echte rm in een lus — niet ook als tekst gemeld"
fi

# Claude Code laat door.
door "printf '%s\\n' 'echo a; rm -rf \"\$X\"/*'"
door "cd /tmp; printf '%s\\n' 'echo a; rm -rf \"\$X\"/*'"
door "x=\$(echo b); printf '%s\\n' 'echo a; rm -rf \"\$X\"/*'"
door "printf '%s' 'echo a; rm -rf \"\$X\"/*' > c.txt"
door "f(){ printf '%s\\n' \"\$1\"; }; f 'rm -rf \"\$X\"/*'"
door "for c in 'rm -rf \"\$X\"/*' ls; do printf '%s\\n' \"\$c\"; done"
door "f(){ :; }; printf '%s\\n' 'echo a; rm -rf \"\${X:?}\"/*'"
door "f(){ :; }; printf '%s\\n' 'echo a; rm -rf /tmp/vast'"

# --- takken van de lezer: elk geval hieronder vangt een fout in één regel ervan ---

tegen 'z=$(a=(p q) || (r))' "Twee sluithaakjes"
tegen 'x=$((a) || (b))' "Twee sluithaakjes"
tegen 'y=$( ((n)) || (b))' "Twee sluithaakjes"
tegen "a=(')' y); rm -rf \"\$X\"/*"
tegen 'a=("))" y); rm -rf "$X"/*'
tegen 'n=$(( (3+4)*2 )); rm -rf "$X"/*'
tegen 'n=$((1));rm -rf "$X"/*'
tegen '((n > 1)) && rm -rf "$X"/*'
tegen 'rm -rf "$((echo a) | cat)"' "doel met \$(...)"
tegen 'f=/tmp/x; for f in a; do rm -rf "$f"/*; done' "als \$f leeg is"
tegen 'X=/a; rm -rf "${X:+}"/*'
tegen 'X=/a; rm -rf "${X:5}"/*'
tegen 'rm -rf "$X"$'"'"'/'"'"
tegen 'echo "$" $; rm -rf "$X"/*'
tegen 'x=`D=/a`; rm -rf "$D"/*' "als \$D leeg is"
tegen 'x=`rm -rf "$X"/*`'
tegen 'cat <(D=/a); rm -rf "$D"/*' "als \$D leeg is"
tegen 'rm -f <(echo)' "doel met \$(...)"
tegen 'rm -rf "$X"/*>/dev/null'
tegen 'rm -rf "$X"/*&>/dev/null'
tegen 'rm -rf \/"$X"'
tegen "rm -rf '/'\"\$X\""
tegen $'rm -rf <<EOF "$X"/*\nx\nEOF'
tegen "f(){ :; }; printf x 'a; rm -rf \"\$1\"/*'" "Tekst die op een rm lijkt"
door 'M=/tmp/m; for i in a; do echo; rm -rf "$M"/*; done'
door "M=/a; f(){ :; }; printf x 'a; rm -rf \"\${M}\"/*'"
door "M=/a; f(){ :; }; printf x 'a; rm -rf \"\$M\"/*'"
door 'rm -rf "$$"/*'
door 'rm -rf "\/$X"/*'
door 'rm -rf &>"$X"/* /tmp/a'
door "echo 'open"
door 'echo $"vertaald"'

draai 'rm -rf "$(pwd)"/*'

if [[ "$STATUS" -eq 2 && $(grep -c "^- " <<<"$UITVOER") -eq 1 ]]; then
    ok "\$(...) in een doel dat ook /* wordt: één melding"
else
    fout "\$(...) in een doel dat ook /* wordt: één melding — $UITVOER"
fi

# --- invoer en uitzetten ---

door 'ls -la'
door ''

STATUS=0
UITVOER=$(printf '%s' '{"tool_input": {"file_path": "/x"}}' | bash "$HOOK" 2>&1) || STATUS=$?
verwacht "geen command-veld" 0

STATUS=0
UITVOER=$(printf 'geen json' | bash "$HOOK" 2>&1) || STATUS=$?
verwacht "kapotte invoer" 0

STATUS=0
UITVOER=$(jq -n '{tool_input: {command: "rm -rf \"$X\"/*"}}' | FBS_HOOK_BASH_PROMPT=0 bash "$HOOK" 2>&1) || STATUS=$?
verwacht "uitgezet met FBS_HOOK_BASH_PROMPT=0" 0

# shellcheck disable=SC2016 # de $X hoort letterlijk in het commando
printf 'rm -rf "$X"/*; %.0s' $(seq 1 20000) >"$werkmap/groot.txt"
STATUS=0
UITVOER=$(jq -n --rawfile c "$werkmap/groot.txt" '{tool_input: {command: $c}}' | timeout 5 bash "$HOOK" 2>&1) || STATUS=$?
verwacht "commando boven 256 KiB: doorgelaten zonder te lezen" 0

# shellcheck disable=SC2016
diep=$(printf 'echo $(%.0s' $(seq 1 2000))
draai "$diep"
verwacht "diep geneste \$(: binnen de tijd" 0

# Zonder jq of perl laat de guard alles door.
for ontbrekend in jq perl; do
    map="$werkmap/zonder-$ontbrekend"
    mkdir "$map"

    for gereedschap in bash cat dirname jq perl; do
        if [[ "$gereedschap" != "$ontbrekend" ]]; then
            ln -s "$(command -v "$gereedschap")" "$map/$gereedschap"
        fi
    done

    json=$(jq -n '{tool_input: {command: "rm -rf \"$X\"/*"}}')
    STATUS=0
    UITVOER=$(printf '%s' "$json" | PATH="$map" "$map/bash" "$HOOK" 2>&1) || STATUS=$?
    verwacht "zonder $ontbrekend: doorgelaten" 0
done

echo "ASSERTIES=$asserties"
exit "$mislukt"
