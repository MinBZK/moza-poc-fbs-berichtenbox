#!/usr/bin/env bash
# PreToolUse-guard: laat een tekst pas naar GitHub gaan als de schrijver heeft gezien wat GitHub
# ermee doet — welke issues een vermelding krijgen, welke accounts een melding, wat er bij de
# merge sluit. Geen van die drie draait een latere bewerking terug. De toets zelf staat in
# .github/scripts/github-verwijzingen.sh.
#
# Geraakt, per deel van een samengesteld commando (een `cd` ervoor telt mee voor relatieve paden):
#   gh issue/pr create|edit|comment|close|review|merge   body, en de titel van een PR
#   gh release create|edit                               release notes
#   gh api met een body-veld of --input                  body, en de titel van een PR
#   git commit (ook /usr/bin/git, git -C)                commitbericht
# Een PR-titel en de body van gh pr merge worden bij de squash een commitbericht op de default
# branch; die toetst de hook, net als een commitbericht, als platte tekst.
#
# Een body-bestand wordt gelezen. Bij een inline body, een body van stdin, of een bestand dat
# hetzelfde commando zelf schrijft, wordt de hele commandotekst getoetst: dat geeft hooguit
# treffers te veel. Niet herkend: gh api graphql (een mutatie met tekst) en issuetitels, waarvan
# niet vaststaat dat GitHub er iets mee doet.
#
# Een treffer kan bedoeld zijn: een kale #<n> naar een issue in dezelfde repo, of de sluitregel
# van een PR. Daarom weigert de hook een tekst één keer per sessie en per doel, met de lijst;
# precies dezelfde tekst daarna gaat door. In een PR-body telt een sluitwoord met owner/repo niet
# mee, in een commitbericht wel: elke push en rebase zet hem opnieuw op het issue.
#
# Is de body niet te lezen (een pad met een variabele, $(cat …)), dan weigert hij ook één keer.
# Faalt de toets, ontbreekt een hulpmiddel of is de staat niet schrijfbaar, dan weigert hij elke
# keer: anders zou er ongetoetst geschreven worden. Alleen zonder GitHub-remote laat hij door.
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

weiger() {
    echo "$1" >&2
    echo "Uitzetten: start de sessie met FBS_HOOK_GITHUB_TEKST=0." >&2
    exit 2
}

# Een commando-woord staat aan het begin, na een scheidingsteken of na witruimte, eventueel met een
# pad ervoor (/usr/bin/git).
begin='(^|[;&|(`[:space:]])([^[:space:];&|(`]*/)?'

if ! command -v jq >/dev/null; then
    # Zonder jq is het commando niet netjes te lezen; alleen wat op gh of git lijkt, houdt hij tegen.
    # In de ruwe JSON staat het commando tussen quotes, dus ook " telt als begin.
    if [[ "$invoer" =~ (^|[^[:alnum:]_.-])(gh|git)[[:space:]] ]]; then
        weiger "GitHub-teksttoets: jq ontbreekt, dus dit gh- of git-commando is niet te toetsen."
    fi

    exit 0
fi

commando=$(jq -r '.tool_input.command // empty' <<<"$invoer")
werkmap=$(jq -r '.cwd // empty' <<<"$invoer")
werkmap=${werkmap:-$PWD}
sessie=$(jq -r '.session_id // empty' <<<"$invoer")

if [[ -z "$commando" || ! "$commando" =~ ${begin}(gh|git)[[:space:]] ]]; then
    exit 0
fi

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
# (`--x waarde` of `--x=waarde`), zonder quotes. Een waarde met spaties: zie waarde().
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

# waarde <segment> <optie-regex>: de volledige, mogelijk gequote waarde na de optie.
waarde() {
    OPTIE=$2 perl -ne '
        if (/(?:^|\s)(?:$ENV{OPTIE})(?:=|\s+)(?:"((?:[^"\\]|\\.)*)"|'"'"'([^'"'"']*)'"'"'|(\S+))/) {
            print $1 // $2 // $3;
            exit;
        }' <<<"$1"
}

# veld_titel <segment>: de waarde van een title-veld van gh api, ook als het niet het eerste veld is.
veld_titel() {
    perl -ne '
        while (/(?:^|\s)(?:-f|-F|--field|--raw-field)(?:=|\s+)(?:"((?:[^"\\]|\\.)*)"|'"'"'([^'"'"']*)'"'"'|(\S+))/g) {
            my $v = $1 // $2 // $3;
            if ($v =~ /^title=(.*)/s) { print $1; exit; }
        }' <<<"$1"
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

# Per gevonden tekst één toetsing: repo, doel (wat er beschreven wordt), platte tekst of niet,
# PR-body of niet, en de tekst. ONLEESBAAR als tekst: de body bestaat, maar is niet te lezen.
T_REPO=()
T_DOEL=()
T_COMMIT=()
T_PR=()
T_TEKST=()
ONLEESBAAR="(body niet te lezen)"

voeg_toe() {
    T_REPO+=("$1")
    T_DOEL+=("$2")
    T_COMMIT+=("$3")
    T_PR+=("$4")
    T_TEKST+=("$5")
}

# Als variabele, want in [[ =~ ]] zou \< of \> een woordgrens worden in plaats van een teken.
schrijft_naar='(>|tee[[:space:]]+(-a[[:space:]]+)?)[[:space:]]*["'"'"']?'
cat_van_bestand='[$][(](cat[[:space:]]+[^<[:space:]]|<)'
variabele_body='(--body|-b|-m|--message|--notes|-n|body=)[=[:space:]]*["'"'"']?[$][A-Za-z_{]'

# body <bestand> <inline>: de te toetsen tekst, of ONLEESBAAR; leeg als er geen body is.
body() {
    local bestand=$1 inline=$2 pad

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

        pad=$(absoluut "$bestand" "$werkmap")

        if [[ ! -f "$pad" || ! -r "$pad" ]]; then
            echo "$ONLEESBAAR"
        else
            cat "$pad"
        fi

        return
    fi

    if [[ "$inline" == true ]]; then
        # Een body uit $(cat bestand) of een variabele staat niet in de commandotekst; een heredoc
        # wel. @me is in gh een eigen waarde voor jezelf, geen mention.
        if [[ "$commando" =~ $cat_van_bestand || "$commando" =~ $variabele_body ]]; then
            echo "$ONLEESBAAR"
        else
            printf '%s\n' "$commando" | perl -pe 's/(--assignee|--reviewer|--author|-a|-r)(=|\s+)\@me\b//g'
        fi
    fi
}

segment() {
    local seg=$1 repo="" doel bestand="" inline=false commit=false pr=false titel="" tekst pad veld i w
    local invoer_bestand=""
    # Eigen kopie: een git -C geldt alleen voor dit segment, een losse cd voor de rest.
    local werkmap=$werkmap

    read -ra woorden <<<"$seg"

    if [[ "$seg" =~ ${begin}gh[[:space:]]+((-R|--repo)[[:space:]]+[^[:space:]]+[[:space:]]+)?(issue|pr|release)[[:space:]]+(create|edit|comment|close|review|merge)([[:space:]]+([^-[:space:]][^[:space:]]*))? ]]; then
        local soort=${BASH_REMATCH[5]} sub=${BASH_REMATCH[6]}
        doel="$soort $sub ${BASH_REMATCH[8]:-nieuw}"

        repo=$(volgende --repo -R) || repo=""
        [[ -n "$repo" || ! "$seg" =~ (^|[[:space:]])GH_REPO=([^[:space:]]+) ]] || repo=$(ontquote "${BASH_REMATCH[2]}")
        [[ -n "$repo" ]] || repo=${GH_REPO:-}
        [[ -n "$repo" ]] || repo=$(repo_van_remote "$werkmap") || repo=""

        if [[ "$soort" == release ]]; then
            bestand=$(volgende --notes-file -F) || bestand=""
            heeft --notes -n '--notes=*' && inline=true
        else
            bestand=$(volgende --body-file -F) || bestand=""
            heeft --body -b '--body=*' --comment -c '--comment=*' && inline=true
        fi

        if [[ "$soort" == pr && ("$sub" == create || "$sub" == edit) ]]; then
            pr=true
            titel=$(waarde "$seg" '--title|-t')
        elif [[ "$soort" == pr && "$sub" == merge ]]; then
            commit=true
            titel=$(waarde "$seg" '--subject|-t')
        fi
    elif [[ "$seg" =~ ${begin}gh[[:space:]]+api([[:space:]]|$) ]]; then
        for w in "${woorden[@]}"; do
            w=$(ontquote "$w")
            w=${w#/}

            if [[ "$w" =~ ^repos/([^/]+/[^/]+)/(issues|pulls)(/.*)?$ ]]; then
                repo=${BASH_REMATCH[1]}
                doel=$w
                [[ "${BASH_REMATCH[2]}" == pulls && "${BASH_REMATCH[3]}" =~ ^(/[0-9]+)?$ ]] && pr=true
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

            # Met -f en --raw-field is @ letterlijke tekst, geen bestand.
            if [[ "$veld" == body=@* && "$w" != -f && "$w" != --raw-field* ]]; then
                bestand=${veld#body=@}
            elif [[ "$veld" == body=* ]]; then
                inline=true
            fi
        done

        [[ "$pr" == true ]] && titel=$(veld_titel "$seg")
        invoer_bestand=$(volgende --input) || invoer_bestand=""

        [[ -n "$bestand" || "$inline" == true || -n "$invoer_bestand" || -n "$titel" ]] || return 0
    elif [[ "$seg" =~ ${begin}git[[:space:]]+((-C|-c)[[:space:]]+[^[:space:]]+[[:space:]]+|--[^[:space:]]+[[:space:]]+)*commit([[:space:]]|$) ]]; then
        commit=true
        doel="commit"
        pad=$(volgende -C) && werkmap=$(absoluut "$pad" "$werkmap")
        repo=$(repo_van_remote "$werkmap") || repo=""
        bestand=$(volgende -F --file) || bestand=""

        # Glob, geen regex: -m, -mtekst en gecombineerde vlaggen als -am.
        heeft '-m*' '-[a-zA-Z]*m*' '--message*' && inline=true
    else
        return 0
    fi

    [[ -n "$repo" ]] || return 0

    if [[ -n "$titel" ]]; then
        voeg_toe "$repo" "$doel titel" true false "$titel"
    fi

    if [[ -n "$invoer_bestand" && "$invoer_bestand" != "-" ]]; then
        pad=$(absoluut "$invoer_bestand" "$werkmap")
        tekst=$(jq -r '.body // empty' "$pad" 2>/dev/null) || tekst=$ONLEESBAAR
        [[ -z "$tekst" ]] || voeg_toe "$repo" "$doel" false "$pr" "$tekst"
        titel=$(jq -r 'if .title then .title else empty end' "$pad" 2>/dev/null) || titel=""
        [[ "$pr" != true || -z "$titel" ]] || voeg_toe "$repo" "$doel titel" true false "$titel"
        return 0
    elif [[ "$invoer_bestand" == "-" ]]; then
        inline=true
    fi

    tekst=$(body "$bestand" "$inline")
    [[ -n "$tekst" ]] || return 0

    voeg_toe "$repo" "$doel" "$commit" "$pr" "$tekst"
}

# Splits op &&, ||, ;, | en regeleinden. Een regel uit een heredoc wordt zo ook een segment; dat
# levert hooguit een toetsing te veel, en de tekst zelf wordt via de commandotekst getoetst.
while IFS= read -r deel; do
    if [[ "$deel" =~ ^[[:space:]]*cd[[:space:]]+([^[:space:]]+)[[:space:]]*$ ]]; then
        werkmap=$(absoluut "$(ontquote "${BASH_REMATCH[1]}")" "$werkmap")
        continue
    fi

    segment "$deel"
done < <(printf '%s\n' "$commando" | perl -pe 's/&&|\|\||[;|]/\n/g')

if [[ ${#T_TEKST[@]} -eq 0 ]]; then
    exit 0
fi

mkdir -p "$STAAT" 2>/dev/null
# Een weigering geldt per sessie; oude staat hoeft niet te blijven liggen.
find "$STAAT" -type f -mtime +7 -delete 2>/dev/null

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
        # Een sluitwoord met owner/repo of een volledige issue-URL is in een PR-body bedoeld.
        if [[ "${T_PR[$i]}" == true ]]; then
            tekst=$(printf '%s\n' "$tekst" |
                perl -pe 's/\b(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?)\s*:?\s+(?:[\w.-]+\/[\w.-]+#\d+|https:\/\/github\.com\/[^\/\s]+\/[^\/\s]+\/issues\/\d+)//gi')
        fi

        lijst=$(printf '%s\n' "$tekst" | bash "$TOETS" --repo "$repo" ${modus[@]+"${modus[@]}"} 2>&1)
        uitkomst=$?

        case $uitkomst in
            0) continue ;;
            1) ;;
            *) weiger "GitHub-teksttoets faalde (exit $uitkomst), dus deze tekst is niet getoetst:
$lijst" ;;
        esac

        [[ "${T_DOEL[$i]}" != *" titel" ]] || lijst="In de titel (wordt bij de squash een commitbericht):
$lijst"
    fi

    sleutel=$(printf '%s\n' "$sessie" "$repo" "${T_DOEL[$i]}" "${T_COMMIT[$i]}" "${T_PR[$i]}" "$tekst" |
        "${hash_cmd[@]}" | cut -d' ' -f1)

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
