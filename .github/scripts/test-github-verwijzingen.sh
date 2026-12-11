#!/usr/bin/env bash
# Unittests voor github-verwijzingen.sh. Een `gh`-stub op het PATH beantwoordt de opvragingen,
# zodat de suite zonder netwerk en zonder token draait.

set -euo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
readonly HERE
readonly SCRIPT="$HERE/github-verwijzingen.sh"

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

# De stub kent issues 3 tot en met 499 en de accounts Inject en Mock; de rest geeft een 404, op
# dezelfde manier als gh: JSON op stdout, de melding op stderr. Met STUB_GH_FOUT=1 faalt elke
# opvraging zoals zonder geldig token.
mkdir "$werkmap/bin"
cat >"$werkmap/bin/gh" <<'STUB'
#!/usr/bin/env bash
pad=$2

if [[ "${STUB_GH_FOUT:-0}" == 1 ]]; then
    echo "gh: Bad credentials (HTTP 401)" >&2
    exit 1
fi

case $pad in
    repos/*/issues/*)
        n=${pad##*/}
        repo=${pad#repos/}
        repo=${repo%/issues/*}

        if ((n >= 3 && n < 500)); then
            echo "Titel $n in $repo [open]"
            exit 0
        fi
        ;;
    users/Inject | users/Mock)
        echo "${pad#users/} (User)"
        exit 0
        ;;
esac

echo '{"message":"Not Found","status":"404"}'
echo "gh: Not Found (HTTP 404)" >&2
exit 1
STUB
chmod +x "$werkmap/bin/gh"
export PATH="$werkmap/bin:$PATH"

# draai <tekst> [args…]: zet STATUS en UITVOER. Zonder args: --repo o/r.
draai() {
    local tekst=$1
    shift

    if [[ $# -eq 0 ]]; then
        set -- --repo o/r
    fi

    STATUS=0
    UITVOER=$(printf '%s\n' "$tekst" | bash "$SCRIPT" "$@" 2>&1) || STATUS=$?
}

# verwacht <wat> <status> [naald…]: elke naald moet in de uitvoer staan.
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

# niet <wat> <naald>: de naald mag niet in de uitvoer staan.
niet() {
    local wat=$1 naald=$2

    if [[ "$UITVOER" == *"$naald"* ]]; then
        fout "$wat — '$naald' staat onterecht in: $UITVOER"
    else
        ok "$wat"
    fi
}

# --- niets te melden ---

draai ""
verwacht "lege tekst" 0 "Geen kale verwijzingen"

draai "Gewone zin zonder verwijzing, met 303 los en een # alleen."
verwacht "tekst zonder verwijzing" 0 "Geen kale verwijzingen"

# --- kale verwijzingen ---

draai "Na het samenvoegen van #303 ontstaat er niet vanzelf een vaste versie."
verwacht "kale #303 midden in een zin" 1 "#303  Titel 303 in o/r [open]"

draai "#12 staat vooraan"
verwacht "verwijzing aan het begin van een regel" 1 "#12  Titel 12"

draai "Zie ook (#40), en #41."
verwacht "verwijzing tussen haakjes en voor een punt" 1 "#40  Titel 40" "#41  Titel 41"

draai "GH-7 en gh-8"
verwacht "GH-<n> in beide schrijfwijzen" 1 "#7  Titel 7" "#8  Titel 8"

draai "#5 en #5 en #6"
verwacht "duplicaat en meerdere" 1 "#5  Titel 5" "#6  Titel 6"

if [[ $(grep -c '^  #5 ' <<<"$UITVOER") -eq 1 ]]; then
    ok "een duplicaat staat één keer in de lijst"
else
    fout "een duplicaat staat niet precies één keer in de lijst: $UITVOER"
fi

draai "zie #303" --repo MinBZK/MijnOverheidZakelijk
verwacht "de opvraging gaat naar de opgegeven repo" 1 "Titel 303 in MinBZK/MijnOverheidZakelijk"

draai "zie #1"
verwacht "onbekend nummer" 1 "#1  (404: bestaat niet, of niet zichtbaar met dit token)"

# --- wat GitHub niet als verwijzing leest ---

draai "Zie MinBZK/moza-portaal#303 en moza-portaal#4."
verwacht "verwijzing met owner/repo" 0 "Geen kale verwijzingen"

draai 'Inline `#77` en `@Inject` in code.'
verwacht "inline code" 0 "Geen kale verwijzingen"

draai $'Tekst\n```kotlin\n#99 @Inject\n```\n~~~\n#98\n~~~\nna het blok'
verwacht "codeblok met backticks en tildes" 0 "Geen kale verwijzingen"

draai $'```\n#99\n```\nna het blok #303'
verwacht "verwijzing ná een gesloten codeblok telt weer" 1 "#303"
niet "verwijzing in het codeblok blijft weg" "#99"

draai "[moza-portaal PR #303](https://github.com/MinBZK/moza-portaal/pull/303)"
verwacht "verwijzing in linktekst" 0 "Geen kale verwijzingen"

draai "https://github.com/o/r/issues/8 en https://x.nl/#9"
verwacht "URL's" 0 "Geen kale verwijzingen"

draai "https://x.nl/p?a=b#5 en https://x.nl/p?u=@Inject"
verwacht "# en @ binnen een URL" 0 "Geen kale verwijzingen"

draai "a#5 &#35; ## x-#6 /#7 #12abc"
verwacht "vast aan een woord, entiteit of pad" 0 "Geen kale verwijzingen"

draai "<!-- @Inject #5 closes #6 -->"
verwacht "HTML-commentaar" 0 "Geen kale verwijzingen"

draai "<!-- a --> zie #5 <!-- b -->"
verwacht "verwijzing tussen twee HTML-commentaren op één regel" 1 "#5  Titel 5"

draai $'<!--\nmeerdere regels #5 @Inject\n-->\nna het commentaar'
verwacht "HTML-commentaar over meerdere regels" 0 "Geen kale verwijzingen"

draai $'```\n~~~\n#6\n```\nna het blok #5'
verwacht "andere fence binnen een codeblok sluit het blok niet" 1 "#5  Titel 5"
niet "verwijzing in dat codeblok blijft weg" "#6"

draai $'````\n```\n#6\n````\nna het blok #5'
verwacht "kortere fence binnen een langer codeblok sluit het blok niet" 1 "#5  Titel 5"
niet "verwijzing in dat langere codeblok blijft weg" "#6"

draai $'tekst\n```\n#5 zonder sluitende fence'
verwacht "niet gesloten codeblok telt mee: liever te veel dan te weinig" 1 "#5  Titel 5"

draai $'een `losse\n\n#5 na een lege regel` telt'
verwacht "inline code loopt niet over een lege regel" 1 "#5  Titel 5"

draai $'`over\n#5 twee regels` is code'
verwacht "inline code over regels heen telt mee: liever te veel gemeld" 1 "#5  Titel 5"

draai $'    ```\n#5 na een ingesprongen fence\n```'
verwacht "fence met vier spaties opent geen codeblok" 1 "#5  Titel 5"

draai $'```\ncode\n    ```\n#6 nog in het blok\n```\nna het blok'
verwacht "fence met vier spaties sluit geen codeblok" 0 "Geen kale verwijzingen"

draai "https://x.nl/p?a=1,#5 en https://x.nl/p?u=b@Inject"
verwacht "# en @ na een leesteken binnen een URL" 0 "Geen kale verwijzingen"

# --- mentions ---

draai "De bean krijgt @Inject en @Mock."
verwacht "annotaties die als account bestaan" 1 "@Inject  Inject (User)" "@Mock  Mock (User)"

draai "Met @QuarkusTest."
verwacht "mention zonder account" 1 "@QuarkusTest  (404: geen account)"

draai "Voor @MinBZK/lovelace."
verwacht "team-mention" 1 "@MinBZK/lovelace  team: elk lid krijgt een melding"
niet "een team wordt niet als account opgevraagd" "geen account"

draai "Mail jan@example.nl, a.b@c.nl of beheer@localhost."
verwacht "e-mailadres" 0 "Geen kale verwijzingen"

draai "(@Inject) en @Inject."
verwacht "mention tussen haakjes" 1 "@Inject  Inject (User)"

if [[ $(grep -c '^  @Inject ' <<<"$UITVOER") -eq 1 ]]; then
    ok "een dubbele mention staat één keer in de lijst"
else
    fout "een dubbele mention staat niet precies één keer in de lijst: $UITVOER"
fi

draai "Met @foo-, @bar_baz, @Inject.bean en @Mock."
verwacht "alleen de geldige mention blijft over" 1 "@Mock  Mock (User)"
niet "een gebruikersnaam eindigt niet op -" "@foo"
niet "een _ hoort niet bij een gebruikersnaam" "@bar"
niet "een woord na de punt maakt er geen mention van" "@Inject"

draai "Zie x.@Mock en a/@Inject."
verwacht "elk niet-woordteken vóór @ begint een mention" 1 "@Mock  Mock (User)" "@Inject  Inject (User)"

draai "Met @Mock. Klaar."
verwacht "mention aan het eind van een zin" 1 "@Mock  Mock (User)"

STUB_GH_FOUT=1 draai "@Retry en #303"
verwacht "mislukte opvraging is geen 404" 1 "@Retry  (niet op te vragen: gh: Bad credentials (HTTP 401))" \
    "#303  (niet op te vragen: gh: Bad credentials (HTTP 401))"
niet "mislukte opvraging leest niet als onschadelijk" "geen account"

# --- sluitwoorden ---

draai "Closes MinBZK/MijnOverheidZakelijk#12"
verwacht "sluitwoord met owner/repo" 1 "Closes MinBZK/MijnOverheidZakelijk#12"
niet "owner/repo-verwijzing is geen kale verwijzing" "Kale verwijzingen"

draai "fixes: #3"
verwacht "sluitwoord met dubbele punt" 1 "fixes: #3" "#3  Titel 3"

draai "Resolved https://github.com/o/r/issues/4"
verwacht "sluitwoord met URL" 1 "Resolved https://github.com/o/r/issues/4"

draai "fix: reviewronde 2, Fix de test"
verwacht "conventional-commit-voorvoegsel is geen sluitwoord" 0 "Geen kale verwijzingen"

draai 'Schrijf `Closes o/r#1` in de body.'
verwacht "sluitwoord in code" 0 "Geen kale verwijzingen"

draai $'Closes #5\nen nog eens Closes #5'
verwacht "dubbel sluitwoord" 1 "Closes #5"

if [[ $(grep -c '^  Closes #5$' <<<"$UITVOER") -eq 1 ]]; then
    ok "een dubbel sluitwoord staat één keer in de lijst"
else
    fout "een dubbel sluitwoord staat niet precies één keer in de lijst: $UITVOER"
fi

draai "Closes GH-5 en Fixes:#6"
verwacht "sluitwoord met GH-<n> en zonder spatie na de dubbele punt" 1 "Closes GH-5" "Fixes:#6"

draai "Refs MinBZK/MijnOverheidZakelijk#12"
verwacht "Refs is geen sluitwoord" 0 "Geen kale verwijzingen"

# --- commitberichten zijn platte tekst ---

draai 'Commit: `Closes #7` en `@Inject`' --repo o/r --commit
verwacht "--commit leest ook tussen backticks" 1 "Closes #7" "#7  Titel 7" "@Inject  Inject (User)"

draai $'```\n#8\n```' --repo o/r --commit
verwacht "--commit kent geen codeblok" 1 "#8  Titel 8"

draai "fix: reviewronde 3, kern" --repo o/r --commit
verwacht "--commit zonder verwijzing" 0 "Geen kale verwijzingen"

# --- aanroep ---

draai "zie #303" --repo
verwacht "--repo zonder waarde" 2 "gebruik:"

draai "zie #303" "$werkmap/niet-er"
verwacht "zonder --repo" 2 "gebruik:"

draai "zie #303" --repo "geen-slash"
verwacht "repo zonder owner" 2 "gebruik:"

draai "zie #303" --repo o/r --onbekend
verwacht "onbekende optie" 2 "gebruik:"

draai "zie #303" --repo o/r a b
verwacht "twee bestanden" 2 "gebruik:"

draai "" --repo o/r "$werkmap/niet-er"
verwacht "onleesbaar bestand" 2 "geen leesbaar bestand"

draai "" --repo o/r "$werkmap"
verwacht "map als bestand" 2 "geen leesbaar bestand"

printf 'Na #303\n' >"$werkmap/body.md"
draai "genegeerd, het bestand wint" --repo o/r "$werkmap/body.md"
verwacht "bestand als argument" 1 "#303  Titel 303"

echo "ASSERTIES=$asserties"
exit "$mislukt"
