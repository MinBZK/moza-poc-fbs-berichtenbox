#!/usr/bin/env bash
# PreToolUse-guard: laat een tekst pas naar GitHub gaan als de schrijver heeft gezien wat GitHub
# ermee doet — welke issues een vermelding krijgen, welke accounts een melding, wat er bij de
# merge sluit. Geen van die drie draait een latere bewerking terug. De toets zelf staat in
# .github/scripts/github-verwijzingen.sh.
#
# Geraakt, per deel van een samengesteld commando: gh issue/pr create|edit|comment|close|review|
# merge, gh api met een body-veld, en git commit (ook /usr/bin/git). Een body-bestand wordt
# gelezen. Bij een inline body (--body, -f body=, -m), een body van stdin, of een bestand dat
# hetzelfde commando zelf schrijft, wordt de hele commandotekst getoetst: dat geeft hooguit
# treffers te veel. Een commitbericht, ook de body van gh pr merge, is platte tekst.
#
# Een treffer kan bedoeld zijn: een kale #<n> naar een issue in dezelfde repo, of de sluitregel
# van een PR. Daarom weigert de hook een tekst één keer, met de lijst; precies dezelfde tekst
# daarna gaat door. In een PR-body telt een sluitregel met owner/repo niet mee, in een
# commitbericht wel: elke push en rebase zet hem opnieuw op het issue.
#
# Is de body niet te lezen (een pad met een variabele, $(cat …)), dan weigert hij ook één keer.
# Faalt de toets zelf of ontbreekt een hulpmiddel, dan weigert hij elke keer: dan zou er ongetoetst
# geschreven worden. Alleen zonder te bepalen repo (geen GitHub-remote) laat hij door.
#
# Uitzetten: start de sessie met FBS_HOOK_GITHUB_TEKST=0 (een prefix op het commando werkt niet).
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
TOETS="${FBS_HOOK_GITHUB_TEKST_TOETS:-$HIER/../../.github/scripts/github-verwijzingen.sh}"
STAAT="${FBS_HOOK_GITHUB_TEKST_STAAT:-${TMPDIR:-/tmp}/fbs-github-tekst-$(id -u)}"

# Zonder jq is het commando niet te lezen; net als main-push-blokkeren.sh laat de hook dan door.
commando=$(jq -r '.tool_input.command // empty' <<<"$invoer" 2>/dev/null) || exit 0
werkmap=$(jq -r '.cwd // empty' <<<"$invoer")
werkmap=${werkmap:-$PWD}

# Een commando-woord staat aan het begin, na een scheidingsteken of na witruimte, eventueel met een
# pad ervoor (/usr/bin/git).
begin='(^|[;&|(`[:space:]])([^[:space:];&|(`]*/)?'

if [[ -z "$commando" || ! "$commando" =~ ${begin}(gh|git)[[:space:]] ]]; then
    exit 0
fi

weiger() {
    echo "$1" >&2
    echo "Uitzetten: start de sessie met FBS_HOOK_GITHUB_TEKST=0." >&2
    exit 2
}

command -v perl >/dev/null || weiger "GitHub-teksttoets: perl ontbreekt, dus deze tekst is niet te toetsen."

if command -v sha256sum >/dev/null; then
    hash_cmd=(sha256sum)
elif command -v shasum >/dev/null; then
    hash_cmd=(shasum -a 256)
else
    weiger "GitHub-teksttoets: sha256sum en shasum ontbreken, dus een eerdere weigering is niet te herkennen."
fi

ontquote() {
    local w=$1
    w=${w#\"}
    w=${w%\"}
    w=${w#\'}
    w=${w%\'}
    echo "$w"
}

# volgende <optie…>: de waarde na het eerste woord van het segment dat een van de opties is
# (`--x waarde` of `--x=waarde`).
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

    url=$(git -C "$1" remote get-url origin 2>/dev/null) || return 1

    if [[ "$url" =~ github\.com[:/]([^/]+/[^/]+)$ ]]; then
        echo "${BASH_REMATCH[1]%.git}"
    else
        return 1
    fi
}

absoluut() {
    local pad=$1 basis=$2

    if [[ "$pad" == \~/* ]]; then
        pad="$HOME/${pad#\~/}"
    elif [[ "$pad" != /* ]]; then
        pad="$basis/$pad"
    fi

    echo "$pad"
}

# Per gevonden aanroep één toetsing: repo, platte tekst of niet, PR-body of niet, en de tekst.
# Een lege tekst met ONLEESBAAR betekent: de body bestaat, maar is niet te lezen.
T_REPO=()
T_COMMIT=()
T_PR=()
T_TEKST=()
ONLEESBAAR="(body niet te lezen)"

voeg_toe() {
    T_REPO+=("$1")
    T_COMMIT+=("$2")
    T_PR+=("$3")
    T_TEKST+=("$4")
}

# Als variabele, want in [[ =~ ]] zou \< of \> een woordgrens worden in plaats van een teken.
schrijft_naar='(>|tee[[:space:]]+(-a[[:space:]]+)?)[[:space:]]*["'"'"']?'
cat_van_bestand='[$][(](cat[[:space:]]+[^<[:space:]]|<)'
variabele_body='(--body|-b|-m|--message|body=)[=[:space:]]*["'"'"']?[$][A-Za-z_{]'

# body <bestand> <inline> <basis>: de te toetsen tekst, of ONLEESBAAR; leeg als er geen body is.
body() {
    local bestand=$1 inline=$2 basis=$3 pad

    if [[ "$bestand" == "-" ]]; then
        inline=true
        bestand=""
    fi

    if [[ -n "$bestand" ]]; then
        # Schrijft dit commando het bestand zelf, dan staat de nieuwe inhoud in de commandotekst
        # en is wat er nu op schijf staat oud of afwezig.
        if [[ "$commando" =~ $schrijft_naar"$bestand" ]]; then
            echo "$commando"
            return
        fi

        pad=$(absoluut "$bestand" "$basis")

        if [[ ! -f "$pad" || ! -r "$pad" ]]; then
            echo "$ONLEESBAAR"
        else
            cat "$pad"
        fi

        return
    fi

    if [[ "$inline" == true ]]; then
        # Een body uit $(cat bestand) of een variabele staat niet in de commandotekst; een heredoc wel.
        if [[ "$commando" =~ $cat_van_bestand || "$commando" =~ $variabele_body ]]; then
            echo "$ONLEESBAAR"
        else
            echo "$commando"
        fi
    fi
}

segment() {
    local seg=$1 repo="" bestand="" inline=false commit=false pr=false basis=$werkmap tekst pad veld i w

    read -ra woorden <<<"$seg"

    if [[ "$seg" =~ ${begin}gh[[:space:]]+((-R|--repo)[[:space:]]+[^[:space:]]+[[:space:]]+)?(issue|pr)[[:space:]]+(create|edit|comment|close|review|merge)([[:space:]]|$) ]]; then
        local soort=${BASH_REMATCH[5]} sub=${BASH_REMATCH[6]}

        repo=$(volgende --repo -R) || repo=${GH_REPO:-} || true
        [[ -n "$repo" ]] || repo=$(repo_van_remote "$werkmap") || repo=""
        bestand=$(volgende --body-file -F) || bestand=""

        if heeft --body -b '--body=*' --comment -c '--comment=*'; then
            inline=true
        fi

        [[ "$soort" == pr && ("$sub" == create || "$sub" == edit) ]] && pr=true
        # De body van een merge wordt het commitbericht op de default branch.
        [[ "$soort" == pr && "$sub" == merge ]] && commit=true
    elif [[ "$seg" =~ ${begin}gh[[:space:]]+api([[:space:]]|$) ]]; then
        for w in "${woorden[@]}"; do
            w=$(ontquote "$w")
            w=${w#/}

            if [[ "$w" =~ ^repos/([^/]+/[^/]+)/(issues|pulls)(/.*)?$ ]]; then
                repo=${BASH_REMATCH[1]}
                [[ "${BASH_REMATCH[2]}" == pulls && "${BASH_REMATCH[3]}" =~ ^/[0-9]+$ ]] && pr=true
                break
            fi
        done

        if [[ "$repo" == "{owner}/{repo}" ]]; then
            repo=$(repo_van_remote "$werkmap") || repo=""
        fi

        for ((i = 0; i < ${#woorden[@]}; i++)); do
            w=${woorden[$i]}
            veld=""

            case $w in
                -f | -F | --field | --raw-field)
                    veld=$(ontquote "${woorden[$((i + 1))]:-}")
                    ;;
                --field=* | --raw-field=*)
                    veld=$(ontquote "${w#*=}")
                    ;;
            esac

            if [[ "$veld" == body=@* && "$w" != -f && "$w" != --raw-field* ]]; then
                bestand=${veld#body=@}
            elif [[ "$veld" == body=* ]]; then
                inline=true
            fi
        done

        [[ -n "$bestand" || "$inline" == true ]] || return 0
    elif [[ "$seg" =~ ${begin}git[[:space:]]+((-C|-c)[[:space:]]+[^[:space:]]+[[:space:]]+|--[^[:space:]]+[[:space:]]+)*commit([[:space:]]|$) ]]; then
        commit=true
        pad=$(volgende -C) && basis=$(absoluut "$pad" "$werkmap")
        repo=$(repo_van_remote "$basis") || repo=""
        bestand=$(volgende -F --file) || bestand=""

        # Glob, geen regex: -m, -mtekst en gecombineerde vlaggen als -am.
        if heeft '-m*' '-[a-zA-Z]*m*' '--message*'; then
            inline=true
        fi
    else
        return 0
    fi

    [[ -n "$repo" ]] || return 0

    tekst=$(body "$bestand" "$inline" "$basis")
    [[ -n "$tekst" ]] || return 0

    voeg_toe "$repo" "$commit" "$pr" "$tekst"
}

# Splits op &&, ||, ;, | en regeleinden. Een regel uit een heredoc wordt zo ook een segment; dat
# levert hooguit een toetsing te veel, en de tekst zelf wordt via de commandotekst getoetst.
while IFS= read -r deel; do
    segment "$deel"
done < <(printf '%s\n' "$commando" | perl -pe 's/&&|\|\||[;|]/\n/g')

if [[ ${#T_TEKST[@]} -eq 0 ]]; then
    exit 0
fi

mkdir -p "$STAAT" 2>/dev/null
meldingen=""
nieuw=()

for ((i = 0; i < ${#T_TEKST[@]}; i++)); do
    repo=${T_REPO[$i]}
    tekst=${T_TEKST[$i]}
    modus=()
    [[ "${T_COMMIT[$i]}" == true ]] && modus=(--commit)

    if [[ "$tekst" == "$ONLEESBAAR" ]]; then
        lijst="De body is niet te lezen: een pad met een variabele, of \$(cat …). Gebruik --body-file,
-F body=@ of git commit -F met een letterlijk pad naar een bestaand bestand; dan toetst de hook de
inhoud. Een heredoc in het commando zelf kan ook."
        tekst=$commando
    else
        if [[ "${T_PR[$i]}" == true ]]; then
            tekst=$(printf '%s\n' "$tekst" |
                perl -ne 'print unless /^\s*(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?)\s*:?\s+(?:[\w.-]+\/[\w.-]+#\d+|https:\/\/github\.com\/[^\/\s]+\/[^\/\s]+\/issues\/\d+)\W*$/i')
        fi

        lijst=$(printf '%s\n' "$tekst" | bash "$TOETS" --repo "$repo" ${modus[@]+"${modus[@]}"} 2>&1)
        uitkomst=$?

        case $uitkomst in
            0) continue ;;
            1) ;;
            *) weiger "GitHub-teksttoets faalde (exit $uitkomst), dus deze tekst is niet getoetst:
$lijst" ;;
        esac
    fi

    sleutel=$(printf '%s\n%s\n%s\n%s\n' "$repo" "${T_COMMIT[$i]}" "${T_PR[$i]}" "$tekst" | "${hash_cmd[@]}" | cut -d' ' -f1)

    if [[ -z "$sleutel" ]]; then
        weiger "GitHub-teksttoets: de tekst is niet te hashen, dus een eerdere weigering is niet te herkennen."
    fi

    if [[ -e "$STAAT/$sleutel" ]]; then
        continue
    fi

    nieuw+=("$sleutel")
    meldingen+="$lijst"$'\n\n'
done

if [[ ${#nieuw[@]} -eq 0 ]]; then
    exit 0
fi

for sleutel in "${nieuw[@]}"; do
    touch "$STAAT/$sleutel" 2>/dev/null ||
        weiger "GitHub-teksttoets: $STAAT is niet schrijfbaar, dus een herhaling is niet te herkennen.
${meldingen}"
done

cat >&2 <<EOF
EENMALIG TEGENGEHOUDEN: GitHub doet met deze tekst iets dat een latere bewerking niet terugdraait.

${meldingen}Is elke regel bedoeld, voer dan precies hetzelfde commando opnieuw uit: dezelfde tekst gaat de
tweede keer door. Zo niet, pas de tekst aan:
  - een PR of issue in een andere repo: owner/repo#<n> of een volledige link;
  - een annotatie of ander @-woord: tussen backticks (in een commitbericht helemaal weglaten);
  - een sluitwoord dat niet mag sluiten: herformuleren, of Refs owner/repo#<n>.
Uitzetten: start de sessie met FBS_HOOK_GITHUB_TEKST=0.
EOF
exit 2
