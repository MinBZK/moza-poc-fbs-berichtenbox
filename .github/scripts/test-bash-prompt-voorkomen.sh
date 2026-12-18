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
tegen 'S=$(ls); M=$S; rm -rf "$M"/*' "rm-doel '\$M/*'"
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
# Met een functie leest Claude Code alleen blind, en een rm vooraan in de body ziet hij niet.
door 'opruimen() { rm -rf "$Y"/*; }; opruimen'
door 'function opruimen { rm -rf "$Y"/*; }'
door 'f () { rm -rf "$Y"/*; }'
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
tegen "trap 'rm -rf \"\$D\"/*' EXIT" "rm-doel '\$D/*'"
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
door "while false; do :; done; printf '%s\\n' 'echo a && rm -rf \"\$D\"/*'"
tegen "function f { :; }; printf '%s\\n' 'a | rm -rf \"\$D\"/.*'" "Tekst die op een rm lijkt"

# Na een functie, pipe, `||`, subshell of substitutie als argument kent Claude Code geen
# toegekende waarde meer; in een lus alleen die van ervoor.
tegen 'f() { local M=/tmp/m; rm -rf "$M"/*; }' "door een functie of een variabele"
tegen 'f () { M=/tmp/m; rm -rf "$M"/*; }; f' "door een functie of een variabele"
tegen 'f() { :; }; M=/tmp/m; rm -rf "$M"/*' "door een functie of een variabele"
tegen 'for i in a; do M=/tmp/m; rm -rf "$M"/*; done' "als \$M leeg is"
tegen 'M=/tmp/m; f() { :; }; for i in a; do rm -rf "$M"/*; done' "door een functie of een variabele"
tegen 'M=/tmp/m; f(){ :; }; false && rm -f "$M"/*' "door een functie of een variabele"
tegen 'M=/tmp/m; ls | cat; rm -rf "$M"/*' "als \$M leeg is"
tegen 'M=/tmp/m; true || false; rm -rf "$M"/*' "als \$M leeg is"
tegen 'M=/tmp/m; (cd /tmp); rm -rf "$M"/*' "als \$M leeg is"
tegen 'M=/tmp/m; { :; }; rm -rf "$M"/*' "als \$M leeg is"
tegen 'M=/tmp/m; case a in a) :;; esac; rm -rf "$M"/*' "als \$M leeg is"
tegen 'M=/tmp/m; echo $(echo b); rm -rf "$M"/*' "als \$M leeg is"
tegen 'M=/tmp/m; x="$(echo b)"; rm -rf "$M"/*' "als \$M leeg is"
tegen 'M=/tmp/m; echo "$((1+1))"; rm -rf "$M"/*' "als \$M leeg is"
tegen 'M=/tmp/m; cat <(echo a); rm -rf "$M"/*' "als \$M leeg is"
tegen $'M=/tmp/m; cat <<EOF\nx\nEOF\nrm -rf "$M"/*' "als \$M leeg is"
tegen 'D=/tmp/x | true; rm -rf "$D"/*' "als \$D leeg is"
tegen 'M=/tmp/m; function f { :; }; rm -rf "$M"/*' "door een functie of een variabele"
tegen 'M=/tmp/m; x="${Y:-$(pwd)}"; rm -rf "$M"/*' "rm-doel '\$M/*'"
tegen 'M=/tmp/m; x="`echo b`"; rm -rf "$M"/*' "als \$M leeg is"
tegen 'M=/tmp/m; cat < <(echo a); rm -rf "$M"/*' "als \$M leeg is"
tegen 'D=(); rm -rf "$D"/*' "als \$D leeg is"
tegen 'D=($(mktemp -d)); rm -rf "$D"/*' "als \$D leeg is"
door 'M=/tmp/m; for i in a; do echo; rm -rf "$M"/*; done'
door 'M=/tmp/m; if true; then rm -rf "$M"/*; fi'
door 'M=/tmp/m; true && rm -rf "$M"/* || true'
door 'M=/tmp/m; x=$(echo b); rm -rf "$M"/*'
door 'M=/tmp/m; n=$((1+1)); rm -rf "$M"/*'
door "M=/tmp/m; f(){ :; }; printf x 'a; rm -rf \"\${M:?}\"/*'"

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
tegen "M=/tmp/m; f(){ :; }; printf x 'a; rm -rf \"\${M}\"/*'" "Tekst die op een rm lijkt"
tegen "M=/tmp/m; f(){ :; }; printf x 'a; rm -rf \"\$M\"/*'" "Tekst die op een rm lijkt"
door "M=/tmp/m; for i in a; do :; done; printf x 'a; rm -rf \"\$M\"/*'"
door "M=/tmp/m; for i in a; do :; done; printf x 'a; rm -rf \"\${M}\"/*'"
door 'rm -rf "$$"/*'
door 'rm -rf "\/$X"/*'
door 'rm -rf &>"$X"/* /tmp/a'
door "echo '(open"
door 'echo $"(vertaald"'
door 'x=(a b'
door 'echo $"vertaald"'

draai 'rm -rf "$(pwd)"/*'

if [[ "$STATUS" -eq 2 && $(grep -c "^- " <<<"$UITVOER") -eq 1 ]]; then
    ok "\$(...) in een doel dat ook /* wordt: één melding"
else
    fout "\$(...) in een doel dat ook /* wordt: één melding — $UITVOER"
fi

# --- ronde 2: blinde lezing, prefixen, doelvormen, diepere nesting ---

# Ook een subshell, `{ }`, case, heredoc, `<(...)` of een substitutie als argument maken de lezing blind.
tegen "(cd /tmp; ls); printf '%s\\n' 'echo a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "{ :; }; printf '%s\\n' 'echo a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "case a in a) :;; esac; printf '%s\\n' 'echo a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "echo \$(echo b); printf '%s\\n' 'echo a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "echo \`echo b\`; printf '%s\\n' 'echo a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "cat <(echo a); printf '%s\\n' 'echo a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "echo \"\$((1+1))\"; printf '%s\\n' 'echo a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "echo \"\${Y:-\$(pwd)}\"; printf '%s\\n' 'echo a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen $'cat <<EOF\nx\nEOF\nprintf \'%s\\n\' \'echo a; rm -rf "$X"/*\''  "Tekst die op een rm lijkt"
door "ls | cat; printf '%s\\n' 'echo a; rm -rf \"\$X\"/*'"
door "if true; then :; fi; printf '%s\\n' 'echo a; rm -rf \"\$X\"/*'"
door "[[ -n a ]]; printf '%s\\n' 'echo a; rm -rf \"\$X\"/*'"
door "x=\`echo b\`; printf '%s\\n' 'echo a; rm -rf \"\$X\"/*'"

# Sleutelwoorden en omhulsels voor de rm in de tekst kijkt Claude Code voorbij; een ( niet.
for prefix in 'then' 'do' '!' 'sudo' 'timeout 5' 'sudo -u root'; do
    tegen "f(){ :; }; printf x 'echo a; $prefix rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
done

door "f(){ :; }; printf x 'echo a; (rm -rf \"\$X\"/*'"
tegen "f(){ :; }; printf x 'a; rmdir \"\$X\"/'" "Tekst die op een rm lijkt"
tegen "f(){ :; }; printf x 'a; rm -rf \"\${X}\"/*'" "Tekst die op een rm lijkt"
door "f(){ :; }; printf x 'a; rm -rf \"\${X:-/tmp}\"/*'"

# Heredoc-inhoud en commentaar leest Claude Code ook blind niet.
door $'f(){ :; }; cat > s.txt <<\'EOF\'\nrm -rf "$X"/*\nEOF'
door $'x="$(echo b)"; cat > s.txt <<\'EOF\'\na; rm -rf "$X"/*\nEOF'
door 'f(){ :; }; ls # a; rm -rf "$X"/*'
door 'x="$(echo b)"; echo a # ; rm -rf "$X"/*'

# De melding toont de rm zonder de sluitquote van de string.
draai "f(){ :; }; printf x 'a; rm -rf \"\$X\"/*'"
verwacht "melding zonder losse sluitquote" 2 "lijkt: 'rm -rf \"\$X\"/*'"

if [[ "$UITVOER" == *"/*''"* ]]; then
    fout "melding zonder losse sluitquote — $UITVOER"
else
    ok "melding zonder losse sluitquote — geen dubbele quote"
fi

# Een echte rm na een functie: de rm-melding, niet ook nog als tekst.
draai 'f() { :; }; rm -rf "$X"/*'

if [[ "$STATUS" -eq 2 && $(grep -c "^- " <<<"$UITVOER") -eq 1 && "$UITVOER" == *rm-doel* ]]; then
    ok "echte rm na een functie: één rm-melding"
else
    fout "echte rm na een functie: één rm-melding — $UITVOER"
fi

# Doelen die ook bij Claude Code root-achtig zijn.
tegen 'rm -rf "$X"/*/' "'/*/'"
tegen 'rm -rf "$X"/*/*' "'/*/*'"
door 'rm -rf "$X"/./*'
door 'rm -rf "$X"/..'

# `))` met een tussenliggende subshell; zonder $( eromheen niet.
tegen 'x=$( ( (echo a)) ); echo "$x"' "Twee sluithaakjes"
door 'x=$( ( (echo a) ) )'
door 'diff <( (echo a)) b'
door '( (echo a))'

# Takken van de lezer die de review vond.
tegen 'f() { :; }; rm -rf "$X"/*' "rm-doel"
tegen 'if false; then :; else rm -rf "$X"/*; fi'
tegen 'if rm -rf "$X"/*; then :; fi'
tegen 'until rm -rf "$X"/*; do :; done'
tegen 'time rm -rf "$X"/*'
tegen 'nohup rm -rf "$X"/*'
tegen 'builtin rm -rf "$X"/*'
tegen 'sudo -g wheel rm -rf "$X"/*'
tegen 'sudo -uroot rm -rf "$X"/*'
tegen 'env -C /tmp rm -rf "$X"/*'
tegen 'timeout -k 1 5 rm -rf "$X"/*'
tegen "a=('x'); rm -rf \"\$X\"/*"
tegen 'a=("x"); rm -rf "$X"/*'
tegen "a=('' x); rm -rf \"\$X\"/*"
tegen 'a=("" x); rm -rf "$X"/*'
tegen 'a=(\)); rm -rf "$X"/*'
tegen "echo ''; rm -rf \"\$X\"/*"
tegen "echo 'a';rm -rf \"\$X\"/*"
tegen 'echo "a\"b"; rm -rf "$X"/*'
tegen $'cat <<\\EOF\nx\nEOF\nrm -rf "$Y"/*'
tegen $'cat <<EOF>out\nx\nEOF\nrm -rf "$Y"/*'
tegen 'rm -rf "${X:-${Y}}"/*'
tegen 'rm -rf /tmp/x.$$ "$X"/*'
tegen 'D=$((cd /tmp && pwd) | head -1); rm -rf "$D"/*' "als \$D leeg is"
tegen 'diff <(rm -rf "$X"/*) b'
tegen 'D=/tmp/x; readarray D < f; rm -rf "$D"/*'
tegen 'rm -rf >&2 "$X"/*'
tegen 'rm -rf "${X#a}"/*'
tegen 'rm -rf "$*"/*'
tegen "rm -rf \"\${X:-''}\"/*"
door 'echo function; D=/tmp/d; rm -rf "$D"/*'
door 'd=/tmp/d; rm -rf "$d"/*'
door '_d=/tmp/d; rm -rf "$_d"/*'
door 'declare D=/tmp/d; rm -rf "$D"/*'
door 'T=/tmp/t; rm -rf "${T}"/*'
door 'M=/tmp/m; rm -rf "$X$M"/*'
door $'cat > s.sh <<EOF\na\nrm -rf "$X"/*\nEOF'

# --- ronde 3, gemeten ---

# Een functie ergens in het commando, ook na de rm.
tegen 'M=/tmp/m; rm -rf "$M"/*; f(){ :; }' "door een functie of een variabele"
tegen "M=/tmp/m; for i in a; do :; done; f(){ :; }; printf x 'a; rm -rf \"\$M\"/*'" "Tekst die op een rm lijkt"

# Binnen $(...): `;`, `|` en een geneste "$(...)" vergeten en lezen blind; `&&`/`||` bevriezen
# alleen latere toekenningen; een subshell erbinnen ook.
tegen 'M=/tmp/m; x=$(ls | cat); rm -rf "$M"/*' "als \$M leeg is"
tegen 'M=/tmp/m; x=$(echo a; echo b); rm -rf "$M"/*' "als \$M leeg is"
tegen $'M=/tmp/m; x=$(echo a\necho b); rm -rf "$M"/*' "als \$M leeg is"
tegen 'x=$(echo a && echo b); M=/tmp/m; rm -rf "$M"/*' "als \$M leeg is"
tegen "x=\$(echo a; echo b); printf x 'a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "x=\$(echo a | cat); printf x 'a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen 'M=/tmp/m; H=$(cd "$(dirname "$M")" && pwd); rm -rf "$M"/*' "rm-doel '\$M/*'"
tegen 'M=/tmp/m; x=$(echo "$(echo a)"); rm -rf "$M"/*' "als \$M leeg is"
tegen "x=\"\$(echo b)\"; printf x 'a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "x=\"\`echo b\`\"; printf x 'a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "cat < <(echo a); printf x 'a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
door 'M=/tmp/m; x=$(echo a || true); rm -rf "$M"/*'
door 'M=/tmp/m; x=$(echo a && true); rm -rf "$M"/*'
door "x=\$(echo a && echo b); printf x 'a; rm -rf \"\$X\"/*'"
door 'M=/tmp/m; x=$( (cd /tmp) ); rm -rf "$M"/*'
tegen 'x=$( (cd /tmp) ); M=/tmp/m; rm -rf "$M"/*' "als \$M leeg is"
door "x=\$( (cd /tmp) ); printf x 'a; rm -rf \"\$X\"/*'"

# `&`, `(( ))`, een array-toekenning en $(...) in een omleiding vergeten; `>|` en `||` in [[ ]] niet.
tegen 'M=/tmp/m; sleep 0 & rm -rf "$M"/*' "als \$M leeg is"
door "sleep 0 & printf x 'a; rm -rf \"\$X\"/*'"
tegen 'M=/tmp/m; (( 1 )); rm -rf "$M"/*' "als \$M leeg is"
tegen '(( 1 )); M=/tmp/m; rm -rf "$M"/*' "als \$M leeg is"
tegen "(( 1 )); printf x 'a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen 'M=/tmp/m; a=(); rm -rf "$M"/*' "als \$M leeg is"
tegen 'M=/tmp/m; echo a > $(echo /dev/null); rm -rf "$M"/*' "als \$M leeg is"
door 'M=/tmp/m; echo a >| /dev/null; rm -rf "$M"/*'
door 'M=/tmp/m; [[ a || b ]]; rm -rf "$M"/*'
door 'M=/tmp/m; [[ a && b ]] && rm -rf "$M"/*'
tegen '[[ a ]]; M=/tmp/m; ls | cat; rm -rf "$M"/*' "als \$M leeg is"

# Lussen: waarden van ervóór blijven, een toekenning in de lus niet; de blinde lezing kent ook
# latere letterlijke toekenningen.
door 'M=/tmp/m; while false; do rm -rf "$M"/*; done'
door 'M=/tmp/m; for f in $(ls /tmp/m); do rm -rf "$M"/*; done'
tegen 'M=/tmp/m; for i in a; do M=/tmp/n; rm -rf "$M"/*; done' "als \$M leeg is"
door "for i in a; do :; done; M=/tmp/m; printf x 'a; rm -rf \"\$M\"/*'"
door "M=/tmp/m; until true; do :; done; printf x 'a; rm -rf \"\$M\"/*'"
tegen 'x=$(M=/tmp/m; while false; do :; done); printf x '"'"'a; rm -rf "$M"/*'"'" "Tekst die op een rm lijkt"

# In de tekst: een toekenning, `&` of newline voor de rm.
tegen "f(){ :; }; printf x 'a; X=1 rm -rf \"\$Y\"/*'" "Tekst die op een rm lijkt"
tegen "f(){ :; }; printf x 'a & rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen $'f(){ :; }; printf x \'a\nrm -rf "$X"/*\'' "Tekst die op een rm lijkt"
tegen "f(){ :; }; printf x 'a; sudo -E rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
door "f(){ :; }; printf x 'a; rm -rf \"\${X?}\"/*'"
tegen "f(){ :; }; printf x 'a; rm -rf \"\$?\"/*'" "Tekst die op een rm lijkt"
tegen 'rm -rf "$?"/*'

draai 'f(){ :; }; printf x "a; rm -rf $X/*"'
verwacht "melding zonder losse sluitquote van een dubbele string" 2 "lijkt: 'rm -rf \$X/*'"

if [[ "$UITVOER" == *'/*"'* ]]; then
    fout "melding zonder losse sluitquote van een dubbele string — $UITVOER"
else
    ok "melding zonder losse sluitquote van een dubbele string — geen quote"
fi

# Doelen: een glob in de eerste component prompt, een letter ervoor niet.
for doel in '/*.json' '/*x' '/*/x' '/**' '/*/.*' '/?' '/[a]*' '/{a,b}' '//' '//*' '/*/*/*'; do
    tegen "D=\$(mktemp -d); rm -rf \"\$D\"$doel" "rm-doel"
done

for doel in '/.*rc' '/.*/x' '/x*' '/.x' '/x/*' '/.' '*' '/.*/*'; do
    door "D=\$(mktemp -d); rm -rf \"\$D\"$doel"
done

# --- ronde 4, gemeten ---

# Een variabele die Claude Code niet kent, `${...}`, `$$` of een speciale parameter ergens in het
# commando, ook na de rm: geen enkele waarde, en blind. In het rm-doel zelf telt ze niet.
for voor in 'echo "$X"' 'true "$X"' 'cd "$X"' 'echo a > "$X"/out.txt' 'X2="$X"' '[[ -d "$X" ]]' \
    'rm -f "$X"/a.txt' 'echo $?' 'echo "${M}"' 'echo "$$"' 'D=$(mktemp -d); echo "$D"'; do
    tegen "M=/tmp/m; $voor; rm -rf \"\$M\"/*" "rm-doel '\$M/*'"
done

tegen 'echo "$X"; M=/tmp/m; rm -rf "$M"/*' "rm-doel '\$M/*'"
tegen 'M=/tmp/m; rm -rf "$M"/*; echo "$X"' "rm-doel '\$M/*'"
tegen 'D=$(mktemp -d); W="$D/werk"; rm -rf "$W"/*' "rm-doel '\$W/*'"
tegen 'D="$X/sub"; rm -rf "$D"/*' "rm-doel '\$D/*'"
tegen 'D=$PWD/sub; rm -rf "$D"/*' "rm-doel '\$D/*'"
tegen 'D=${TMPDIR:-/tmp}/x; rm -rf "$D"/*' "rm-doel '\$D/*'"
tegen 'D="${X:?}/sub"; rm -rf "$D"/*' "rm-doel '\$D/*'"
tegen 'D=/tmp/d; D=$D/sub; rm -rf "$D"/*' "rm-doel '\$D/*'"
tegen 'D=/tmp/d; D+=$EXT; rm -rf "$D"/*' "rm-doel '\$D/*'"
tegen "echo \"\$Y\"; printf x 'a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "printf x 'a; rm -rf \"\$X\"/*' \"\$X\"" "Tekst die op een rm lijkt"
tegen "git -C \"\$X\" log --grep='opruimen; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
door 'M=/tmp/m; ls "$M"; rm -rf "$M"/*'
door 'M=/tmp/m; echo $M; rm -rf "$M"/*'
door 'M=/tmp/m; D="$M/sub"; rm -rf "$M"/*'
door 'M=/tmp/m; S=$M/x; rm -rf "$M"/*'
door 'M=/tmp/m; echo "$HOME"; rm -rf "$M"/*'
door 'M=/tmp/m; echo $((1+1)); rm -rf "$M"/*'
door 'M=/tmp/m; rm -rf "$X$M"/*'
door 'D=/tmp/d; D=/tmp/d; rm -rf "$D"/*'

# trap, bash -c, sh -c en xargs.
tegen "trap 'echo a; rm -rf \"\$X\"/*' EXIT" "rm-doel '\$X/*'"
tegen "D=\$(mktemp -d); trap 'rm -rf \"\$D\"/*' EXIT" "rm-doel '\$D/*'"
tegen "bash -c 'echo a; rm -rf \"\$X\"/*'" "rm-doel '\$X/*'"
tegen "sh -c 'rm -rf \"\$X\"/*'" "rm-doel '\$X/*'"
tegen "timeout 5 bash -c 'rm -rf \"\$X\"/*'" "rm-doel '\$X/*'"
tegen 'xargs rm -rf "$X"/* </dev/null' "rm-doel '\$X/*'"
tegen 'xargs -I{} rm -rf "$X"/*' "rm-doel '\$X/*'"
tegen 'xargs -I {} rm -rf "$X"/*' "rm-doel '\$X/*'"
tegen "bash -e -c 'rm -rf \"\$X\"/*'" "rm-doel '\$X/*'"
tegen 'while false; do M=/tmp/m; rm -rf "$M"/*; done' "als \$M leeg is"
tegen "M=/tmp/m; for i in a; do :; done; echo \"\$X\"; printf x 'a; rm -rf \"\$M\"/*'" "Tekst die op een rm lijkt"
door "trap 'rm -rf \"\$D\"' EXIT"
door "bash -c 'D=/tmp/d; rm -rf \"\$D\"/*'"

# `*` en `./*` als doel; `.*`, `./.*` en `*.json` niet.
tegen 'rm -rf ./*' "rm-doel './*'" "\${D:?}"
tegen 'rm -rf *' "rm-doel '*'"
tegen 'env rm -rf ./*' "rm-doel './*'"
door 'rm -rf .*'
door 'rm -rf ./.*'
door 'rm -f *.json'
door 'rm -rf "$X"/.*/'
door 'rm -rf /*'

# Met een functie: een rm in een subshell of substitutie ziet Claude Code wel, een $(...)-doel niet.
tegen 'f(){ :; }; (rm -rf "$X"/*)' "rm-doel '\$X/*'"
tegen 'f(){ :; }; x=$(rm -rf "$Y"/*)' "rm-doel '\$Y/*'"
door 'f(){ :; }; rm -rf "$(pwd)"/x'
door 'f() { rm -f "$(pwd)"; }'
door 'f(){ :; }; rm -rf "$X"'

draai 'f(){ :; }; rm -rf "$A"/* "$B"/*'
verwacht "met een functie: elk doel genoemd" 2 "rm-doel '\$A/*'" "rm-doel '\$B/*'"

# Een subshell binnen $(...): `;` en `|` daarin tellen voor de substitutie, `||` niet.
tegen 'M=/tmp/m; x=$( (echo a; echo b) ); rm -rf "$M"/*' "als \$M leeg is"
tegen 'M=/tmp/m; x=$( (echo a | cat) ); rm -rf "$M"/*' "als \$M leeg is"
tegen "x=\$( (echo a) | cat); printf x 'a; rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
door 'M=/tmp/m; x=$( (echo a || echo b) ); rm -rf "$M"/*'
door 'M=/tmp/m; x=$( ( (cd /tmp) ) ); rm -rf "$M"/*'
tegen 'M=/tmp/m; x=<(echo a); rm -rf "$M"/*' "als \$M leeg is"
tegen 'M=/tmp/m; x=`echo a; echo b`; rm -rf "$M"/*' "als \$M leeg is"
door 'M=/tmp/m; x=`echo a || true`; rm -rf "$M"/*'

# while en until maken niet blind; een tweede lus vergeet de blinde waarden niet.
door "until true; do :; done; printf x 'a; rm -rf \"\$X\"/*'"
door "for i in a; do :; done; M=/tmp/m; for j in b; do :; done; printf x 'a; rm -rf \"\$M\"/*'"

# Kleine vormen.
tegen 'my-fn() { :; }; (rm -rf "$M"/*)' "rm-doel"
tegen 'f( ) { :; }; (rm -rf "$M"/*)' "rm-doel"
tegen "f(){ :; }; printf x 'a; /bin/rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "f(){ :; }; printf x 'a; sudo -E -H rm -rf \"\$X\"/*'" "Tekst die op een rm lijkt"
tegen "f(){ :; }; printf x 'a; rm -rf \"\${X:-\$Y}\"/*'" "Tekst die op een rm lijkt"
door $'cat <<EOF\nEOFX\nrm -rf "$X"/*\nEOF'
tegen '/usr/bin/rm -rf "$X"/*' "rm-doel"

# shellcheck disable=SC2016 # de expansies horen letterlijk in het commando
groei='X=/ab;'
for _ in $(seq 1 30); do groei+=' Y=$X$X; X=$Y$Y;'; done
draai "$groei rm -rf \"\$X\"/*"
verwacht "exponentieel groeiende waarde: begrensd en binnen de tijd" 0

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

# De grens van 256 KiB: precies op de grens wordt nog gelezen, één teken erboven niet.
for lengte in 262144 262145; do
    printf 'rm -rf "$X"/*; %*s' $((lengte - 15)) '' >"$werkmap/grens.txt"
    STATUS=0
    UITVOER=$(jq -n --rawfile c "$werkmap/grens.txt" '{tool_input: {command: $c}}' | timeout 5 bash "$HOOK" 2>&1) || STATUS=$?

    if [[ "$lengte" -eq 262144 ]]; then
        verwacht "commando van precies 256 KiB wordt gelezen" 2
    else
        verwacht "commando van 256 KiB plus één teken wordt niet gelezen" 0
    fi
done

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
