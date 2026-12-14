#!/usr/bin/env bash
# Unittests voor .claude/skills/nieuw-issue/template-velden.py: de skill bouwt de body van elk
# issue uit wat dit script over het template zegt, dus een weggevallen veld of een verkeerde
# verplicht/optioneel-markering levert stil een verkeerd issue op. Een `gh`-stub levert het
# template zoals de contents-API dat doet.

set -euo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO_ROOT=$(cd "$HERE/../.." && pwd)
readonly HERE REPO_ROOT
readonly SCRIPT="$REPO_ROOT/.claude/skills/nieuw-issue/template-velden.py"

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

# draai [args…]: zet STATUS en UITVOER (stdout en stderr samen).
draai() {
    STATUS=0
    UITVOER=$(python3 "$SCRIPT" "$@" 2>&1) || STATUS=$?
}

verwacht() {
    local wat=$1 status=$2
    shift 2

    if [[ "$STATUS" -ne "$status" ]]; then
        fout "$wat — exit $STATUS, verwacht $status. Uitvoer: $UITVOER"
        return
    fi

    local naald

    for naald in "$@"; do
        if [[ "$UITVOER" != *"$naald"* ]]; then
            fout "$wat — '$naald' ontbreekt in: $UITVOER"
            return
        fi
    done

    ok "$wat"
}

niet() {
    local wat=$1 naald=$2

    if [[ "$UITVOER" == *"$naald"* ]]; then
        fout "$wat — '$naald' staat onterecht in: $UITVOER"
    else
        ok "$wat"
    fi
}

cat >"$werkmap/vol.yml" <<'YAML'
name: "Proef"
title: "[Proef] "
labels: ["Story"]
body:
  - type: markdown
    attributes:
      value: "Uitleg die geen veld is"
  - type: textarea
    id: waarom
    attributes:
      label: Waarom
      description: |
        Eerste regel
        Tweede regel
    validations:
      required: true
  - type: input
    id: zonder_label
    attributes:
      description: Alleen een id
  - type: dropdown
    id: rol
    attributes:
      label: Rol
      options: [Ondernemer, Anders]
    validations:
      required: false
  - type: checkboxes
    id: akkoord
    attributes:
      label: Akkoord
      options:
        - label: Ik ga akkoord
    validations:
      required: true
YAML

if ! python3 -c 'import yaml' 2>/dev/null; then
    fout "PyYAML ontbreekt; zonder PyYAML toetst deze suite alleen de terugval"
fi

draai "$werkmap/vol.yml"
verwacht "volledig template" 0 "Template: Proef" "### Waarom" "### zonder_label" "### Rol" "### Akkoord"
niet "markdown is geen veld" "Uitleg die geen veld is"

volgorde=$(grep '^### ' <<<"$UITVOER" | tr '\n' '|')

if [[ "$volgorde" == "### Waarom|### zonder_label|### Rol|### Akkoord|" ]]; then
    ok "velden in de volgorde van het template"
else
    fout "volgorde klopt niet: $volgorde"
fi

verwacht "required: true is verplicht" 0 $'### Waarom\n    verplicht, textarea'
verwacht "zonder validations is optioneel" 0 $'### zonder_label\n    optioneel, input'
verwacht "required: false is optioneel" 0 $'### Rol\n    optioneel, dropdown'
verwacht "beschrijving over meerdere regels" 0 $'    Eerste regel\n    Tweede regel'
verwacht "opties als tekst en als label" 0 "    - Ondernemer" "    - Ik ga akkoord"
niet "titel van het template komt niet in de uitvoer" "[Proef]"

cat >"$werkmap/leeg-attributen.yml" <<'YAML'
body:
  - type: textarea
    id: kaal
    attributes:
    validations:
YAML

draai "$werkmap/leeg-attributen.yml"
verwacht "attributes en validations zonder waarde" 0 $'### kaal\n    optioneel, textarea'
niet "geen traceback" "Traceback"

cat >"$werkmap/alleen-markdown.yml" <<'YAML'
name: "Leeg"
body:
  - type: markdown
    attributes:
      value: "Alleen uitleg"
YAML

draai "$werkmap/alleen-markdown.yml"
verwacht "template zonder invulvelden" 1 "geen invulvelden"

: >"$werkmap/leeg.yml"
draai "$werkmap/leeg.yml"
verwacht "leeg bestand" 1 "geen issue-formulier"

printf -- '- een\n- lijst\n' >"$werkmap/lijst.yml"
draai "$werkmap/lijst.yml"
verwacht "YAML die geen formulier is" 1 "geen issue-formulier"

printf 'body: [\n' >"$werkmap/kapot.yml"
draai "$werkmap/kapot.yml"
verwacht "ongeldige YAML" 1 "geen geldige YAML"
niet "ongeldige YAML zonder traceback" "Traceback"

draai "$werkmap/bestaat-niet.yml"
verwacht "bestand bestaat niet" 1 "template-velden:"

draai a b
verwacht "twee argumenten" 2 "gebruik:"

# --- ophalen met gh ---

mkdir "$werkmap/bin"
cat >"$werkmap/bin/gh" <<'STUB'
#!/usr/bin/env bash
if [[ -n "${STUB_GH_FOUT:-}" ]]; then
    echo "$STUB_GH_FOUT" >&2
    exit 1
fi

[[ "$2" == repos/MinBZK/MijnOverheidZakelijk/contents/.github/ISSUE_TEMPLATE/story-task-template.yml ]] || exit 9
printf '{"content": "%s"}' "$(base64 <"$STUB_GH_TEMPLATE" | tr -d '\n')"
STUB
chmod +x "$werkmap/bin/gh"

PATH="$werkmap/bin:$PATH" STUB_GH_TEMPLATE="$werkmap/vol.yml" draai
verwacht "template opgehaald van main" 0 "Template: Proef" "### Akkoord"

PATH="$werkmap/bin:$PATH" STUB_GH_FOUT="gh: Not Found (HTTP 404)" draai
verwacht "gh-fout toont de melding van gh" 1 "niet op te halen: gh: Not Found (HTTP 404)"
niet "gh-fout zonder traceback" "Traceback"

# --- zonder PyYAML ---

mkdir "$werkmap/geen-yaml"
printf 'raise ImportError("PyYAML ontbreekt in deze test")\n' >"$werkmap/geen-yaml/yaml.py"
PYTHONPATH="$werkmap/geen-yaml" draai "$werkmap/vol.yml"
verwacht "zonder PyYAML het template zelf" 0 "PyYAML ontbreekt; het template zelf:" "label: Waarom"

echo "ASSERTIES=$asserties"
exit "$mislukt"
