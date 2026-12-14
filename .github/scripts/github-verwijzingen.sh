#!/usr/bin/env bash
# Toont wat GitHub met een tekst gaat doen zodra hij als issue, PR-body, comment of commitbericht
# geplaatst wordt: welke issues een vermelding krijgen, welke accounts een melding, en wat er bij
# een merge sluit. Geen van die drie draait een latere bewerking terug, dus lees de lijst vóór het
# plaatsen. De Claude-hook .claude/hooks/github-tekst-toetsen.sh draait dit script vóór de gh- en
# git-commit-aanroepen die hij herkent; het oordeel of een treffer bedoeld is, blijft bij de
# schrijver.
#
#   kale verwijzing  #<n> of GH-<n> wijst altijd naar de repo waarin de tekst staat, ook als de
#                    schrijver een PR in een andere repo bedoelde.
#   mention          @<naam> meldt dat account, ook als het een Kotlin-annotatie is (@Inject, @Mock
#                    en @Retry bestaan als account); @<org>/<team> meldt elk lid.
#   sluitwoord       closes/fixes/resolves + verwijzing sluit dat issue bij de merge naar de
#                    default branch, in een PR-body of commitbericht.
#
# Markdown (issue, PR-body, comment): code, HTML-commentaar en linktekst slaat GitHub over, dus dit
# script ook. Een commitbericht is platte tekst; daar telt ook wat tussen backticks staat (--commit).
# URL's tellen nooit als kale verwijzing. Een verwijzing mét owner/repo is altijd bedoeld en wordt
# alleen genoemd als er een sluitwoord voor staat.
#
# Gebruik: github-verwijzingen.sh --repo <owner/repo> [--commit] [bestand]   (zonder bestand: stdin)
#   --repo    de repo waarin de tekst komt te staan; daar wijst een kale #<n> naartoe.
#   --commit  de tekst is een commitbericht, geen markdown.
# Exit: 0 niets gevonden, 1 lijst getoond (lees hem), 2 verkeerd aangeroepen, 3 interne fout.

set -euo pipefail
trap 'echo "interne fout op regel $LINENO" >&2; exit 3' ERR

gebruik() {
    echo "gebruik: $0 --repo <owner/repo> [--commit] [bestand]" >&2
    exit 2
}

repo=""
bestand=""
commit=0

while [[ $# -gt 0 ]]; do
    case $1 in
        --repo)
            [[ $# -ge 2 ]] || gebruik
            repo=$2
            shift 2
            ;;
        --commit)
            commit=1
            shift
            ;;
        -*) gebruik ;;
        *)
            [[ -z "$bestand" ]] || gebruik
            bestand=$1
            shift
            ;;
    esac
done

[[ "$repo" =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$ ]] || gebruik

if [[ -n "$bestand" && ! (-f "$bestand" && -r "$bestand") ]]; then
    echo "geen leesbaar bestand: $bestand" >&2
    exit 2
fi

tekst=$(cat "${bestand:-/dev/stdin}")

# Een codeblok sluit alleen met dezelfde fence waarmee hij opende, ingesprongen met hooguit drie
# spaties; een ~~~ binnen een ```-blok is inhoud. Inline code telt alleen binnen één regel. Een
# niet gesloten blok, inline code over regels heen en code die alleen ingesprongen is, blijven
# staan: liever te veel gemeld dan een treffer weggeslikt.
if [[ $commit -eq 1 ]]; then
    leesbaar=$tekst
else
    # shellcheck disable=SC2016 # de backticks in de perl-expressie zijn markdown, geen expansie
    leesbaar=$(printf '%s\n' "$tekst" | perl -0pe '
        s/^ {0,3}(`{3,}|~{3,})[^\n]*\n.*?^ {0,3}\1[ \t]*$//gms;
        s/<!--.*?-->//gs;
        s/`[^`\n]*`//g;
        s/\[[^\]]*\]\([^)]*\)//g;
    ')
fi

zonder_urls=$(printf '%s\n' "$leesbaar" | perl -pe 's#https?://[^\s)>]+##g')

# Het teken vóór # of @ bepaalt of GitHub er een verwijzing in leest: vast aan een woord, pad of
# HTML-entiteit (a#5, &#35;) is # gewone tekst, vast aan een woord (jan@x.nl) ook @. Een
# gebruikersnaam eindigt niet op een streepje en loopt niet door in een _ of een woord na een punt.
kaal=$(
    printf '%s\n' "$zonder_urls" |
        perl -ne 'print "$1\n" while /(?<![\w\/&.#@-])(?:#|gh-)(\d+)(?!\w)/gi' |
        sort -un
)

mentions=$(
    printf '%s\n' "$zonder_urls" |
        perl -ne 'print "$1\n" while /(?<!\w)@([a-z0-9]+(?:-[a-z0-9]+)*(?:\/[\w-]+)?)(?=\.+(?:[^\w]|$)|[^\w.-]|$)/gi' |
        sort -u
)

sluitend=$(
    printf '%s\n' "$leesbaar" |
        perl -ne 'print "$1\n" while /\b((?:close[sd]?|fix(?:e[sd])?|resolve[sd]?)(?:\s*:\s*|\s+)(?:[\w.-]+\/[\w.-]+#\d+|#\d+|gh-\d+|https:\/\/github\.com\/[^\/\s]+\/[^\/\s]+\/(?:issues|pull)\/\d+))/gi' |
        sort -u
)

tijdslimiet=()
command -v timeout >/dev/null && tijdslimiet=(timeout 10)

# opvragen <api-pad> <jq> <bij-404>: een 404 is een antwoord, elke andere fout (geen token, rate
# limit, geen gh) niet — anders leest een mislukte opvraging als "onschadelijk".
opvragen() {
    local uitvoer

    # Een hook die verloopt blokkeert niet; daarom een grens per opvraging, waar timeout bestaat.
    if uitvoer=$(${tijdslimiet[@]+"${tijdslimiet[@]}"} gh api "$1" --jq "$2" 2>&1); then
        echo "$uitvoer"
    elif [[ "$uitvoer" == *"HTTP 404"* ]]; then
        echo "$3"
    else
        echo "(niet op te vragen: $(tail -1 <<<"$uitvoer"))"
    fi
}

if [[ -z "$kaal$mentions$sluitend" ]]; then
    echo "Geen kale verwijzingen, mentions of sluitwoorden."
    exit 0
fi

if [[ -n "$kaal" ]]; then
    echo "Kale verwijzingen; elk wordt een vermelding op dit issue of deze PR in $repo:"

    while read -r n; do
        echo "  #$n  $(opvragen "repos/$repo/issues/$n" \
            '"\(.title) [\(.state)\(if .pull_request then ", PR" else "" end)]"' \
            "(404: bestaat niet, of niet zichtbaar met dit token)")"
    done <<<"$kaal"
fi

if [[ -n "$mentions" ]]; then
    echo "Mentions; elk account krijgt een melding:"

    while read -r naam; do
        if [[ "$naam" == */* ]]; then
            echo "  @$naam  team: elk lid krijgt een melding"
        else
            echo "  @$naam  $(opvragen "users/$naam" '"\(.login) (\(.type))"' "(404: geen account)")"
        fi
    done <<<"$mentions"
fi

if [[ -n "$sluitend" ]]; then
    echo "Sluitwoorden; in een PR-body of commitbericht sluit dit het issue bij de merge:"

    while read -r zin; do
        echo "  $zin"
    done <<<"$sluitend"
fi

exit 1
