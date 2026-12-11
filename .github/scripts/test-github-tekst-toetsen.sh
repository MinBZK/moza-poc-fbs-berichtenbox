#!/usr/bin/env bash
# Unittests voor de hook .claude/hooks/github-tekst-toetsen.sh. Een `gh`-stub beantwoordt de
# opvragingen van github-verwijzingen.sh; een wegwerprepo levert de origin-remote.

set -euo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO_ROOT=$(cd "$HERE/../.." && pwd)
readonly HERE REPO_ROOT
readonly HOOK="$REPO_ROOT/.claude/hooks/github-tekst-toetsen.sh"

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

mkdir "$werkmap/bin"
cat >"$werkmap/bin/gh" <<'STUB'
#!/usr/bin/env bash
pad=$2

case $pad in
    repos/*/issues/*)
        n=${pad##*/}
        repo=${pad#repos/}
        repo=${repo%/issues/*}
        echo "Titel $n in $repo [open]"
        exit 0
        ;;
    users/Inject)
        echo "Inject (User)"
        exit 0
        ;;
esac

echo '{"message":"Not Found"}'
echo "gh: Not Found (HTTP 404)" >&2
exit 1
STUB
chmod +x "$werkmap/bin/gh"
export PATH="$werkmap/bin:$PATH"

# Een repo met origin op GitHub, en een map zonder repo.
git init -q "$werkmap/repo"
git -C "$werkmap/repo" remote add origin git@github.com:MinBZK/moza-poc-fbs-berichtenbox.git
mkdir "$werkmap/geen-repo"

# draai <commando> [werkmap]: zet STATUS en UITVOER. Elke aanroep heeft een eigen staat, tenzij
# STAAT_HOUDEN=1: dan telt een eerdere weigering mee.
teller=0

draai() {
    local commando=$1 map=${2:-$werkmap/repo}

    if [[ "${STAAT_HOUDEN:-0}" != 1 ]]; then
        teller=$((teller + 1))
    fi

    STATUS=0
    UITVOER=$(jq -n --arg c "$commando" --arg d "$map" '{tool_input: {command: $c}, cwd: $d}' |
        FBS_HOOK_GITHUB_TEKST_STAAT="${STAAT_PAD:-$werkmap/staat-$teller}" bash "$HOOK" 2>&1) || STATUS=$?
}

verwacht() {
    local wat=$1 status=$2
    shift 2

    if [[ "$STATUS" -ne "$status" ]]; then
        fout "$wat — exit $STATUS, verwacht $status. Uitvoer: $UITVOER"
        return
    fi

    # Doorlaten is stil; uitvoer bij exit 0 betekent dat er onderweg iets misging.
    if [[ "$status" -eq 0 && -n "$UITVOER" ]]; then
        fout "$wat — exit 0, maar met uitvoer: $UITVOER"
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

body() {
    printf '%s\n' "$2" >"$werkmap/repo/$1"
}

# --- buiten bereik ---

draai "ls -la"
verwacht "ander commando" 0

draai "echo gh issue view 5"
verwacht "gh issue zonder schrijvend subcommando" 0

draai "gh api repos/o/r/issues/5"
verwacht "gh api zonder body" 0

draai "git log --format=%B"
verwacht "git zonder commit" 0

body schoon.md "Gewone tekst."
draai "gh issue create --repo MinBZK/MijnOverheidZakelijk --body-file schoon.md"
verwacht "tekst zonder treffers" 0

body fout.md "Na #303 verder."
FBS_HOOK_GITHUB_TEKST=0 draai "gh issue create --repo o/r --body-file fout.md"
verwacht "uitgezet met FBS_HOOK_GITHUB_TEKST=0" 0

# --- gh issue/pr met body-bestand ---

draai "gh issue create --repo MinBZK/MijnOverheidZakelijk --title x --body-file fout.md --label Taak"
verwacht "kale verwijzing in body-bestand" 2 "EENMALIG TEGENGEHOUDEN" "#303  Titel 303 in MinBZK/MijnOverheidZakelijk"

STAAT_HOUDEN=1 draai "gh issue create --repo MinBZK/MijnOverheidZakelijk --title x --body-file fout.md --label Taak"
verwacht "dezelfde tekst een tweede keer gaat door" 0

body fout.md "Na #304 verder."
STAAT_HOUDEN=1 draai "gh issue create --repo MinBZK/MijnOverheidZakelijk --title x --body-file fout.md --label Taak"
verwacht "een gewijzigde tekst wordt opnieuw getoetst" 2 "#304"

body fout.md "Na #303 verder."
STAAT_HOUDEN=1 draai "gh issue create --repo o/r --body-file fout.md"
verwacht "dezelfde tekst naar een andere repo wordt opnieuw getoetst" 2 "#303  Titel 303 in o/r"

draai "gh issue comment 5 -R o/r -F fout.md"
verwacht "-R en -F als korte opties" 2 "#303  Titel 303 in o/r"

draai "gh issue edit 5 --repo=o/r --body-file=fout.md"
verwacht "opties met =" 2 "#303  Titel 303 in o/r"

draai "gh issue comment 5 --repo o/r --body-file \"$werkmap/repo/fout.md\"" "$werkmap/geen-repo"
verwacht "absoluut, gequoot pad buiten de werkmap" 2 "#303"

draai "cd x && gh pr comment 7 --body-file fout.md"
verwacht "zonder --repo: de repo van origin" 2 "#303  Titel 303 in MinBZK/moza-poc-fbs-berichtenbox"

draai "gh pr comment 7 --body-file fout.md" "$werkmap/geen-repo"
verwacht "zonder --repo en zonder repo: faalt open" 0

draai "gh issue create --repo o/r --body-file bestaat-niet.md"
verwacht "onleesbaar body-bestand: eenmalig tegengehouden" 2 "De body is niet te lezen"

# --- sluitregel in een PR-body ---

body pr.md $'## Samenvatting\n\nCloses MinBZK/MijnOverheidZakelijk#12'
draai "gh pr create --draft --base main --title t --body-file pr.md"
verwacht "sluitregel met owner/repo in een PR-body telt niet" 0

body pr.md $'Closes MinBZK/MijnOverheidZakelijk#12\n\nZie #303.'
draai "gh pr create --draft --body-file pr.md"
verwacht "andere treffers in een PR-body tellen wel" 2 "#303"

body pr.md $'Fixes #12'
draai "gh pr edit 5 --body-file pr.md"
verwacht "sluitregel met kale verwijzing in een PR-body telt" 2 "Fixes #12"

body pr.md $'Closes MinBZK/MijnOverheidZakelijk#12'
draai "gh issue comment 5 --repo o/r --body-file pr.md"
verwacht "sluitregel buiten een PR-body telt" 2 "Closes MinBZK/MijnOverheidZakelijk#12"

body pr.md $'Closes o/r#12'
draai "gh api -X PATCH repos/MinBZK/moza-poc-fbs-berichtenbox/pulls/5 -F body=@pr.md"
verwacht "sluitregel in een PR-body via gh api telt niet" 0

draai "gh api repos/o/r/pulls/5/comments -F body=@pr.md"
verwacht "een reviewcomment via gh api is geen PR-body" 2 "Closes o/r#12"

# --- inline bodies ---

draai "gh issue comment 5 --repo o/r --body 'zie #303'"
verwacht "inline --body" 2 "#303  Titel 303 in o/r"

draai "gh pr review 5 -b 'met @Inject'"
verwacht "inline -b met mention" 2 "@Inject  Inject (User)"

draai "gh issue close 5 --repo o/r --comment 'dubbel met #303'"
verwacht "gh issue close --comment" 2 "#303"

draai "gh pr merge 5 --body 'Closes #9'"
verwacht "gh pr merge --body" 2 "Closes #9"

draai "gh pr create --body-file - <<'EOF'
zie #303
EOF"
verwacht "body-file van stdin: de commandotekst telt" 2 "#303"

draai "gh api repos/o/r/issues/5/comments -f body='zie #303'"
verwacht "inline body-veld via gh api" 2 "#303  Titel 303 in o/r"

draai "gh api graphql -f body='zie #303'"
verwacht "gh api zonder repo-pad: faalt open" 0

# --- git commit ---

body commit.txt 'fix: de toets van `#303` verbeterd'
draai "git commit -F commit.txt"
verwacht "commitbericht uit bestand is platte tekst" 2 "#303  Titel 303 in MinBZK/moza-poc-fbs-berichtenbox"

draai "git add -A && git -C . commit -q --file=commit.txt"
verwacht "git -C en --file= achter &&" 2 "#303"

draai "git commit -m \"\$(cat <<'EOF'
feat: iets

Closes MinBZK/MijnOverheidZakelijk#12
EOF
)\""
verwacht "heredoc-bericht; sluitregel in een commit telt wel" 2 "Closes MinBZK/MijnOverheidZakelijk#12"

draai "git commit -am 'fix: met @Inject'"
verwacht "gecombineerde -am" 2 "@Inject"

draai "git commit -m 'fix: reviewronde 2, kern'"
verwacht "commitbericht zonder treffers" 0

draai "git commit --amend --no-edit"
verwacht "commit zonder bericht" 0

draai "git commit -m 'fix: #303'" "$werkmap/geen-repo"
verwacht "commit buiten een GitHub-repo: faalt open" 0

# --- samengestelde commando's en paden ---

draai "/usr/bin/git commit -m 'fix: #303'"
verwacht "git met pad ervoor" 2 "#303"

draai "git commit -F schoon.md && gh pr create --draft --body-file fout.md"
verwacht "keten: de PR-body na een schone commit wordt gelezen" 2 "#303"

body commit.txt "fix: #305"
draai "git commit -F commit.txt && gh issue comment 5 --repo o/r --body-file fout.md"
verwacht "keten: beide teksten in één melding" 2 "#305  Titel 305 in MinBZK/moza-poc-fbs-berichtenbox" "#303  Titel 303 in o/r"

mkdir -p "$werkmap/repo/sub"
printf 'fix: #306\n' >"$werkmap/repo/sub/bericht.txt"
draai "git -C sub commit -F bericht.txt"
verwacht "git -C: het bestand ligt naast de opgegeven map" 2 "#306"

draai "gh api -X PATCH repos/o/r/issues/5 -F title=t -F body=@fout.md"
verwacht "gh api: body als tweede veld" 2 "#303  Titel 303 in o/r"

draai "gh api repos/o/r/issues/5/comments --field body=@fout.md"
verwacht "gh api: --field body=@ leest het bestand" 2 "#303  Titel 303 in o/r"

draai "gh api repos/o/r/issues/5/comments -f body=@fout.md"
verwacht "gh api: -f body=@ is letterlijke tekst, geen bestand" 0

draai "gh api repos/o/r/issues/5/comments -f 'body=zie #303'"
verwacht "gh api: gequoot inline body-veld" 2 "#303"

draai "gh api 'repos/{owner}/{repo}/issues/5/comments' -F body=@fout.md"
verwacht "gh api: {owner}/{repo} wordt de repo van origin" 2 "#303  Titel 303 in MinBZK/moza-poc-fbs-berichtenbox"

# --- body die het commando zelf schrijft of die niet te lezen is ---

draai "cat > nieuw.md <<'EOF'
zie #303
EOF
gh pr create --draft --body-file nieuw.md"
verwacht "body-bestand dat hetzelfde commando schrijft" 2 "#303"

draai "cat > schoon.md <<'EOF'
zie #307
EOF
gh issue create --repo o/r --body-file schoon.md"
verwacht "bestaand bestand dat het commando overschrijft: de nieuwe inhoud telt" 2 "#307"

draai 'gh issue comment 5 --repo o/r --body-file "$tmp/b.md"'
verwacht "pad met een variabele" 2 "De body is niet te lezen"

STAAT_HOUDEN=1 draai 'gh issue comment 5 --repo o/r --body-file "$tmp/b.md"'
verwacht "pad met een variabele: tweede keer door" 0

draai 'gh pr comment 5 --body "$(cat fout.md)"'
verwacht "body uit cat van een bestand" 2 "De body is niet te lezen"

draai 'git commit -m "$BERICHT"'
verwacht "commitbericht uit een variabele" 2 "De body is niet te lezen"

# --- platte tekst en sluitregels ---

draai 'gh pr merge 5 --squash --body "zie `#303`"'
verwacht "body van gh pr merge is een commitbericht: backticks tellen" 2 "#303"

body pr.md $'Closes https://github.com/MinBZK/MijnOverheidZakelijk/issues/12.\nFixes MinBZK/MijnOverheidZakelijk#13'
draai "gh pr create --draft --body-file pr.md"
verwacht "sluitregels met URL, punt en meerdere regels in een PR-body tellen niet" 0

# --- de toets of de staat faalt: elke keer tegenhouden ---

printf '#!/usr/bin/env bash\necho kapot >&2\nexit 3\n' >"$werkmap/kapotte-toets.sh"
FBS_HOOK_GITHUB_TEKST_TOETS="$werkmap/kapotte-toets.sh" draai "gh issue create --repo o/r --body-file schoon.md"
verwacht "toets faalt" 2 "faalde (exit 3)" "kapot"

STAAT_HOUDEN=1 FBS_HOOK_GITHUB_TEKST_TOETS="$werkmap/kapotte-toets.sh" draai "gh issue create --repo o/r --body-file schoon.md"
verwacht "toets faalt: ook de tweede keer" 2 "faalde (exit 3)"

touch "$werkmap/staat-is-een-bestand"
STAAT_PAD="$werkmap/staat-is-een-bestand" draai "gh issue create --repo o/r --body-file fout.md"
verwacht "staat niet schrijfbaar" 2 "niet schrijfbaar"

STAAT_PAD="$werkmap/staat-is-een-bestand" draai "gh issue create --repo o/r --body-file fout.md"
verwacht "staat niet schrijfbaar: ook de tweede keer" 2 "niet schrijfbaar"

echo "ASSERTIES=$asserties"
exit "$mislukt"
