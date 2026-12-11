#!/usr/bin/env bash
# PreToolUse-guard: laat een tekst pas naar GitHub gaan als de schrijver heeft gezien wat GitHub
# ermee doet — welke issues een vermelding krijgen, welke accounts een melding, wat er bij de
# merge sluit. Geen van die drie draait een latere bewerking terug. De toets zelf staat in
# .github/scripts/github-verwijzingen.sh.
#
# Geraakt: gh issue/pr create|edit|comment|close|review|merge, gh api met een body-veld, en
# git commit. Een body-bestand wordt gelezen (een commitbericht als platte tekst); bij een
# inline body (--body, -f body=, -m) wordt de hele commandotekst getoetst, wat hooguit een
# treffer te veel oplevert.
#
# Een treffer kan bedoeld zijn: een kale #<n> naar een issue in dezelfde repo, of de sluitregel
# van een PR. Daarom weigert de hook een tekst één keer, met de lijst; precies dezelfde tekst
# daarna gaat door. In een PR-body telt een sluitregel met owner/repo niet mee, in een
# commitbericht wel: elke push en rebase zet hem opnieuw op het issue.
#
# Faalt open: zonder te bepalen repo of leesbaar body-bestand blokkeert hij niet.
#
# Uitzetten voor één sessie: FBS_HOOK_GITHUB_TEKST=0
#
# Contract: hook-input is JSON op stdin, de boodschap gaat naar stderr en exitcode 2 blokkeert de
# tool-call. Een andere exitcode blokkeert NIET.

set -uo pipefail

# Eerst de invoer lezen: wie eerder stopt, laat de schrijvende kant op een gesloten pipe achter.
invoer=$(cat)

if [[ "${FBS_HOOK_GITHUB_TEKST:-1}" == "0" ]]; then
    exit 0
fi

HIER=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
TOETS="$HIER/../../.github/scripts/github-verwijzingen.sh"
STAAT="${FBS_HOOK_GITHUB_TEKST_STAAT:-${TMPDIR:-/tmp}/fbs-github-tekst-$(id -u)}"

commando=$(jq -r '.tool_input.command // empty' <<<"$invoer")
werkmap=$(jq -r '.cwd // empty' <<<"$invoer")
werkmap=${werkmap:-$PWD}

if [[ -z "$commando" ]]; then
    exit 0
fi

# Een commando-woord staat aan het begin, of na een scheidingsteken of `$(`.
begin='(^|[;&|(`[:space:]])'

soort=""

if [[ "$commando" =~ ${begin}gh[[:space:]]+((-R|--repo)[[:space:]]+[^[:space:]]+[[:space:]]+)?(issue|pr)[[:space:]]+(create|edit|comment|close|review|merge)([[:space:]]|$) ]]; then
    soort="gh-${BASH_REMATCH[4]}"
elif [[ "$commando" =~ ${begin}gh[[:space:]]+api([[:space:]]|$) && "$commando" == *body=* ]]; then
    soort="gh-api"
elif [[ "$commando" =~ ${begin}git[[:space:]]+(-C[[:space:]]+[^[:space:]]+[[:space:]]+|-c[[:space:]]+[^[:space:]]+[[:space:]]+|--no-pager[[:space:]]+)*commit([[:space:]]|$) ]]; then
    soort="git-commit"
else
    exit 0
fi

read -ra woorden <<<"$commando"

# ontquote <woord>: haalt één laag quotes weg van een bestandsnaam of repo.
ontquote() {
    local w=$1
    w=${w#\"}
    w=${w%\"}
    w=${w#\'}
    w=${w%\'}
    echo "$w"
}

# volgende <optie…>: de waarde na de eerste genoemde optie (`--x waarde` of `--x=waarde`).
volgende() {
    local i w optie

    for ((i = 0; i < ${#woorden[@]}; i++)); do
        w=${woorden[$i]}

        for optie in "$@"; do
            if [[ "$w" == "$optie" && $((i + 1)) -lt ${#woorden[@]} ]]; then
                ontquote "${woorden[$((i + 1))]}"
                return 0
            elif [[ "$optie" == --* && "$w" == "$optie="* ]]; then
                ontquote "${w#"$optie="}"
                return 0
            fi
        done
    done

    return 1
}

# heeft <patroon…>: staat er een woord dat op een van de patronen past?
heeft() {
    local w patroon

    for w in "${woorden[@]}"; do
        for patroon in "$@"; do
            # shellcheck disable=SC2053 # het patroon is bewust een glob
            if [[ "$w" == $patroon ]]; then
                return 0
            fi
        done
    done

    return 1
}

repo_van_remote() {
    local url

    url=$(git -C "$werkmap" remote get-url origin 2>/dev/null) || return 1

    if [[ "$url" =~ github\.com[:/]([^/]+/[^/]+)$ ]]; then
        echo "${BASH_REMATCH[1]%.git}"
    else
        return 1
    fi
}

lees_bestand() {
    local pad=$1

    if [[ "$pad" != /* ]]; then
        pad="$werkmap/$pad"
    fi

    [[ -f "$pad" && -r "$pad" ]] || return 1
    cat "$pad"
}

repo=""
bestand=""
inline=false
modus=()
pr_body=false

case $soort in
    gh-*)
        if [[ "$soort" != gh-api ]]; then
            repo=$(volgende --repo -R) || repo=$(repo_van_remote) || repo=""
            bestand=$(volgende --body-file -F) || bestand=""

            if heeft --body -b '--body=*' --comment -c '--comment=*'; then
                inline=true
            fi

            if [[ "$commando" =~ ${begin}gh[[:space:]]+(-R[[:space:]]+[^[:space:]]+[[:space:]]+|--repo[[:space:]]+[^[:space:]]+[[:space:]]+)?pr[[:space:]]+(create|edit)([[:space:]]|$) ]]; then
                pr_body=true
            fi
        else
            if [[ "$commando" =~ repos/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)/(issues|pulls) ]]; then
                repo=${BASH_REMATCH[1]}
                [[ "${BASH_REMATCH[2]}" == pulls && "$commando" != *pulls/*/comments* ]] && pr_body=true
            fi

            veld=$(volgende -F --field) || veld=""

            if [[ "$veld" == body=@* ]]; then
                bestand=${veld#body=@}
            elif heeft 'body=*'; then
                inline=true
            fi
        fi
        ;;
    git-commit)
        repo=$(repo_van_remote) || repo=""
        modus=(--commit)
        bestand=$(volgende -F --file) || bestand=""

        if heeft -m '--message' '--message=*' '-[a-zA-Z]*m'; then
            inline=true
        fi
        ;;
esac

if [[ -z "$repo" ]]; then
    exit 0
fi

if [[ "$bestand" == "-" ]]; then
    inline=true
    bestand=""
fi

if [[ -n "$bestand" ]]; then
    tekst=$(lees_bestand "$bestand") || exit 0
elif [[ "$inline" == true ]]; then
    tekst=$commando
else
    exit 0
fi

if [[ "$pr_body" == true ]]; then
    tekst=$(printf '%s\n' "$tekst" |
        perl -ne 'print unless /^\s*(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?)\s*:?\s+[\w.-]+\/[\w.-]+#\d+\s*$/i')
fi

lijst=$(printf '%s\n' "$tekst" | bash "$TOETS" --repo "$repo" "${modus[@]}")
uitkomst=$?

if [[ $uitkomst -ne 1 ]]; then
    exit 0
fi

# Dezelfde tekst voor dezelfde repo, en de schrijver heeft de lijst al gezien: dan is het bedoeld.
mkdir -p "$STAAT"
sleutel=$(printf '%s\n%s\n%s\n' "$repo" "${modus[*]}" "$tekst" | sha256sum | cut -d' ' -f1)

if [[ -e "$STAAT/$sleutel" ]]; then
    exit 0
fi

touch "$STAAT/$sleutel"

cat >&2 <<EOF
EENMALIG TEGENGEHOUDEN: GitHub doet met deze tekst iets dat een latere bewerking niet terugdraait.

$lijst

Is elke regel bedoeld, voer dan precies hetzelfde commando opnieuw uit: dezelfde tekst gaat de
tweede keer door. Zo niet, pas de tekst aan:
  - een PR of issue in een andere repo: owner/repo#<n> of een volledige link;
  - een annotatie of ander @-woord: tussen backticks (in een commitbericht helemaal weglaten);
  - een sluitwoord dat niet mag sluiten: herformuleren, of Refs owner/repo#<n>.
Uitzetten voor deze sessie: FBS_HOOK_GITHUB_TEKST=0
EOF
exit 2
