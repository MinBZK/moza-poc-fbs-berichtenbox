#!/usr/bin/env bash
# Unittests voor de hook .claude/hooks/bash-prompt-voorkomen.sh.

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

# draai <commando>: zet STATUS en UITVOER.
draai() {
    STATUS=0
    UITVOER=$(jq -n --arg c "$1" '{tool_name: "Bash", tool_input: {command: $c}}' | bash "$HOOK" 2>&1) || STATUS=$?
}

# verwacht <wat> <status> [tekst die in de uitvoer moet staan]...
verwacht() {
    local wat=$1 status=$2
    shift 2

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

# --- subshell binnen een command substitution ---

# De drie commando's die in december een subagent lieten hangen, ingekort.
draai 'D=$(mktemp -d /tmp/s/review/r2.XXXX 2>/dev/null || (mkdir -p /tmp/s/review && mktemp -d /tmp/s/review/r2.XXXX)); echo $D'
verwacht "subshell achter || in \$(...)" 2 "subshell binnen" "mktemp -d X/naam.XXXX"

draai 'set -e; D=$(mktemp -d /tmp/s/r4-XXXX 2>/dev/null || (mkdir -p /tmp/s && mktemp -d /tmp/s/r4-XXXX)); echo $D; cd $D; ls ~/.m2'
verwacht "subshell in \$(...) na set -e, met cd erachter" 2 "subshell binnen"

draai 'x=$( (cd /tmp && pwd) )'
verwacht "subshell als eerste in \$(...)" 2 "subshell binnen"

draai 'echo "$(ls || (cd /tmp; ls))"'
verwacht "subshell in \$(...) binnen dubbele quotes" 2 "subshell binnen"

draai 'x=`ls || (cd /tmp; ls)`'
verwacht "subshell in backticks" 2 "subshell binnen"

draai 'a=$(echo $(b || (c)))'
verwacht "subshell in geneste \$(...)" 2 "subshell binnen"

draai 'D=$(mktemp -d /tmp/a.XXXX || (mkdir -p /tmp/a && mktemp -d /tmp/a/x.XXXX)); E=$(ls || (pwd))'
verwacht "twee keer: elke bevinding één regel" 2 "D=\$(mktemp" "E=\$(ls"

# Wat moet doorgaan.
draai '(cd /tmp && ls)'
verwacht "losse subshell" 0

draai 'ls && (cd /tmp; make) || true'
verwacht "losse subshell achter &&" 0

draai 'mkdir -p /tmp/s && D=$(mktemp -d /tmp/s/r4-XXXX) && echo "$D"'
verwacht "de aanbevolen herschrijving" 0

draai 'n=$(( (3 + 4) * 2 )); echo $n'
verwacht "rekenkundige expansie met haakjes" 0

draai 'x=$( ((n > 1)) && echo groot )'
verwacht "rekenkundig commando in \$(...)" 0

draai 'a=(een twee); echo "${a[@]}"'
verwacht "array-toekenning" 0

draai 'x=$(f() { echo hoi; }; f)'
verwacht "functiedefinitie in \$(...)" 0

draai 'diff <(sort a) <(sort b)'
verwacht "process substitution" 0

draai 'x=$(echo "(geen subshell)")'
verwacht "haakjes tussen dubbele quotes in \$(...)" 0

draai "x=\$(echo '(ook geen)' || echo \\()"
verwacht "haakjes in enkele quotes en ge-escapet" 0

draai 'x=$(case a in a) echo een;; esac)'
verwacht "case-patroon in \$(...)" 0

draai 'python3 - <<'"'"'EOF'"'"'
x = "$(a || (b))"
print(f"{x}")
EOF
echo klaar'
verwacht "heredoc-inhoud telt niet" 0

draai 'x=$(cat <<EOF
$(a || (b))
EOF
)'
verwacht "heredoc binnen \$(...) telt niet" 0

draai 'ls # $(a || (b))'
verwacht "commentaar telt niet" 0

draai '[[ $x == @(a|b) ]] && echo ja'
verwacht "extglob" 0

# --- rm met een doel dat pas bij het uitvoeren vastligt ---

draai 'rm -rf "$DIR"/*'
verwacht "rm met onbewaakte variabele en glob" 2 "\$DIR is in dit commando niet toegekend" '"${DIR:?}"'

draai 'rm -rf "$TMPDIR/mnt"'
verwacht "rm met onbewaakte variabele vooraan" 2 "\$TMPDIR"

draai 'rm -f /tmp/x/$naam.txt'
verwacht "rm met onbewaakte variabele midden in het pad" 2 "\$naam"

draai 'D=$(pwd); rm -rf "$D"'
verwacht "rm op een waarde uit \$(...)" 2 "de waarde van D ligt pas bij het uitvoeren vast"

draai 'D=$(mktemp -d); rm -rf "${D:?}"'
verwacht "bewaken helpt niet bij een waarde uit \$(...)" 2 "de waarde van D"

draai 'rm -rf "$(pwd)"'
verwacht "rm met \$(...) in het doel" 2 "een \$(...) in het doel"

draai 'rm -rf `pwd`/x'
verwacht "rm met backticks in het doel" 2 "een \$(...) in het doel"

draai 'for f in *.tmp; do rm -f "$f"; done'
verwacht "rm op een lusvariabele" 2 "de waarde van f"

draai 'S=$(ls); M=$S/x; rm -rf "$M"'
verwacht "dynamisch werkt door via een toekenning" 2 "de waarde van M"

draai 'M=$HOME/x; rm -rf "$M"'
verwacht "onbewaakt werkt door via een toekenning" 2 "\$M is in dit commando niet toegekend"
draai 'echo ok && sudo rm -rf "$X"'
verwacht "rm achter && en sudo" 2 "\$X"

draai '/bin/rm -rf "$X"'
verwacht "rm met pad" 2 "\$X"

draai 'rmdir "$leeg"'
verwacht "rmdir" 2 "\$leeg"

draai 'rm -f "$1"'
verwacht "positionele parameter" 2 "de waarde van \$1"

draai 'rm -rf "$A" "$B" /tmp/vast'
verwacht "meerdere doelen: elk genoemd" 2 "\$A is" "\$B is"

draai 'opruimen() { rm -rf "$Y"; }; opruimen'
verwacht "rm in een functiebody" 2 "\$Y is in dit commando niet toegekend"

draai 'nieuw() { export STUB="$T/case$1"; rm -rf "$STUB"; }'
verwacht "toekenning in een functiebody telt mee" 2 "de waarde van STUB"

draai 'x=$(rm -rf "$Y")'
verwacht "rm binnen \$(...)" 2 "\$Y"

# Wat moet doorgaan.
draai 'M=/tmp/claude/mut; rm -rf $M; mkdir -p $M'
verwacht "rm op letterlijk toegekende variabele" 0

draai 'f () { M=/tmp/m; rm -rf "$M"; }; f'
verwacht "letterlijke toekenning in een functiebody, met spatie voor ()" 0

draai 'S=/tmp/s; M=$S/mut; rm -rf "$M"'
verwacht "letterlijk via een andere letterlijke variabele" 0

draai 'export W=/tmp/w && rm -rf "$W"/*'
verwacht "letterlijk via export" 0

draai 'rm -rf "${DIR:?}"/*'
verwacht "bewaakt met \${DIR:?}" 0

draai 'rm -rf "${DIR:?geen map}/x"'
verwacht "bewaakt met een melding" 0

draai 'rm -f "${X:-/tmp/standaard}"'
verwacht "met een niet-lege standaardwaarde" 0

draai 'rm -f /tmp/x.$$'
verwacht "proces-id in het doel" 0

draai 'rm -rf /tmp/vast/*'
verwacht "letterlijk pad met glob" 0

draai 'rm -- -raar'
verwacht "rm met -- en een letterlijk doel" 0

draai 'git rm "$f"'
verwacht "git rm" 0

draai 'podman rm -f "$cid"'
verwacht "podman rm" 0

draai 'echo "rm -rf $X"'
verwacht "rm als tekst in een string" 0

draai "sed -i 's/rm -rf \$X//' f.sh"
verwacht "rm in een sed-expressie" 0

draai "trap 'rm -rf \"\$D\"' EXIT"
verwacht "rm in een trap-string" 0

draai 'cat > s.sh <<EOF
rm -rf "$X"
EOF'
verwacht "rm in een heredoc" 0

draai 'rm -rf /tmp/x 2>/dev/null; ls >"$OUT"'
verwacht "omleiding achter rm telt niet als doel" 0

draai 'rm -f "$(printf x)" 2>/dev/null || true'
verwacht "\$(...) in rm-doel, ook met omleiding erachter" 2 "een \$(...) in het doel"

# --- invoer en uitzetten ---

draai 'ls -la'
verwacht "gewoon commando" 0

draai ''
verwacht "leeg commando" 0

STATUS=0
UITVOER=$(printf '%s' '{"tool_input": {"file_path": "/x"}}' | bash "$HOOK" 2>&1) || STATUS=$?
verwacht "geen command-veld" 0

STATUS=0
UITVOER=$(printf 'geen json' | bash "$HOOK" 2>&1) || STATUS=$?
verwacht "kapotte invoer" 0

STATUS=0
UITVOER=$(jq -n '{tool_input: {command: "rm -rf \"$X\""}}' | FBS_HOOK_BASH_PROMPT=0 bash "$HOOK" 2>&1) || STATUS=$?
verwacht "uitgezet met FBS_HOOK_BASH_PROMPT=0" 0

# Zonder jq of perl laat de guard alles door.
for ontbrekend in jq perl; do
    map="$werkmap/zonder-$ontbrekend"
    mkdir "$map"

    for gereedschap in bash cat jq perl; do
        if [[ "$gereedschap" != "$ontbrekend" ]]; then
            ln -s "$(command -v "$gereedschap")" "$map/$gereedschap"
        fi
    done

    json=$(jq -n '{tool_input: {command: "rm -rf \"$X\""}}')
    STATUS=0
    UITVOER=$(printf '%s' "$json" | PATH="$map" "$map/bash" "$HOOK" 2>&1) || STATUS=$?
    verwacht "zonder $ontbrekend: doorgelaten" 0
done

echo "ASSERTIES=$asserties"
exit "$mislukt"
