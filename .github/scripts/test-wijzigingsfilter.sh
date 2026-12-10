#!/usr/bin/env bash
# Fixture-tests voor de wijzigingsdetectie die de hele CI-keten aanstuurt. Een stille fout is hier
# duur in beide richtingen: te ruim kost per PR twee testruns, detekt, vier images en drie
# previews, te streng laat ongetoetste code door als 'skipped' (= succes voor branch protection).
#
# Geen netwerk: `gh` wordt in de main-tests door een shellfunctie geschaduwd, zodat ook het
# ophaal- en fail-safe-pad uitgeoefend wordt.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$HERE/../.." && pwd)"
# shellcheck source=wijzigingsfilter.sh
source "$HERE/wijzigingsfilter.sh"

fails=0
geslaagd=0
ok()   { geslaagd=$((geslaagd + 1)); echo "OK: $1"; }
fout() { echo "FAIL: $1" >&2; fails=$((fails + 1)); }

vergelijk() {
  local omschrijving=$1 gekregen=$2 verwachting=$3

  if [ "$gekregen" = "$verwachting" ]; then
    ok "$omschrijving"
  else
    fout "$omschrijving
  verwacht: $(tr '\n' ' ' <<<"$verwachting")
  gekregen: $(tr '\n' ' ' <<<"$gekregen")"
  fi
}

# Draait `classificeer` op een bestandenlijst en vergelijkt de vier uitkomsten met de verwachting.
# $1 = omschrijving, $2 = bestanden (nieuwe regels), $3 = verwachte uitkomsten (nieuwe regels),
# $4 = optioneel 'true' voor een bot-PR.
verwacht() {
  local omschrijving=$1 bestanden=$2 verwachting=$3 bot=${4:-false}
  local uitkomst

  uitkomst=$(classificeer "$bestanden" "$bot" 2>/dev/null)

  vergelijk "$omschrijving" "$uitkomst" "$verwachting"

  # Invariant over élke fixture, niet één losse test: `demo-only` scopet de tests naar de
  # demo-modules terwijl `deploy` previews van de twee services uitrolt. Samen betekent dat een
  # uitrol van code die in díe run niet getest is, en de uitrolpoort ziet alleen een geslaagde
  # test-check — dus niets wordt rood.
  if grep -q 'demo-only=true' <<<"$uitkomst" && grep -q 'deploy=true' <<<"$uitkomst"; then
    fout "$omschrijving levert demo-only=true én deploy=true — previews op een halve testrun"
  fi
}

# Draait `main` met een gestubde `gh`, zodat het ophaal-, fail-safe- en event-pad meetellen.
# $1 = omschrijving, $2 = definitie van de gh-stub, $3 = EVENT, $4 = PR_AUTHOR_TYPE, $5 = verwacht,
# $6 = optioneel PR_DRAFT.
verwacht_main() {
  local omschrijving=$1 stub=$2 event=$3 auteur=$4 verwachting=$5 draft=${6:-}

  local gekregen
  gekregen=$(eval "$stub"; EVENT="$event" PR_AUTHOR_TYPE="$auteur" PR_DRAFT="$draft" REPO=o/r PR=1 main 2>/dev/null)
  vergelijk "$omschrijving" "$gekregen" "$verwachting"
}

ALLES_UIT='run=false
deploy=false
demo-only=true
fuzz=false'

ALLES_AAN='run=true
deploy=true
demo-only=false
fuzz=true'

GEEN_PREVIEW='run=true
deploy=false
demo-only=false
fuzz=false'

# Een Maven-module onder demo/ die buiten DEMO_BUITEN_UITROLPOORT valt: uitrol-relevant, want hij kan
# een eigen image voeden. `demo-only` valt daarmee terug op false — een preview rolt de services
# uit, en die horen in diezelfde run getest te zijn. Geen fuzz-ronde: de fuzz-doelen staan alleen
# in libraries/ en services/.
DEMO_MET_IMAGE='run=true
deploy=true
demo-only=false
fuzz=false'

# Een demo-onderdeel dat geen image voedt: geen uitrol, en de test-job scopet naar de demo-modules.
DEMO_STACK='run=true
deploy=false
demo-only=true
fuzz=false'

# --- documentatie en repo-meta ------------------------------------------------------------------
# `demo-only=true` bij een docs-only PR is geen tegenstrijdigheid: de test-job is dan al via
# `run=false` uitgeschakeld, dus de scope-uitkomst wordt niet gebruikt.
verwacht "documentatie alleen" 'docs/ontwikkelen.md
README.md' "$ALLES_UIT"

verwacht "CLAUDE.md plus .gitignore — de combinatie die de hele keten aftrapte" 'CLAUDE.md
.gitignore' "$ALLES_UIT"

verwacht "losse repo-meta-bestanden" '.editorconfig
LICENSE
apis.json
.github/dependabot.yml
.github/ISSUE_TEMPLATE/bug-report.yml
.claude/settings.json' "$ALLES_UIT"

verwacht "een bump van de ADR-linter" 'tools/adr-lint/package.json
tools/adr-lint/package-lock.json' "$ALLES_UIT"

verwacht "de Helm-chart" 'charts/fbs-dienst/values.yaml
charts/policy/fbs.rego
charts/controleer.sh' "$ALLES_UIT"

# Documentatie ín een module trok voorheen wél een fuzz-ronde: de allowlist keek niet naar de
# code-uitkomst. Vier uitkomsten die elkaar tegenspreken maken het filter onvoorspelbaar.
verwacht "documentatie binnen een module kost geen fuzz-ronde" 'services/berichtenmagazijn/README.md' "$ALLES_UIT"

# --- ankering en grenswaarden -------------------------------------------------------------------
# De meta-namen zijn op ^…$ verankerd, dus een gelijknamig bestand in een submap telt als code.
# Voor `\.md$` geldt dat bewust niet: documentatie mag overal staan.
verwacht "een bronbestand met een meta-naam in een submap" 'services/berichtenmagazijn/src/main/resources/LICENSE' "$ALLES_AAN"

verwacht "een docs-map bínnen een module is gewoon code" 'services/berichtenmagazijn/docs/hulp.sh' "$ALLES_AAN"

verwacht "een workflow met .yaml-extensie valt buiten de toets-lijst" '.github/workflows/test.yaml' 'run=true
deploy=true
demo-only=false
fuzz=false'

# De uitsluitingen zijn op `^` verankerd. Zonder deze drie overleeft een ontankerde variant de
# suite, en dat is de dure kant: `demo/` ergens in een pad zou de tests wegscopen, `bruno/` de
# preview, en een bronbestand met een meta-naam de code-checks.
verwacht "een 'demo'-map bínnen een module scopet de tests niet weg" 'services/berichtenuitvraag/src/test/resources/demo/payload.json' "$ALLES_AAN"

# Isoleert het `^`-anker van BUITEN_DEMO: op een uitrol-relevant pad zou de invariant demo-only
# tóch op false zetten en zou de fixture ook zonder anker slagen.
verwacht "een 'demo'-map in een niet-uitrol-relevant pad scopet de tests niet weg" \
  'bruno/berichtenmagazijn/demo/ophalen.bru' 'run=true
deploy=false
demo-only=false
fuzz=false'

verwacht "een 'bruno'-map bínnen een module blijft uitrol-relevant" 'services/berichtenmagazijn/src/test/bruno/Contract.kt' "$ALLES_AAN"

verwacht "een bronbestand met een meta-naam in de bestandsnaam is code" 'services/berichtenmagazijn/src/main/kotlin/GitignoreParser.kt' "$ALLES_AAN"

# Het enige niet-markdown-bestand onder docs/; zonder deze fixture overleeft het weghalen van
# `^docs/` de suite, en koopt een wijziging aan het C4-model de volledige keten.
verwacht "het C4-model onder docs/ is geen code" 'docs/architecture/workspace.dsl' "$ALLES_UIT"

verwacht "een resource met een meta-naam binnen een module" 'services/berichtenmagazijn/src/main/resources/apis.json' "$ALLES_AAN"

verwacht "een 'tools/adr-lint'-map bínnen een module is gewoon code" 'services/berichtenmagazijn/tools/adr-lint/lint.sh' "$ALLES_AAN"

verwacht "een 'charts'-map bínnen een module is gewoon code" 'services/berichtenmagazijn/src/main/resources/charts/x.json' "$ALLES_AAN"

verwacht "een fixture met .md middenin de naam is geen documentatie" 'services/berichtenuitvraag/src/test/resources/voorbeeld.md.json' "$ALLES_AAN"

verwacht "een .claude-map binnen een module" 'services/berichtenmagazijn/.claude/hook.kt' "$ALLES_AAN"

# --- code -----------------------------------------------------------------------------------
verwacht "productiecode" 'services/berichtenmagazijn/src/main/kotlin/Bericht.kt' "$ALLES_AAN"

verwacht "documentatie naast code — code wint" 'README.md
libraries/fbs-common/src/main/kotlin/Problem.kt' "$ALLES_AAN"

verwacht "volgorde doet er niet toe — code eerst" 'libraries/fbs-common/src/main/kotlin/Problem.kt
README.md' "$ALLES_AAN"

verwacht "hetzelfde bestand dubbel" 'README.md
README.md' "$ALLES_UIT"

# --- wel toetsen, niet uitrollen ------------------------------------------------------------
verwacht "de Bruno-collectie" 'bruno/berichtenmagazijn/ophalen.bru' "$GEEN_PREVIEW"

verwacht "de dashboards en alertregels — wel toetsen, niet uitrollen" 'beheer/dashboards/berichtenmagazijn.json
beheer/meldingen/stelselregister.yml' "$GEEN_PREVIEW"

verwacht "een 'beheer'-map bínnen een module blijft uitrol-relevant" 'services/berichtenmagazijn/src/main/kotlin/beheer/X.kt' "$ALLES_AAN"

verwacht "de CI-scripts zelf" '.github/scripts/wijzigingsfilter.sh' "$GEEN_PREVIEW"

verwacht "de fuzz-configuratie — wel toetsen en fuzzen, niet uitrollen" '.clusterfuzzlite/build.sh' 'run=true
deploy=false
demo-only=false
fuzz=true'

# Uit de lijst zelf gegenereerd: één handmatig gekozen voorbeeld liet vijf van de namen ongedekt,
# waardoor ze zonder rode test uit het patroon konden verdwijnen.
while IFS= read -r w; do
  verwacht "workflow $w kost geen uitrol" ".github/workflows/$w.yml" "$GEEN_PREVIEW"
done <<<"${GEEN_PREVIEW_WORKFLOWS//|/$'\n'}"

# deploy.yml bepaalt de uitrol zelf: juist daar is een preview het bewijs dat de wijziging klopt.
verwacht "deploy.yml zelf" '.github/workflows/deploy.yml' 'run=true
deploy=true
demo-only=false
fuzz=false'

# --- test-scope -------------------------------------------------------------------------------
# De console is een component van `test` en valt daarom NIET meer onder DEMO_BUITEN_UITROLPOORT:
# uitsluitend-demo blijft het, maar de uitrol-invariant trekt de test-scope alsnog open, want wat
# uitgerold wordt hoort volledig getest te zijn.
verwacht "uitsluitend demo-console" 'demo/demo-console/src/main/kotlin/Console.kt' "$DEMO_MET_IMAGE"

# Dezelfde eis vanaf de resources-kant. Het pad terugzetten in DEMO_BUITEN_UITROLPOORT laat elke
# consolewijziging weer buiten de uitrol vallen, waarna de preview een console van een oudere tag
# draait terwijl de check groen meldt — een stille regressie, dus een assertie en geen afspraak.
verwacht "een gewijzigde consolepagina koopt ook een uitrol" \
  'demo/demo-console/src/main/resources/META-INF/resources/index.html' "$DEMO_MET_IMAGE"

verwacht "demo-console plus een andere module — volledige build" 'demo/demo-console/src/main/kotlin/Console.kt
services/berichtenuitvraag/src/main/kotlin/Uitvraag.kt' "$ALLES_AAN"

# De kern van de padprecieze uitsluiting: een demo-module die een eigen image kan voeden moet zijn
# build en preview houden. Een kale `^demo/`-uitsluiting zou hem stil overslaan — een overgeslagen
# job telt als succes voor branch protection.
verwacht "demo-module met een eigen image kost wél een uitrol" \
  'demo/magazijn-simulator/src/main/kotlin/Simulator.kt' "$DEMO_MET_IMAGE"

verwacht "de demo-stack" 'demo/environment/federatie/federatie.sh' "$DEMO_STACK"

# Het derde alternatief van DEMO_BUITEN_UITROLPOORT (`^demo/[^/]*\.sh$`) dekt de scripts die de
# demo-stack aansturen. Zonder deze fixture kon het compleet verdwijnen zonder dat er iets rood werd.
verwacht "een shellscript direct onder demo/" 'demo/smoke.sh' "$DEMO_STACK"

# De modus-keuze van de lokale opstellingen: zonder dit alternatief kost elke wijziging eraan twee
# jib-builds en drie previews, terwijl geen image hem leest.
verwacht "de gedeelde modus-keuze onder demo/lib/" 'demo/lib/podman-modus.sh' "$DEMO_STACK"

# Prometheus en Grafana van de demo-stack: alleen compose leest die configuratie, geen image.
verwacht "de beheer-configuratie van de demo-stack" 'demo/beheer/prometheus.yml' "$DEMO_STACK"
# De compose-overlays van de lokale stack: geen uitrol leest ze, en ze tellen voor de testscope als
# demo. compose.yaml zelf wel, want daar staat de pin van de berichtenbox op ZAD; het anker op
# `compose\.(podman|portaal)` houdt hem erbuiten. Het `^`-anker houdt een gelijknamig bestand in een
# module erbuiten: dat zou anders zijn build en uitrol stil verliezen.
verwacht "een podman-overlay van de lokale stack" 'compose.podman-hostnet.yaml' "$DEMO_STACK"
verwacht "een portaal-overlay van de lokale stack" 'compose.portaal-versie.yaml' "$DEMO_STACK"
verwacht "een overlay-naam in een module houdt zijn uitrol" 'services/berichtenmagazijn/compose.podman.yaml' "$ALLES_AAN"
verwacht "compose.yaml houdt zijn uitrol" 'compose.yaml' 'run=true
deploy=true
demo-only=false
fuzz=false'

# En de tegenhanger: het generatiescript schrijft de ondernemer-stubs die in het
# fbs-demo-profiel-image gebakken worden, dus het valt júist niet onder de uitsluiting. Terugzetten
# van het py-alternatief laat een gewijzigde fan-out zonder preview door — de check meldt dan groen
# over een stub van een oudere tag.
verwacht "de magazijn-generator voedt een image en kost wél een uitrol" \
  'demo/genereer-magazijnen.py' "$DEMO_MET_IMAGE"

# `[^/]*` steekt geen slash over en de extensielijst is kort: allebei bewust, zodat onbekende
# demo-paden aan de bouwende kant vallen in plaats van stil overgeslagen te worden.
verwacht "een script in een submap onder demo/ houdt zijn uitrol" 'demo/scripts/smoke.sh' "$DEMO_MET_IMAGE"

verwacht "een ander bestand direct onder demo/ houdt zijn uitrol" 'demo/compose.yaml' "$DEMO_MET_IMAGE"

# Het `$`-anker van de extensielijst: zonder dat anker zou een backup- of afgeleid bestand de
# uitsluiting binnenglippen en zijn build verliezen.
verwacht "een afgeleid bestand met .sh in de naam houdt zijn uitrol" 'demo/smoke.sh.bak' "$DEMO_MET_IMAGE"

# De prefix-buur aan de environment-kant; hetzelfde anker-argument als bij demo-console.
verwacht "prefix-buur van environment valt niet in de uitrol-uitsluiting" \
  'demo/environment-simulator/Stack.kt' "$DEMO_MET_IMAGE"

# De `^`-ankers: dezelfde mapnamen dieper in een pad zijn gewone code en horen de volle keten te
# kopen. Een fixture op een uitrol-relevant pad zou dit niet aantonen — die valt al door de
# invariant terug op demo-only=false.
verwacht "een 'demo/demo-console'-pad bínnen een module is gewone code" \
  'services/berichtenuitvraag/src/test/resources/demo/demo-console/fixture.json' "$ALLES_AAN"

# De pom van een demo-module: wél code en test-scope demo, maar geen fuzz-ronde — de fuzz-doelen
# staan alleen in libraries/ en services/. Zonder het `^`-anker op `pom\.xml` in FUZZ_RELEVANT
# koopt elke bump op een demo-pom een volledige ronde.
verwacht "de pom van een demo-module koopt geen fuzz-ronde" 'demo/demo-console/pom.xml' "$DEMO_MET_IMAGE"

# --- bot-PR ----------------------------------------------------------------------------------
verwacht "bot-PR met code — toetsen ja, uitrollen nee" 'pom.xml' 'run=true
deploy=false
demo-only=false
fuzz=true' true

verwacht "bot-PR met alleen documentatie" 'README.md' "$ALLES_UIT" true

# Zonder deze regel blijft de default van het tweede argument ongetest: elke andere aanroep geeft
# hem expliciet mee.
vergelijk "classificeer zonder bot-argument gedraagt zich als mens-PR" \
  "$(classificeer 'pom.xml' 2>/dev/null)" "$ALLES_AAN"

# --- fail-safe: lege lijst ---------------------------------------------------------------------
verwacht "lege bestandenlijst — niets vastgesteld, dus alles draait" '' "$ALLES_AAN"

verwacht "lege bestandenlijst op een bot-PR — wel toetsen, niet uitrollen" '' 'run=true
deploy=false
demo-only=false
fuzz=true' true

# --- fail-safe: grep-fout ----------------------------------------------------------------------
# Een ongeldige ERE dwingt grep naar exit 2. Dat is de enige reden dat grep_fail_safe bestaat, en
# de tak bleef ongetest. In een `if`-conditie, anders breekt de van het script geërfde `set -e`
# de test af in plaats van hem te laten falen.
if grep_fail_safe 'willekeurig' -E '[' 2>/dev/null; then
  ok "een grep-fout (rc=2) valt terug op draaien"
else
  fout "een grep-fout (rc=2) leidt tot overslaan"
fi

# De waarschuwing hoort op stderr: stdout hangt rechtstreeks aan \$GITHUB_OUTPUT, en een
# ::warning::-regel is daar geen geldige sleutel=waarde.
if [ -z "$(grep_fail_safe 'willekeurig' -E '[' 2>/dev/null)" ]; then
  ok "de grep-waarschuwing lekt niet naar stdout"
else
  fout "de grep-waarschuwing komt op stdout terecht"
fi

# --- main: event, ophalen en fail-safe ---------------------------------------------------------
verwacht_main "push naar main — geen PR-lijst om tegen af te zetten" \
  'gh() { echo "nooit aanroepen" >&2; return 9; }' push '' "$ALLES_AAN"

verwacht_main "workflow_dispatch — geen PR-lijst" \
  'gh() { echo "nooit aanroepen" >&2; return 9; }' workflow_dispatch '' "$ALLES_AAN"

verwacht_main "ophalen faalt — alles draait" \
  'gh() { return 1; }' pull_request '' "$ALLES_AAN"

verwacht_main "gh ontbreekt (127) — alles draait" \
  'gh() { return 127; }' pull_request '' "$ALLES_AAN"

verwacht_main "ophalen faalt op een bot-PR — wel toetsen, niet uitrollen" \
  'gh() { return 1; }' pull_request Bot 'run=true
deploy=false
demo-only=false
fuzz=true'

verwacht_main "ophalen levert documentatie" \
  'gh() { printf "docs/a.md\nREADME.md\n"; }' pull_request '' "$ALLES_UIT"

verwacht_main "ophalen levert code op een bot-PR" \
  'gh() { echo services/berichtenmagazijn/A.kt; }' pull_request Bot 'run=true
deploy=false
demo-only=false
fuzz=true'

# --- draft-PR ----------------------------------------------------------------------------------
verwacht_main "draft-PR met code — toetsen ja, uitrollen nee" \
  'gh() { echo services/berichtenmagazijn/A.kt; }' pull_request '' 'run=true
deploy=false
demo-only=false
fuzz=true' true

# Zonder uitrol vervalt de reden om de test-scope open te trekken. Op `ready_for_review` staat
# deploy weer aan en draait de volle scope alsnog vóór de uitrol, in dezelfde run.
verwacht_main "draft-PR aan de demo-console — test-scope naar de demo-modules" \
  'gh() { echo demo/demo-console/src/main/kotlin/Console.kt; }' pull_request '' "$DEMO_STACK" true

verwacht_main "PR die ready for review is rolt uit" \
  'gh() { echo services/berichtenmagazijn/A.kt; }' pull_request '' "$ALLES_AAN" false

# Alleen de letterlijke `true` schakelt uit; elke andere waarde valt op uitrollen.
verwacht_main "onverwachte draft-waarde — fail-safe op uitrollen" \
  'gh() { echo services/berichtenmagazijn/A.kt; }' pull_request '' "$ALLES_AAN" True

verwacht_main "ophalen faalt op een draft-PR — wel toetsen, niet uitrollen" \
  'gh() { return 1; }' pull_request '' 'run=true
deploy=false
demo-only=false
fuzz=true' true

verwacht_main "draft-PR van een bot" \
  'gh() { echo services/berichtenmagazijn/A.kt; }' pull_request Bot 'run=true
deploy=false
demo-only=false
fuzz=true' true

# De draft-vlag hoort bij een PR; op een push naar main rolt `test` altijd uit.
verwacht_main "push negeert een draft-vlag" \
  'gh() { echo "nooit aanroepen" >&2; return 9; }' push '' "$ALLES_AAN" true

# De hele aanroep is het contract met de GitHub-API, niet alleen de vlag: zonder `--paginate`
# levert hij de eerste 30 bestanden (een PR met documentatie vooraan geeft dan `run=false` — alle
# checks 'skipped', wat als succes doortelt), en een verkeerd endpoint of jq-filter classificeert
# op de verkeerde gegevens. Vandaar de volledige argumentenvector.
argv_bestand=$(mktemp)
trap 'rm -f "$argv_bestand"' EXIT
gh() { printf '%s' "$*" >"$argv_bestand"; echo services/a/A.kt; }
EVENT=pull_request PR_AUTHOR_TYPE='' REPO=o/r PR=42 main >/dev/null 2>&1
unset -f gh
vergelijk "de gh-aanroep haalt gepagineerd de bestandsnamen van déze PR op" \
  "$(cat "$argv_bestand")" "api --paginate repos/o/r/pulls/42/files --jq .[].filename"

# De EVENT-tak: met een bereikbare `gh` moet een push de PR-lijst helemaal niet raadplegen. De
# stub hieronder zou anders documentatie teruggeven en `run=false` opleveren.
verwacht_main "push raadpleegt de PR-lijst niet" \
  'gh() { echo README.md; }' push '' "$ALLES_AAN"

verwacht_main "workflow_dispatch raadpleegt de PR-lijst niet" \
  'gh() { echo README.md; }' workflow_dispatch '' "$ALLES_AAN"

# De merge queue: volle toetsing, geen preview en geen fuzz. Draait de toetsing daar niet, dan
# merget de queue een combinatie die niemand getest heeft — en de overgeslagen checks tellen als
# geslaagd. Een bot- of draft-vlag en de PR-lijst mogen daar niets aan veranderen.
QUEUE='run=true
deploy=false
demo-only=false
fuzz=false'

verwacht_main "merge queue — volle toetsing, geen uitrol of fuzz" \
  'gh() { echo "nooit aanroepen" >&2; return 9; }' merge_group '' "$QUEUE"

verwacht_main "merge queue raadpleegt de PR-lijst niet" \
  'gh() { echo README.md; }' merge_group '' "$QUEUE"

verwacht_main "merge queue negeert bot- en draft-vlag" \
  'gh() { echo "nooit aanroepen" >&2; return 9; }' merge_group Bot "$QUEUE" true

# --- entrypoint --------------------------------------------------------------------------------
# De workflows draaien `.github/scripts/wijzigingsfilter.sh` zonder `bash` ervoor. Een verloren
# uitvoerbaar-bit of een kapotte `BASH_SOURCE`-guard degradeert stil naar "alles draait, elke PR
# de volle prijs" — vandaar een aanroep als subproces.
if [ -x "$HERE/wijzigingsfilter.sh" ]; then
  ok "wijzigingsfilter.sh is uitvoerbaar"
else
  fout "wijzigingsfilter.sh is niet uitvoerbaar; de workflows roepen hem zonder 'bash' aan"
fi

vergelijk "directe uitvoering levert de vier uitkomsten" \
  "$(EVENT=push "$HERE/wijzigingsfilter.sh" 2>/dev/null)" "$ALLES_AAN"

# --- vorm van de uitkomsten --------------------------------------------------------------------
# De workflows lezen steps.filter.outputs.<sleutel>; een onbekende of ontbrekende sleutel leest
# als lege string, en juist bij `deploy` betekent leeg "niet uitrollen" — stil, en groen.
if diff <(alles_aan | cut -d= -f1 | sort) \
        <(classificeer 'services/a/A.kt' false 2>/dev/null | cut -d= -f1 | sort) >/dev/null; then
  ok "alles_aan levert dezelfde vier sleutels als classificeer"
else
  fout "alles_aan en classificeer leveren verschillende sleutels"
fi

for uitkomst in "$(alles_aan)" "$(classificeer 'services/a/A.kt' false 2>/dev/null)"; do
  aantal=$(grep -cE '^[a-z-]+=(true|false)$' <<<"$uitkomst" || true)

  if [ "$aantal" = 4 ]; then
    ok "vier geldige sleutel=waarde-regels"
  else
    fout "verwachtte vier geldige sleutel=waarde-regels, kreeg $aantal"
  fi
done

# --- kruiscontrole met de schijf ---------------------------------------------------------------
# NIET_DEPLOYBAAR draagt kennis over bestanden buiten dit script. Wie een workflow hernoemt of
# toevoegt, raakt .github/workflows/ en niet dit script — een fixture-test ziet dat nooit.
kruis_fouten=$fails

while IFS= read -r w; do
  [ -f "$REPO_ROOT/.github/workflows/$w.yml" ] \
    || fout "de lijst noemt $w.yml, dat bestaat niet"
done <<<"${GEEN_PREVIEW_WORKFLOWS//|/$'\n'}"

# Ook .yaml: GitHub honoreert beide extensies, terwijl NIET_DEPLOYBAAR alleen op `\.yml$` ankert.
for f in "$REPO_ROOT"/.github/workflows/*.yml "$REPO_ROOT"/.github/workflows/*.yaml; do
  [ -e "$f" ] || continue

  n=$(basename "$f" | sed 's/\.ya\?ml$//')

  case "|$GEEN_PREVIEW_WORKFLOWS|$UITROL_RELEVANT|" in
    *"|$n|"*) ;;
    *) fout "workflow $n is nergens ingedeeld — kost nu stilzwijgend drie previews per PR" ;;
  esac
done

[ -d "$REPO_ROOT/demo/environment" ] \
  || fout "demo/environment/ bestaat niet meer; de uitsluiting in DEMO_BUITEN_UITROLPOORT is dode letter"

# De fuzz-allowlist in .clusterfuzzlite/build.sh is handwerk: een module met een Jazzer-doel die
# daar niet in staat, wordt niet gebouwd en niet gefuzzd terwijl de ronde groen rapporteert.
#
# De roots komen uit de reactor en staan hier niet ingetypt, en de vergelijking is per hele naam:
# een substring-match zou `services/bericht` laten wegvallen tegen `services/berichtenmagazijn` en
# daarmee precies het gat verbergen dat deze controle moet vinden.
#
# `|| true` op beide metingen: zonder dat sterft de suite ín de toewijzing (`set -e` plus
# `pipefail`) en zijn juist de "meet niets"-takken eronder onbereikbaar — dan volgt een rode check
# zonder diagnose, en draaien de asserties hierná niet meer.
fuzz_roots=$( { python3 "$REPO_ROOT/.github/scripts/pom-artifactids.py" --reactor "$REPO_ROOT/pom.xml" \
  | cut -d/ -f1 | sort -u | sed "s:^:$REPO_ROOT/:"; } || true)

allowlist=$(sed -n 's/^MODULES=(\(.*\))[[:space:]]*$/\1/p' "$REPO_ROOT/.clusterfuzzlite/build.sh" | tr ' ' '\n' | grep -v '^$' || true)

if [ -z "$fuzz_roots" ]; then
  fout "geen enkele reactor-root gevonden; de fuzz-kruiscontrole meet niets"
elif [ -z "$allowlist" ]; then
  fout "geen MODULES-lijst gevonden in .clusterfuzzlite/build.sh; de fuzz-kruiscontrole meet niets"
else
  # Twee oppervlakken: wat build.sh daadwerkelijk ontdekt (`src/test/kotlin`, alleen `.kt`) en wat
  # een Jazzer-doel is waar dan ook in de module. Loopt dat uiteen, dan bestaat het doel wél maar
  # bouwt de ronde er geen driver voor — groen zonder ooit te fuzzen.
  # shellcheck disable=SC2086  # de roots zijn paden zonder spaties (conventie) en moeten hier splitsen
  fuzz_doelen=$( { grep -rl 'fuzzerTestOneInput' --include='*.kt' --include='*.java' $fuzz_roots 2>/dev/null || true; } | sort -u)
  fuzz_modules=$( { sed "s:^$REPO_ROOT/::; s:/src/.*::" <<<"$fuzz_doelen" | grep -v '^$' | sort -u; } || true)

  if [ -z "$fuzz_modules" ]; then
    fout "geen enkel Jazzer-doel gevonden; de fuzz-kruiscontrole meet niets"
  else
    ontbrekend=""

    while IFS= read -r module; do
      grep -qxF "$module" <<<"$allowlist" || ontbrekend="$ontbrekend $module"
    done <<<"$fuzz_modules"

    if [ -n "$ontbrekend" ]; then
      fout "module(s) met een Jazzer-doel ontbreken in de MODULES-lijst van .clusterfuzzlite/build.sh:$ontbrekend"
    else
      ok "elke module met een Jazzer-doel staat in de fuzz-allowlist"
    fi

    # build.sh ontdekt alleen `$MODULE/src/test/kotlin/**.kt`. Een doel daarbuiten — een Java-doel,
    # of Kotlin onder een ander pad — levert geen driver op, en dan fuzzt de ronde er nooit tegen.
    buiten=$(grep -v "/src/test/kotlin/.*\.kt$" <<<"$fuzz_doelen" | sed "s:^$REPO_ROOT/::" | grep -v '^$' || true)

    [ -z "$buiten" ] \
      && ok "elk Jazzer-doel staat op het pad dat build.sh ontdekt" \
      || fout "Jazzer-doel(en) buiten src/test/kotlin/*.kt; build.sh bouwt daar geen driver voor: $(tr '\n' ' ' <<<"$buiten")"

    # De wrappernaam is `basename -s .kt` in één gedeelde map: twee gelijknamige doelen in
    # verschillende modules overschrijven elkaar, en één ervan wordt nooit gefuzzd.
    dubbel=$(sed 's:.*/::' <<<"$fuzz_doelen" | sort | uniq -d || true)

    [ -z "$dubbel" ] \
      && ok "elke fuzzer-bestandsnaam is uniek over alle modules" \
      || fout "fuzzer-bestandsnaam komt meer dan eens voor; de wrappers overschrijven elkaar: $(tr '\n' ' ' <<<"$dubbel")"
  fi
fi

compgen -G "$REPO_ROOT/demo/*.sh" >/dev/null \
  || fout "geen *.sh direct onder demo/; het sh-alternatief in DEMO_BUITEN_UITROLPOORT is dode letter"

# De uitsluiting legt vast dat deze paden geen image voeden dat aan de uitrolpoort hangt. Dat is
# handwerk, dus het kan verlopen: zodra een demo-module in de build-matrix van deploy.yml staat,
# zou een PR aan die module zijn eigen imagebuild overslaan — en overgeslagen telt als succes.
matrix=$(sed -n 's/.*service: \[\(.*\)\].*/\1/p' "$REPO_ROOT/.github/workflows/deploy.yml")

if [ -z "$matrix" ]; then
  fout "geen service-matrix gevonden in deploy.yml; deze kruiscontrole meet niets"
else
  vergeleken=0

  while IFS= read -r uitgesloten; do
    case "$uitgesloten" in
      '^demo/'*'/') module=${uitgesloten#^demo/}; module=${module%/} ;;
      *) continue ;;
    esac

    vergeleken=$((vergeleken + 1))

    grep -q "\b$module\b" <<<"$matrix" \
      && fout "$module staat in de build-matrix van deploy.yml én in DEMO_BUITEN_UITROLPOORT; zijn imagebuild wordt stil overgeslagen"
  done <<<"${DEMO_BUITEN_UITROLPOORT//|/$'\n'}"

  # Nul vergelijkingen is geen schone uitkomst maar een stille: een gedragsneutrale herformulering
  # van het patroon laat de `case` niets matchen, en dan meldt de `ok` hieronder iets over een
  # vergelijking die nooit gemaakt is.
  if [ "$vergeleken" -eq 0 ]; then
    fout "geen enkel demo-modulepad uit DEMO_BUITEN_UITROLPOORT herkend; deze kruiscontrole meet niets"
  else
    ok "geen enkel pad uit DEMO_BUITEN_UITROLPOORT staat in de build-matrix van deploy.yml"
  fi
fi

[ -f "$REPO_ROOT/docs/architecture/workspace.dsl" ] \
  || fout "docs/architecture/workspace.dsl bestaat niet meer; de ^docs/-fixture is dode letter"

# Alleen OK melden als de kruiscontrole zélf niets vond; anders volgt er een OK ná een FAIL, en
# telt die bovendien mee in de assertie-ondergrens van ci-scripts.yml.
[ "$fails" -ne "$kruis_fouten" ] \
  || ok "kruiscontrole van de patronen met de bestanden op schijf"

# --- de suite bewaakt zichzelf ------------------------------------------------------------------
# Zonder deze zelftest blijft een suite waaruit de vergelijking is weggevallen groen mét het volle
# aantal OK-regels: de teller in ci-scripts.yml telt dan geprinte regels, geen vergelijkingen.
if (fails=0; vergelijk zelftest a b >/dev/null 2>&1; [ "$fails" -eq 1 ]); then
  ok "vergelijk merkt een afwijking op"
else
  fout "vergelijk meldt geen afwijking meer; de suite meet niets"
fi

# --- het contract met de workflows --------------------------------------------------------------
# De hele wijziging bestaat om vier gekopieerde detecties te vervangen door één script. Wie er een
# terugdraait naar inline logica, maakt zonder deze controle geen enkele test rood.
#
# Het bewijs komt uit de uitvoerbare regels van de `run:`-blokken: een comment met hetzelfde pad,
# of een stap die door `if: false` nooit draait, telt niet mee.
for wf in deploy test detekt cflite_pr; do
  aanroepen=$(python3 "$REPO_ROOT/.github/scripts/workflow-jobs.py" --runs "$REPO_ROOT/.github/workflows/$wf.yml" \
    | grep -c '\.github/scripts/publiceer-uitkomsten\.sh' || true)

  [ "$aanroepen" -gt 0 ] \
    && ok "$wf.yml publiceert de uitkomsten via het gedeelde script" \
    || fout "$wf.yml publiceert de uitkomsten niet meer via het gedeelde script — de detectie is teruggedreven"
done

# De publicatie zelf: gedrag, niet tekst. Dit blok stond eerder vier keer inline in de workflows,
# waar geen enkele test het kon draaien — en dan is één extra regel erin genoeg om elke PR naar de
# demo-shard te scopen zonder dat iets rood wordt.
publicatie_werkmap=$(mktemp -d)
trap 'rm -rf "$publicatie_werkmap"' EXIT

cp "$REPO_ROOT/.github/scripts/publiceer-uitkomsten.sh" "$publicatie_werkmap/"

# Een filter dat een geldige, volledige set levert wordt ongewijzigd doorgegeven.
cat > "$publicatie_werkmap/wijzigingsfilter.sh" <<'FILTER'
#!/usr/bin/env bash
printf 'run=true\ndeploy=false\ndemo-only=true\nfuzz=false\n'
FILTER
chmod +x "$publicatie_werkmap/wijzigingsfilter.sh"

# Stdout én GITHUB_OUTPUT: dat zijn twee schrijfacties, en alleen de eerste toetsen laat de tweede
# ongepind — juist het kanaal waar de rest van de keten op leest.
publiceer_en_vergelijk() {
  local omschrijving=$1 verwacht=$2
  local uitbestand="$publicatie_werkmap/uit.txt"

  : > "$uitbestand"

  local uitvoer
  uitvoer=$(GITHUB_OUTPUT="$uitbestand" "$publicatie_werkmap/publiceer-uitkomsten.sh" 2>/dev/null)

  vergelijk "$omschrijving (stdout)" "$uitvoer" "$verwacht"
  vergelijk "$omschrijving (GITHUB_OUTPUT)" "$(cat "$uitbestand")" "$verwacht"
}

publiceer_en_vergelijk "een geldige set wordt ongewijzigd gepubliceerd" 'demo-only=true
deploy=false
fuzz=false
run=true'

# En elke twijfel valt terug op alles draaien: een filter dat omvalt, een halve set levert, of een
# sleutel dubbel geeft. Zonder die terugval zou een lege uitkomst als "niets te doen" doorgaan.
for geval in "exit 1" "printf 'run=true\n'" "printf 'run=true\nrun=false\ndeploy=true\ndemo-only=false\n'"; do
  printf '#!/usr/bin/env bash\n%s\n' "$geval" > "$publicatie_werkmap/wijzigingsfilter.sh"
  chmod +x "$publicatie_werkmap/wijzigingsfilter.sh"

  publiceer_en_vergelijk "fail-safe bij een filter dat '$geval' doet" "$ALLES_AAN"
done

# GITHUB_OUTPUT krijgt exact dezelfde regels; een afwijkende vorm laat de runner het hele
# outputbestand weigeren en dan blijven álle outputs leeg.
# Gesorteerd, want het script ontdubbelt met `sort -u`; de fail-safe-terugval hierboven is een
# vaste tekst en staat daarom in de volgorde van het contract.
cat > "$publicatie_werkmap/wijzigingsfilter.sh" <<'FILTER'
#!/usr/bin/env bash
printf 'run=true\ndeploy=true\ndemo-only=false\nfuzz=true\n'
FILTER
chmod +x "$publicatie_werkmap/wijzigingsfilter.sh"

publiceer_en_vergelijk "een volledige set komt gesorteerd door beide kanalen" 'demo-only=false
deploy=true
fuzz=true
run=true'

# Het script moet uitvoerbaar zijn: de workflows roepen het rechtstreeks aan, en zonder exec-bit
# breekt de stap af met een melding die nergens naar wijst.
[ -x "$REPO_ROOT/.github/scripts/publiceer-uitkomsten.sh" ] \
  && ok "publiceer-uitkomsten.sh is uitvoerbaar" \
  || fout "publiceer-uitkomsten.sh is niet uitvoerbaar; de directe aanroep in de workflows faalt"

# De workflows lezen steps.filter.outputs.<sleutel>. Hernoem één kant en de andere leest leeg —
# bij `deploy` betekent leeg "niet uitrollen", stil en groen.
gelezen=$(grep -rho 'steps\.filter\.outputs\.[a-z-]*' "$REPO_ROOT"/.github/workflows/*.yml \
          | sed 's/.*outputs\.//' | sort -u)
geleverd=$(alles_aan | cut -d= -f1 | sort -u)

if [ "$gelezen" = "$geleverd" ]; then
  ok "de workflows lezen exact de sleutels die het script levert"
else
  fout "sleutelnamen in de workflows en het script lopen uiteen"
fi

# En de bedrading zelf: elke output van de `changes`-job moet de gelijknamige filter-uitkomst
# doorgeven. Eén hardgecodeerde waarde daar — `demo-only: 'true'` — scopet elke PR naar de
# demo-shard, laat de services ongetest en rolt de previews alsnog uit, zonder dat iets rood wordt.
bedrading=$(JOB=changes python3 "$REPO_ROOT/.github/scripts/workflow-jobs.py" --outputs "$REPO_ROOT/.github/workflows/deploy.yml" || true)

if [ -z "$bedrading" ]; then
  fout "de changes-job van deploy.yml levert geen outputs; deze controle meet niets"
else
  bedradingsfouten=0

  while IFS= read -r sleutel; do
    verwacht="$sleutel=\${{ steps.filter.outputs.$sleutel }}"

    grep -qxF "$verwacht" <<<"$bedrading" || {
      fout "de changes-job geeft '$sleutel' niet door uit het filter (verwacht: $verwacht)"
      bedradingsfouten=$((bedradingsfouten + 1))
    }
  done <<<"$geleverd"

  [ "$bedradingsfouten" -eq 0 ] \
    && ok "elke uitkomst van het filter wordt ongewijzigd doorgegeven als job-output"
fi

# En de andere hop: wat de aanroepers als input dóórgeven. De outputs kloppen dan wel, maar één
# verwisselde `with:`-waarde laat de tests wegvallen — `wijzigingen-relevant` voeden met `demo-only`
# slaat elke shard over en de test-job telt dat als OK, terwijl `deploy` gewoon true blijft en de
# previews die ongetoetste images uitrollen.
#
# De sleutelnamen verschillen per aangeroepen workflow (`wijzigingen-relevant` leest `run`), dus er
# is geen naamregel — vandaar de tabel. Alleen de vórm eisen ("het is een needs.changes-verwijzing")
# is niet genoeg: dan mag elke uitkomst elke input voeden, en juist dát is de aanval.
declare -A AANROEPER_BEDRADING=(
  [checks-test.wijzigingen-relevant]=run
  [checks-test.demo-only]=demo-only
  [checks-test.al-getest]=getest
  [checks-detekt.wijzigingen-relevant]=run
  [checks-fuzz.fuzz-relevant]=fuzz
)

# De aanroepers uit de workflow zelf halen: een nieuwe aanroeper-job die niet in de tabel staat, hoort op
# te vallen in plaats van stil buiten deze controle te vallen.
aanroepers=$(python3 - "$REPO_ROOT/.github/workflows/deploy.yml" <<'PY'
import sys
import yaml

with open(sys.argv[1], encoding="utf-8") as bestand:
    jobs = yaml.safe_load(bestand)["jobs"]

for naam, job in jobs.items():
    if isinstance(job, dict) and str(job.get("uses", "")).startswith("./") and job.get("with"):
        print(naam)
PY
)

if [ -z "$aanroepers" ]; then
  fout "geen enkele aanroeper met inputs gevonden in deploy.yml; deze controle meet niets"
else
  bedradingsfouten=0
  gecontroleerd=0

  while IFS= read -r aanroeper; do
    inputs=$(JOB="$aanroeper" python3 "$REPO_ROOT/.github/scripts/workflow-jobs.py" --with "$REPO_ROOT/.github/workflows/deploy.yml" || true)

    while IFS= read -r regel; do
      sleutel=${regel%%=*}
      waarde=${regel#*=}
      verwacht=${AANROEPER_BEDRADING[$aanroeper.$sleutel]:-}

      if [ -z "$verwacht" ]; then
        fout "$aanroeper geeft input '$sleutel' door die niet in AANROEPER_BEDRADING staat — leg vast welke uitkomst daarbij hoort"
        bedradingsfouten=$((bedradingsfouten + 1))
      elif [ "$waarde" != "\${{ needs.changes.outputs.$verwacht }}" ]; then
        fout "$aanroeper voedt '$sleutel' met '$waarde' in plaats van met de uitkomst '$verwacht'"
        bedradingsfouten=$((bedradingsfouten + 1))
      else
        gecontroleerd=$((gecontroleerd + 1))
      fi
    done <<<"$inputs"
  done <<<"$aanroepers"

  # En andersom: een input die uit de workflow verdwijnt, laat de aangeroepen workflow terugvallen
  # op zijn default — bij `demo-only` is dat leeg, en dan bepaalt de aangeroepen workflow het zelf.
  for ingang in "${!AANROEPER_BEDRADING[@]}"; do
    aanroeper=${ingang%%.*}
    sleutel=${ingang#*.}

    JOB="$aanroeper" python3 "$REPO_ROOT/.github/scripts/workflow-jobs.py" --with "$REPO_ROOT/.github/workflows/deploy.yml" 2>/dev/null \
      | grep -q "^$sleutel=" || {
        fout "$aanroeper geeft '$sleutel' niet meer door; de aangeroepen workflow valt dan terug op zijn default"
        bedradingsfouten=$((bedradingsfouten + 1))
      }
  done

  if [ "$bedradingsfouten" -eq 0 ] && [ "$gecontroleerd" -eq "${#AANROEPER_BEDRADING[@]}" ]; then
    ok "elke aanroeper voedt zijn inputs met de uitkomst die erbij hoort"
  elif [ "$bedradingsfouten" -eq 0 ]; then
    fout "$gecontroleerd van de ${#AANROEPER_BEDRADING[@]} vastgelegde bedradingen gecontroleerd; deze controle meet niet alles"
  fi
fi

# De shard-verdeling zelf. Stil minder testen kan op drie manieren, en telkens slaagt elke shard en
# meldt de aggregator groen: de demo-shard verdwijnt, het complement verdwijnt (een nieuwe module
# valt dan in geen enkele shard), of het complement sluit een module uit die geen andere shard noemt.
# Gelezen uit de JSON-literals in de matrix-expressie, dus precies wat GitHub ook krijgt.
shardcontrole=$(python3 - "$REPO_ROOT/.github/workflows/test.yml" <<'PY' || true
import json
import re
import sys

import yaml

with open(sys.argv[1], encoding="utf-8") as bestand:
    jobs = yaml.safe_load(bestand)["jobs"]

expressie = str(((jobs.get("shard") or {}).get("strategy") or {}).get("matrix", {}).get("shard", ""))
matrices = [json.loads(literal) for literal in re.findall(r"'(\[[^']*\])'", expressie)]
demo = [m for m in matrices if [shard.get("modules") for shard in m] == ["demo/*"]]
volledig = [m for m in matrices if m not in demo]

print("demo=" + ("ja" if len(demo) == 1 else f"{len(demo)} demo-matrices"))

if len(volledig) != 1:
    print(f"complement={len(volledig)} volledige matrices")
    print("uitsluitingen=niet te bepalen zonder precies één volledige matrix")
    sys.exit(0)

genoemd = set()
complementen = []

for shard in volledig[0]:
    modules = shard.get("modules", "").split(",")

    if all(module.startswith("!") for module in modules):
        complementen.append({module[1:] for module in modules})
    else:
        genoemd.update(module for module in modules if not module.startswith("!"))

print("complement=" + ("ja" if len(complementen) == 1 else f"{len(complementen)} complement-shards"))

gefilterd = [shard.get("id", "?") for shard in volledig[0]
             if shard.get("tests") and all(m.startswith("!") for m in shard.get("modules", "").split(","))]
print("complementfilter=" + (" ".join(gefilterd) if gefilterd else "ja"))

ongetest = sorted(set().union(*complementen) - genoemd)
print("uitsluitingen=" + (" ".join(ongetest) if ongetest else "ja"))
PY
)

shardwaarde() { sed -n "s/^$1=//p" <<<"$shardcontrole"; }

[ "$(shardwaarde demo)" = ja ] \
  && ok "de demo-only-matrix test de demo-modules" \
  || fout "de shard-matrix mist de demo-shard ($(shardwaarde demo)) — een demo-only-PR test dan niets terwijl de check slaagt"

[ "$(shardwaarde complement)" = ja ] \
  && ok "de volledige shard-matrix heeft precies één complement-shard" \
  || fout "de volledige shard-matrix heeft niet precies één complement-shard ($(shardwaarde complement)) — een nieuwe module valt dan in geen enkele shard, of in meer dan één"

[ "$(shardwaarde uitsluitingen)" = ja ] \
  && ok "elke uitsluiting van het complement noemt een andere shard expliciet" \
  || fout "het complement sluit uit wat geen andere shard noemt: $(shardwaarde uitsluitingen) — die modules worden nergens getest terwijl elke shard slaagt"

# Een `tests`-filter beperkt de rapport-eis in test.yml tot de modules die de shard noemt. Het
# complement noemt alleen uitsluitingen, dus daar zou die eis op niets meer slaan.
[ "$(shardwaarde complementfilter)" = ja ] \
  && ok "het complement draagt geen tests-filter" \
  || fout "het complement draagt een tests-filter ($(shardwaarde complementfilter)) — de rapport-eis toetst die shard dan niet meer"

# Het filter gaat als `-Dtest` naar Surefire en overschrijft daarmee de includes en excludes van de
# module. De rapport-eis vangt alleen een module die niets draait, niet een die een deel verliest:
# een testklasse buiten het pakket van het filter, of eigen Surefire-includes in de pom, vallen dan
# stil weg. Daarom per gefilterde shard: elke testbron in een genoemde module ligt onder een
# pakket uit het filter, en de pom van die module kiest zelf geen testklassen.
filterdekking=$(python3 - "$REPO_ROOT" <<'PY' || echo "niet te bepalen"
import json
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

import yaml


def lokaal(tag):
    return tag.rsplit("}", 1)[-1]


root = pathlib.Path(sys.argv[1])
jobs = yaml.safe_load((root / ".github/workflows/test.yml").read_text(encoding="utf-8"))["jobs"]
expressie = str(jobs["shard"]["strategy"]["matrix"]["shard"])
gaten = []
gefilterd = 0
bronnen = 0

for matrix in (json.loads(literal) for literal in re.findall(r"'(\[[^']*\])'", expressie)):
    for shard in matrix:
        if not shard.get("tests"):
            continue

        gefilterd += 1
        patronen = shard["tests"].split(",")
        prefixen = [patroon.split("**")[0].rstrip("/").replace("/", ".") for patroon in patronen]

        if not all("**" in patroon and prefix for patroon, prefix in zip(patronen, prefixen)):
            gaten.append(f"{shard['id']}: een patroon zonder pakket vóór **")
            continue

        for module in shard["modules"].split(","):
            pom = ET.parse(root / module / "pom.xml")
            keuzes = {"includes", "excludes", "test", "includesFile", "excludesFile"}

            for plugin in pom.iter():
                if lokaal(plugin.tag) != "plugin":
                    continue

                artifact = next((kind.text for kind in plugin if lokaal(kind.tag) == "artifactId"), "")

                if artifact == "maven-surefire-plugin" and any(lokaal(el.tag) in keuzes for el in plugin.iter()):
                    gaten.append(f"{module}/pom.xml kiest zelf testklassen voor Surefire")

            for bron in sorted((root / module / "src/test").rglob("*.kt")) + sorted((root / module / "src/test").rglob("*.java")):
                pakket = re.search(r"^\s*package\s+([\w.]+)", bron.read_text(encoding="utf-8"), re.M)
                naam = pakket.group(1) if pakket else ""
                bronnen += 1

                if not any(naam == prefix or naam.startswith(prefix + ".") for prefix in prefixen):
                    gaten.append(f"{bron.relative_to(root)} (pakket '{naam}')")

if gaten:
    print("; ".join(gaten))
elif gefilterd and bronnen == 0:
    print("geen enkele testbron gevonden")
else:
    print("ja")
PY
)

[ "$filterdekking" = ja ] \
  && ok "elke testbron van een gefilterde shard valt onder het filter, en geen pom kiest zelf testklassen" \
  || fout "het tests-filter mist testbronnen of wordt door de pom overschreven: $filterdekking"

# ci-scripts.yml is de enige aanroeper van de drie suites, en geen enkele suite zegt iets over dát
# bestand: de stap eruit knippen laat de check groen (alleen actionlint blijft dan over).
ci_runs=$(python3 "$REPO_ROOT/.github/scripts/workflow-jobs.py" --runs "$REPO_ROOT/.github/workflows/ci-scripts.yml" || true)

if [ -z "$ci_runs" ]; then
  fout "ci-scripts.yml heeft geen uitvoerbare run-stappen; de suites draaien dan nergens"
else
  ci_ontbreekt=""

  for nodig in "find .github/scripts demo/lib demo/environment/lib charts -name 'test-*.sh'" "shellcheck"; do
    grep -qF "$nodig" <<<"$ci_runs" || ci_ontbreekt="$ci_ontbreekt '$nodig'"
  done

  [ -z "$ci_ontbreekt" ] \
    && ok "ci-scripts.yml draait de bash-suites en shellcheck" \
    || fout "ci-scripts.yml mist:$ci_ontbreekt — die controles draaien dan nergens meer"
fi

# --- sourcen mag main niet uitvoeren ------------------------------------------------------------
if [ -z "$(bash -c "source '$HERE/wijzigingsfilter.sh'" 2>/dev/null)" ]; then
  ok "sourcen voert main niet uit"
else
  fout "sourcen voert main uit; de BASH_SOURCE-guard is weg"
fi

if [ "$fails" -ne 0 ]; then
  echo "$fails test(s) gefaald." >&2
  exit 1
fi

echo "Alle tests geslaagd."
echo "ASSERTIES=$geslaagd"
