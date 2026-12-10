#!/usr/bin/env bash
# Fixture-tests voor de uitrol-poort: de check die bepaalt of een run een merge mag dragen. Een
# stille fout is hier eenrichtingsverkeer — te streng levert een rode check op die iemand
# onderzoekt, te ruim levert een groene merge op voor een uitrol die nooit gebeurd is.
#
# De poort leest zijn resultaten uit toJSON(needs); de tests bouwen dat object na, zodat ook de
# gevallen "job ontbreekt" en "job erbij" uitgeoefend worden. Naast de exitcode toetsen ze de
# foutmelding: een poort die alleen nog rood wordt zonder te zeggen waaróm is voor een
# required check net zo onbruikbaar als een groene.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$HERE/../.." && pwd)"
# shellcheck source=uitrol-poort.sh
source "$HERE/uitrol-poort.sh"

fails=0
geslaagd=0
ok()      { geslaagd=$((geslaagd + 1)); echo "OK: $1"; }
mislukt() { echo "FAIL: $1" >&2; fails=$((fails + 1)); }

# Bouwt een toJSON(needs)-object uit regels `jobnaam=resultaat`.
needs_json() {
  local paren=$1 json='{}' paar

  while IFS= read -r paar; do
    [ -n "$paar" ] || continue

    json=$(jq -c --arg n "${paar%%=*}" --arg r "${paar#*=}" '.[$n] = {result: $r}' <<<"$json")
  done <<<"$paren"

  printf '%s' "$json"
}

# Vijf previews, vijf test-deploys en vier bouw-jobs. Vier resultaten per as volstaan: de vijfde
# uitrol-job (de beheerconsole) volgt de vierde, tenzij een vijfde resultaat hem los zet. `-` staat
# voor een leeg resultaat, zodat woordsplitsing die waarde niet opslokt.
#
# De twee hulpjobs volgen standaard de eerste preview: ze draaien als de previews draaien en blijven
# stil als zij stilblijven. $4 zet de afronding los daarvan en $5 de klaarzetting, voor de tests die
# juist dat verschil uitoefenen.
fixture() {
  local -a p t b
  read -r -a p <<<"$1"
  read -r -a t <<<"$2"
  read -r -a b <<<"${3:-success success success success}"

  local afronding=${4:-${p[0]}} klaarzetten=${5:-${p[0]}}

  local -a namen=(
    "preview-klaarzetten=$klaarzetten"
    "preview-afronding=$afronding"
    "deploy-preview-uitvraag=${p[0]}" "deploy-preview-externe-stubs=${p[1]}" "deploy-preview-magazijnen=${p[2]}"
    "deploy-preview-stelselregister=${p[3]}" "deploy-preview-beheerconsole=${p[4]:-${p[3]}}"
    "deploy-test-uitvraag=${t[0]}" "deploy-test-externe-stubs=${t[1]}" "deploy-test-magazijnen=${t[2]}"
    "deploy-test-stelselregister=${t[3]}" "deploy-test-beheerconsole=${t[4]:-${t[3]}}"
    "build=${b[0]}" "build-externe-stubs=${b[1]}" "build-contract-bootstrap=${b[2]}" "build-demo-images=${b[3]}"
  )

  printf '%s\n' "${namen[@]}" | sed 's/=-$/=/'
}

# $1 omschrijving, $2 verwachte exitcode, $3 verwacht patroon in de uitvoer ('' = niet toetsen),
# $4 EVENT, $5 REF, $6 CANCELLED, $7 CHANGES, $8 DEPLOY, $9 GATE, ${10} needs-paren.
verwacht_poort() {
  local omschrijving=$1 code=$2 patroon=$3 event=$4 ref=$5 geannuleerd=$6
  local changes=$7 deploy=$8 gate=$9 paren=${10}

  local needs rc=0 uitvoer
  needs=$(needs_json "$paren")
  uitvoer=$(
    export EVENT="$event" REF="$ref" CANCELLED="$geannuleerd" CHANGES="$changes" \
      DEPLOY="$deploy" GATE="$gate" NEEDS="$needs"
    beoordeel 2>&1
  ) || rc=$?

  if [ "$rc" != "$code" ]; then
    mislukt "$omschrijving
  verwachtte exitcode $code, kreeg $rc
  uitvoer: $(tr '\n' ' ' <<<"$uitvoer")"

    return
  fi

  if [ -n "$patroon" ] && [[ $uitvoer != *"$patroon"* ]]; then
    mislukt "$omschrijving
  uitvoer bevat '$patroon' niet
  uitvoer: $(tr '\n' ' ' <<<"$uitvoer")"

    return
  fi

  ok "$omschrijving"
}

PR_REF=refs/pull/1/merge
MAIN=refs/heads/main
VIER_OK='success success success success'
VIER_UIT='skipped skipped skipped skipped'

# --- A. afgebroken run ---------------------------------------------------------------------------
# De vorm die een annulering aanneemt is niet van een legitieme uitkomst te onderscheiden: `gate`
# en de uitrol-jobs dragen zelf `!cancelled()` en rapporteren dan 'skipped'. Zonder de expliciete
# CANCELLED-invoer zou juist de docs-only-vorm hieronder groen zijn.
verwacht_poort "afgebroken run op de uitrol-tak blokkeert" 1 "run is afgebroken" \
  pull_request "$PR_REF" true success true success "$(fixture "$VIER_OK" "$VIER_UIT")"
verwacht_poort "afgebroken run op de niets-verwacht-tak blokkeert" 1 "run is afgebroken" \
  pull_request "$PR_REF" true success false skipped "$(fixture "$VIER_UIT" "$VIER_UIT")"
verwacht_poort "afgebroken run op een push blokkeert" 1 "run is afgebroken" \
  push "$MAIN" true success true success "$(fixture "$VIER_UIT" "$VIER_OK")"

# --- B. de changes-poort -------------------------------------------------------------------------
for uitkomst in failure cancelled skipped ''; do
  verwacht_poort "changes='$uitkomst' blokkeert" 1 "wijzigingsdetectie eindigde als" \
    pull_request "$PR_REF" false "$uitkomst" true success "$(fixture "$VIER_OK" "$VIER_UIT")"
done

# --- C. askeuze per event ------------------------------------------------------------------------
verwacht_poort "push beoordeelt de test-as" 0 "Alle 5 uitrol-jobs geslaagd" \
  push "$MAIN" false success true success "$(fixture "$VIER_UIT" "$VIER_OK")"
verwacht_poort "pull_request beoordeelt de previews" 0 "Alle 5 uitrol-jobs geslaagd" \
  pull_request "$PR_REF" false success true success "$(fixture "$VIER_OK" "$VIER_UIT")"
verwacht_poort "push buiten main blokkeert" 1 "alleen main" \
  push refs/heads/thema false success true success "$(fixture "$VIER_UIT" "$VIER_OK")"

for event in '' workflow_dispatch schedule; do
  verwacht_poort "onbekend event '$event' blokkeert" 1 "Onbekend event" \
    "$event" "$MAIN" false success true success "$(fixture "$VIER_OK" "$VIER_OK")"
done

# De merge queue rolt niets uit en bouwt niets: beide assen, de hulpjobs en de bouw-jobs stil.
QUEUE_REF=refs/heads/gh-readonly-queue/main/pr-7-0123456789abcdef0123456789abcdef01234567
QUEUE_BOUW='skipped skipped skipped skipped'

verwacht_poort "merge queue zonder uitrol is groen" 0 "geen uitrol verwacht" \
  merge_group "$QUEUE_REF" false success false skipped "$(fixture "$VIER_UIT" "$VIER_UIT" "$QUEUE_BOUW")"
verwacht_poort "merge queue met deploy=true blokkeert" 1 "detectie omgevallen" \
  merge_group "$QUEUE_REF" false success true success "$(fixture "$VIER_OK" "$VIER_UIT" "$QUEUE_BOUW")"
verwacht_poort "merge queue buiten main blokkeert" 1 "alleen de queue van main" \
  merge_group refs/heads/gh-readonly-queue/thema/pr-7-abc false success false skipped \
  "$(fixture "$VIER_UIT" "$VIER_UIT" "$QUEUE_BOUW")"
verwacht_poort "een draaiende preview in de merge queue blokkeert" 1 "'deploy-preview-uitvraag'" \
  merge_group "$QUEUE_REF" false success false skipped "$(fixture "success skipped skipped skipped" "$VIER_UIT" "$QUEUE_BOUW")"
verwacht_poort "een draaiende test-deploy in de merge queue blokkeert" 1 "niet hoort te draaien" \
  merge_group "$QUEUE_REF" false success false skipped "$(fixture "$VIER_UIT" "skipped skipped success skipped" "$QUEUE_BOUW")"
verwacht_poort "een draaiende preview-afronding in de merge queue blokkeert" 1 "preview-afronding" \
  merge_group "$QUEUE_REF" false success false skipped \
  "$(fixture "$VIER_UIT" "$VIER_UIT" "$QUEUE_BOUW" success)"
verwacht_poort "een draaiende build in de merge queue blokkeert" 1 "'build-demo-images'" \
  merge_group "$QUEUE_REF" false success false skipped \
  "$(fixture "$VIER_UIT" "$VIER_UIT" "skipped skipped skipped success")"
verwacht_poort "een ontbrekende build in de merge queue blokkeert" 1 "in plaats van 4" \
  merge_group "$QUEUE_REF" false success false skipped \
  "$(fixture "$VIER_UIT" "$VIER_UIT" "$QUEUE_BOUW" | grep -v '^build-demo-images=')"
verwacht_poort "afgebroken run in de merge queue blokkeert" 1 "run is afgebroken" \
  merge_group "$QUEUE_REF" true success false skipped "$(fixture "$VIER_UIT" "$VIER_UIT" "$QUEUE_BOUW")"

# De as die bij dit event niet hoort te draaien moet volledig stil zijn; draait daar tóch iets,
# dan matcht de `if` van die jobs breder dan bedoeld.
verwacht_poort "een draaiende test-deploy op een PR blokkeert" 1 "niet hoort te draaien" \
  pull_request "$PR_REF" false success true success "$(fixture "$VIER_OK" "skipped success skipped skipped")"
verwacht_poort "een draaiende preview op een push blokkeert" 1 "niet hoort te draaien" \
  push "$MAIN" false success true success "$(fixture "skipped skipped failure skipped" "$VIER_OK")"

# --- D. deploy-uitkomst --------------------------------------------------------------------------
for waarde in '' True TRUE onzin; do
  verwacht_poort "deploy='$waarde' blokkeert" 1 "in plaats van true/false" \
    pull_request "$PR_REF" false success "$waarde" skipped "$(fixture "$VIER_UIT" "$VIER_UIT")"
done

# Op een push valt de detectie altijd terug op alles-aan; deploy=false betekent daar dat ze is
# omgevallen. Beide gevallen zijn beslissend: zonder de invariant meldt de poort hier groen.
verwacht_poort "push met deploy=false en overgeslagen test-deploys blokkeert" 1 "detectie omgevallen" \
  push "$MAIN" false success false success "$(fixture "$VIER_UIT" "$VIER_UIT")"
verwacht_poort "push met deploy=false en overgeslagen gate blokkeert" 1 "detectie omgevallen" \
  push "$MAIN" false success false skipped "$(fixture "$VIER_UIT" "$VIER_UIT")"

# --- E. tak "geen uitrol verwacht" (PR, deploy=false) ---------------------------------------------
verwacht_poort "PR zonder uitrolbare wijziging: alles overgeslagen" 0 "geen uitrol verwacht" \
  pull_request "$PR_REF" false success false skipped "$(fixture "$VIER_UIT" "$VIER_UIT")"
verwacht_poort "PR zonder uitrolbare wijziging maar gate viel om" 1 "kwaliteitspoort eindigde als 'failure'" \
  pull_request "$PR_REF" false success false failure "$(fixture "$VIER_UIT" "$VIER_UIT")"
verwacht_poort "PR zonder uitrolbare wijziging maar gate geannuleerd" 1 "kwaliteitspoort eindigde als 'cancelled'" \
  pull_request "$PR_REF" false success false cancelled "$(fixture "$VIER_UIT" "$VIER_UIT")"

# Het afwijkende resultaat op elke positie, anders bewijst de test alleen dat de lus bij het
# eerste element stopt.
verwacht_poort "uitrol op positie 1 draaide toch" 1 "'deploy-preview-uitvraag'" \
  pull_request "$PR_REF" false success false skipped "$(fixture "success skipped skipped skipped" "$VIER_UIT")"
verwacht_poort "uitrol op positie 2 draaide toch" 1 "'deploy-preview-externe-stubs'" \
  pull_request "$PR_REF" false success false skipped "$(fixture "skipped failure skipped skipped" "$VIER_UIT")"
verwacht_poort "uitrol op positie 3 draaide toch" 1 "'deploy-preview-magazijnen'" \
  pull_request "$PR_REF" false success false skipped "$(fixture "skipped skipped success skipped" "$VIER_UIT")"
verwacht_poort "uitrol op positie 4 draaide toch" 1 "'deploy-preview-stelselregister'" \
  pull_request "$PR_REF" false success false skipped "$(fixture "skipped skipped skipped success skipped" "$VIER_UIT")"
verwacht_poort "uitrol op positie 5 draaide toch" 1 "'deploy-preview-beheerconsole'" \
  pull_request "$PR_REF" false success false skipped "$(fixture "skipped skipped skipped skipped success" "$VIER_UIT")"

# --- F. tak "uitrol verwacht" ---------------------------------------------------------------------
for gate in failure skipped cancelled ''; do
  verwacht_poort "gate='$gate' bij een verwachte uitrol blokkeert" 1 "er is niet uitgerold" \
    pull_request "$PR_REF" false success true "$gate" "$(fixture "$VIER_OK" "$VIER_UIT")"
done

# 'skipped' is hoe een gevallen of verdrongen build zich hier toont: die jobs staan wél in de
# needs (voor de diagnose) maar niet op de uitrol-as, dus de uitrol-jobs slaan over via hun `if`.
for resultaat in failure skipped cancelled ''; do
  verwacht_poort "uitrol-job '$resultaat' op positie 1 blokkeert" 1 "'deploy-preview-uitvraag'" \
    pull_request "$PR_REF" false success true success "$(fixture "${resultaat:--} success success success" "$VIER_UIT")"
  verwacht_poort "uitrol-job '$resultaat' op positie 2 blokkeert" 1 "'deploy-preview-externe-stubs'" \
    pull_request "$PR_REF" false success true success "$(fixture "success ${resultaat:--} success success" "$VIER_UIT")"
  verwacht_poort "uitrol-job '$resultaat' op positie 3 blokkeert" 1 "'deploy-preview-magazijnen'" \
    pull_request "$PR_REF" false success true success "$(fixture "success success ${resultaat:--} success" "$VIER_UIT")"
  verwacht_poort "uitrol-job '$resultaat' op positie 4 blokkeert" 1 "'deploy-preview-stelselregister'" \
    pull_request "$PR_REF" false success true success "$(fixture "success success success ${resultaat:--} success" "$VIER_UIT")"
  verwacht_poort "uitrol-job '$resultaat' op positie 5 blokkeert" 1 "'deploy-preview-beheerconsole'" \
    pull_request "$PR_REF" false success true success "$(fixture "success success success success ${resultaat:--}" "$VIER_UIT")"
done

# De bouw-jobs zijn de gebruikelijke oorzaak van een overgeslagen uitrol; hun stand hoort in de
# melding te staan, anders wijst de fout naar het gevolg in plaats van naar de oorzaak.
verwacht_poort "een verdrongen build staat in de melding" 1 "bouw: build=cancelled" \
  pull_request "$PR_REF" false success true success \
  "$(fixture "$VIER_UIT" "$VIER_UIT" "cancelled success success success")"

# --- F2. de hulpjobs van een preview --------------------------------------------------------------
# `preview-klaarzetten` (deployments en netwerkregels vóór de eerste uitrol) en `preview-afronding`
# (de comment) dragen geen `deploy-preview-`-voorvoegsel. Ze vallen buiten de as-telling en zijn
# geen required check, dus alleen deze controle houdt tegen dat een preview zonder netwerkregels of
# zonder comment een merge draagt.
hulp_fixture() {
  local job=$1 resultaat=$2 previews=$3 testas=$4

  case "$job" in
    preview-afronding) fixture "$previews" "$testas" '' "$resultaat" ;;
    preview-klaarzetten) fixture "$previews" "$testas" '' '' "$resultaat" ;;
  esac
}

for job in preview-klaarzetten preview-afronding; do
  for resultaat in failure cancelled skipped ''; do
    verwacht_poort "$job '$resultaat' bij een verwachte preview blokkeert" 1 "$job" \
      pull_request "$PR_REF" false success true success \
      "$(hulp_fixture "$job" "${resultaat:--}" "$VIER_OK" "$VIER_UIT")"
  done

  # Ontbreekt de job in de needs van de poort, dan leest zijn resultaat als leeg en zou een
  # stilzwijgend verdwenen job groen doorgaan.
  verwacht_poort "$job niet in needs blokkeert" 1 "ontbreekt" \
    pull_request "$PR_REF" false success true success \
    "$(fixture "$VIER_OK" "$VIER_UIT" | grep -v "^$job=")"

  # De andere kant op: een test-deployment krijgt zijn regels op projectniveau, dus daar hoort de job
  # stil te blijven. Draait hij tóch, dan matcht zijn `if` breder dan bedoeld.
  verwacht_poort "een draaiende $job op een push blokkeert" 1 "$job" \
    push "$MAIN" false success true success "$(hulp_fixture "$job" success "$VIER_UIT" "$VIER_OK")"
  verwacht_poort "een draaiende $job zonder uitrol blokkeert" 1 "$job" \
    pull_request "$PR_REF" false success false skipped "$(hulp_fixture "$job" success "$VIER_UIT" "$VIER_UIT")"
done

# --- G. kardinaliteit, op beide assen -------------------------------------------------------------
BOUW='build=success
build-externe-stubs=success
build-contract-bootstrap=success
build-demo-images=success'

# De stille as staat er in elk geval compleet bij. De poort beoordeelt die as eerst; ontbreekt hij,
# dan keurt de poort daar al af met "0 uitrol-jobs gevonden" en bewijst de test niets over de as
# waar het om gaat. De verwachting noemt daarom het getelde aantal, niet alleen het verwachte.
TEST_STIL='deploy-test-uitvraag=skipped
deploy-test-externe-stubs=skipped
deploy-test-magazijnen=skipped
deploy-test-stelselregister=skipped
deploy-test-beheerconsole=skipped'
PREVIEW_STIL='deploy-preview-uitvraag=skipped
deploy-preview-externe-stubs=skipped
deploy-preview-magazijnen=skipped
deploy-preview-stelselregister=skipped
deploy-preview-beheerconsole=skipped'
HULP='preview-klaarzetten=success
preview-afronding=success'

verwacht_poort "nul previews in needs blokkeert" 1 "0 uitrol-jobs gevonden in plaats van 5" \
  pull_request "$PR_REF" false success true success "$TEST_STIL
$HULP
$BOUW"
verwacht_poort "één preview in needs blokkeert" 1 "1 uitrol-jobs gevonden in plaats van 5" \
  pull_request "$PR_REF" false success true success "deploy-preview-uitvraag=success
$TEST_STIL
$HULP
$BOUW"
verwacht_poort "twee previews in needs blokkeert" 1 "2 uitrol-jobs gevonden in plaats van 5" \
  pull_request "$PR_REF" false success true success "deploy-preview-uitvraag=success
deploy-preview-externe-stubs=success
$TEST_STIL
$HULP
$BOUW"
verwacht_poort "drie previews in needs blokkeert" 1 "3 uitrol-jobs gevonden in plaats van 5" \
  pull_request "$PR_REF" false success true success "deploy-preview-uitvraag=success
deploy-preview-externe-stubs=success
deploy-preview-magazijnen=success
$TEST_STIL
$HULP
$BOUW"
# Het geval van de dag dat er een project bijkomt: vier van de vijf jobs op de actieve as.
verwacht_poort "vier previews in needs blokkeert" 1 "4 uitrol-jobs gevonden in plaats van 5" \
  pull_request "$PR_REF" false success true success "deploy-preview-uitvraag=success
deploy-preview-externe-stubs=success
deploy-preview-magazijnen=success
deploy-preview-stelselregister=success
$TEST_STIL
$HULP
$BOUW"
verwacht_poort "zes previews in needs blokkeert" 1 "6 uitrol-jobs gevonden in plaats van 5" \
  pull_request "$PR_REF" false success true success "$(fixture "$VIER_OK" "$VIER_UIT")
deploy-preview-nieuw=success"
verwacht_poort "nul test-deploys in needs blokkeert op een push" 1 "0 uitrol-jobs gevonden in plaats van 5" \
  push "$MAIN" false success true success "$PREVIEW_STIL
$BOUW"
verwacht_poort "drie test-deploys in needs blokkeert op een push" 1 "3 uitrol-jobs gevonden in plaats van 5" \
  push "$MAIN" false success true success "deploy-test-uitvraag=success
deploy-test-externe-stubs=success
deploy-test-magazijnen=success
$PREVIEW_STIL
$BOUW"
verwacht_poort "een ontbrekende stille as blokkeert ook" 1 "0 uitrol-jobs gevonden in plaats van 5" \
  pull_request "$PR_REF" false success true success "deploy-preview-uitvraag=success
deploy-preview-externe-stubs=success
deploy-preview-magazijnen=success
deploy-preview-stelselregister=success
deploy-preview-beheerconsole=success
$HULP
$BOUW"

# --- H. onbruikbare invoer -------------------------------------------------------------------------
for kapot in '' '{oeps' 'null' '[1,2,3]'; do
  rc=0
  uitvoer=$(
    export EVENT=pull_request REF="$PR_REF" CANCELLED=false CHANGES=success DEPLOY=true \
      GATE=success NEEDS="$kapot"
    "$HERE/uitrol-poort.sh" 2>&1
  ) || rc=$?

  if [ "$rc" -ne 0 ] && [[ $uitvoer == *"::error::"* ]]; then
    ok "onbruikbare NEEDS ('$kapot') blokkeert met een annotatie"
  else
    mislukt "onbruikbare NEEDS ('$kapot') gaf rc=$rc zonder ::error::: $(tr '\n' ' ' <<<"$uitvoer")"
  fi
done

rc=0
uitvoer=$(EVENT=pull_request "$HERE/uitrol-poort.sh" 2>&1) || rc=$?

if [ "$rc" -ne 0 ] && [[ $uitvoer == *"::error::"* ]]; then
  ok "ontbrekende omgevingsvariabelen blokkeren met een annotatie"
else
  mislukt "ontbrekende omgeving gaf rc=$rc zonder ::error::: $(tr '\n' ' ' <<<"$uitvoer")"
fi

# --- I. entrypoint ---------------------------------------------------------------------------------
# De workflow draait `.github/scripts/uitrol-poort.sh` zonder `bash` ervoor, en sourcen dekt die
# as niet. Beide richtingen toetsen: een script dat `beoordeel` niet aanroept of dat de exitcode
# wegslikt, levert bij alléén een succes-fixture nog steeds rc=0.
if [ -x "$HERE/uitrol-poort.sh" ]; then
  ok "uitrol-poort.sh is uitvoerbaar"
else
  mislukt "uitrol-poort.sh is niet uitvoerbaar; de workflow roept hem zonder 'bash' aan"
fi

direct() {
  local changes=$1 deploy=$2 previews=$3

  EVENT=pull_request REF="$PR_REF" CANCELLED=false CHANGES="$changes" DEPLOY="$deploy" \
    GATE=success NEEDS="$(needs_json "$(fixture "$previews" "$VIER_UIT")")" \
    "$HERE/uitrol-poort.sh" 2>&1
}

rc=0
uitvoer=$(direct success true "$VIER_OK") || rc=$?

if [ "$rc" = 0 ] && [[ $uitvoer == *"Alle 5 uitrol-jobs geslaagd"* ]]; then
  ok "directe uitvoering velt het positieve oordeel"
else
  mislukt "directe uitvoering gaf rc=$rc zonder verdict: $(tr '\n' ' ' <<<"$uitvoer")"
fi

rc=0
uitvoer=$(direct failure true "$VIER_OK") || rc=$?

if [ "$rc" = 1 ] && [[ $uitvoer == *"::error::"* ]]; then
  ok "directe uitvoering blokkeert en annoteert"
else
  mislukt "directe uitvoering blokkeerde niet: rc=$rc, $(tr '\n' ' ' <<<"$uitvoer")"
fi

if [ -z "$(bash -c "source '$HERE/uitrol-poort.sh'" 2>/dev/null)" ]; then
  ok "sourcen velt geen oordeel"
else
  mislukt "sourcen voert beoordeel uit; de BASH_SOURCE-guard is weg"
fi

# --- J. kruiscontrole met deploy.yml -----------------------------------------------------------------
# De poort leidt zijn resultaten af uit `needs`, dus een uitrol-job die niet in die lijst staat
# valt buiten de beoordeling én buiten de telling. Een fixture-test ziet dat nooit: die kennis
# staat in deploy.yml.
DEPLOY_YML="$REPO_ROOT/.github/workflows/deploy.yml"
poort_needs=$(sed -n '/^  uitrol-poort:/,/^    if:/p' "$DEPLOY_YML" | sed -n 's/^      - //p')
kruis_fouten=$fails

bevat_regel() {
  case $'\n'"$1"$'\n' in
    *$'\n'"$2"$'\n'*) return 0 ;;
    *) return 1 ;;
  esac
}

# Élke job in deploy.yml moet zich classificeren: hij hangt onder de poort, of hij staat hieronder
# als bewust géén uitrol-job. Een allowlist en geen ontdekkingspatroon: wie een job toevoegt, moet
# één van beide kiezen, en dat is een zichtbare regel in de diff in plaats van een stilte.
GEEN_UITROL_JOBS='changes meta build build-externe-stubs build-contract-bootstrap checks-test checks-detekt checks-pins checks-fuzz gate meetgegevens-scraper uitrol-poort'

# De joblijst komt uit een YAML-parser en niet uit een regex. GitHub sluit op YAML-vorm, een regex
# op tekstvorm: een gequoteerde jobnaam, een `#`-commentaar achter de sleutel of een blok-scalar
# levert een job op die GitHub gewoon draait en die het patroon niet ziet.
if ! alle_jobs=$(python3 "$HERE/workflow-jobs.py" --jobs "$DEPLOY_YML"); then
  mislukt "kon de jobs van $DEPLOY_YML niet lezen; deze controle meet niets"
elif [ -z "$alle_jobs" ]; then
  mislukt "geen enkele job gevonden in $DEPLOY_YML; deze controle meet niets"
else
  while IFS= read -r job; do
    case " $GEEN_UITROL_JOBS " in
      *" $job "*) continue ;;
    esac

    bevat_regel "$poort_needs" "$job" \
      || mislukt "job $job staat niet in de needs van uitrol-poort en niet in GEEN_UITROL_JOBS — classificeer hem"
  done <<<"$alle_jobs"

  ok "elke job in deploy.yml hangt onder de uitrol-poort of staat als niet-uitrol geclassificeerd"
fi

# De andere richting: een job die de deploy-actie draait, mag niet in GEEN_UITROL_JOBS staan. Zonder
# deze controle zou de allowlist een uitrol kunnen witwassen. Een lokale reusable workflow wordt
# doorgevolgd — deploy.yml roept er al vier zo aan, dus dat is de vorm die een volgende uitrol-as
# waarschijnlijk krijgt.
if ! uitrol_jobs=$(python3 "$HERE/workflow-jobs.py" --uitrol "$DEPLOY_YML"); then
  mislukt "kon de uitrol-jobs van $DEPLOY_YML niet bepalen; deze controle meet niets"
elif [ -z "$uitrol_jobs" ]; then
  mislukt "geen enkele uitrol-job gevonden in $DEPLOY_YML; deze controle meet niets"
else
  while IFS= read -r job; do
    case " $GEEN_UITROL_JOBS " in
      *" $job "*) mislukt "job $job draait de zad-actions-deploy maar staat in GEEN_UITROL_JOBS" ;;
    esac
  done <<<"$uitrol_jobs"

  ok "geen enkele job met een deploy-stap staat als niet-uitrol geclassificeerd"
fi

# --- de joblezer rechtstreeks -----------------------------------------------------------------
# De vormen die een regex op tekst laat passeren en GitHub gewoon draait. Zonder deze fixtures
# leunt de classificatie hierboven op een lezer die niemand rood kan krijgen.
werkmap=$(mktemp -d)
trap 'rm -rf "$werkmap"' EXIT

lezer_toets() {
  local omschrijving=$1 inhoud=$2 modus=$3 verwacht=$4
  local bestand="$werkmap/wf-$RANDOM.yml" gekregen

  printf '%s\n' "$inhoud" > "$bestand"
  gekregen=$(python3 "$HERE/workflow-jobs.py" "$modus" "$bestand" 2>&1 | tr '\n' ' ' | sed 's/ *$//') || true

  if [ "$gekregen" = "$verwacht" ]; then
    ok "$omschrijving"
  else
    mislukt "$omschrijving
  verwacht: $verwacht
  gekregen: $gekregen"
  fi
}

lezer_toets "een gequoteerde jobnaam is gewoon een job" \
  'jobs:
  "deploy-acceptatie":
    steps:
      - uses: RijksICTGilde/zad-actions/deploy@v1' --jobs 'deploy-acceptatie'

lezer_toets "commentaar achter de jobsleutel verbergt de job niet" \
  'jobs:
  checks-extra: # alleen controles
    steps:
      - uses: RijksICTGilde/zad-actions/deploy@v1' --uitrol 'checks-extra'

lezer_toets "een blok-scalar in uses telt mee" \
  'jobs:
  deploy-blok:
    steps:
      - uses: >-
          RijksICTGilde/zad-actions/deploy@v1' --uitrol 'deploy-blok'

lezer_toets "een anchor-kloon is een eigen job" \
  'jobs:
  deploy-basis: &basis
    steps:
      - uses: RijksICTGilde/zad-actions/deploy@v1
  deploy-kloon: *basis' --uitrol 'deploy-basis deploy-kloon'

# Een reusable workflow uit deze repository draagt de deploy-stap in het ándere bestand; niet
# doorvolgen maakt zo'n uitrol onzichtbaar. Ontbreekt dat bestand, dan is de uitkomst onbekend en
# niet "geen uitrol".
mkdir -p "$werkmap/.github/workflows"
printf 'jobs:\n  rol-uit:\n    steps:\n      - uses: RijksICTGilde/zad-actions/deploy@v1\n' \
  > "$werkmap/.github/workflows/hulp.yml"
printf 'jobs:\n  deploy-via-hulp:\n    uses: ./.github/workflows/hulp.yml\n' \
  > "$werkmap/.github/workflows/hoofd.yml"

lezer_uitvoer=$(python3 "$HERE/workflow-jobs.py" --uitrol "$werkmap/.github/workflows/hoofd.yml" 2>&1 || true)
[ "$lezer_uitvoer" = "deploy-via-hulp" ] \
  && ok "een uitrol via een lokale reusable workflow wordt gevolgd" \
  || mislukt "een uitrol via een reusable workflow blijft onzichtbaar: $lezer_uitvoer"

rm -f "$werkmap/.github/workflows/hulp.yml"
lezer_uitvoer=$(python3 "$HERE/workflow-jobs.py" --uitrol "$werkmap/.github/workflows/hoofd.yml" 2>&1 || true)
grep -q 'bestaat niet' <<<"$lezer_uitvoer" \
  && ok "een ontbrekende reusable workflow meldt dat de uitkomst onbekend is" \
  || mislukt "een ontbrekende reusable workflow gaat door voor 'geen uitrol': $lezer_uitvoer"

# Hier telt de melding, niet de uitkomst: een workflow zonder jobs mag geen lege lijst opleveren
# die als "niets te classificeren" doorgaat.
lezer_bestand="$werkmap/zonder-jobs.yml"
printf 'on: push\n' > "$lezer_bestand"

# Uitvoer eerst vangen: de lezer eindigt hier terecht non-zero, en met `pipefail` zou een pipeline
# naar grep die status overnemen — dan faalt de fixture op de goede uitkomst.
lezer_uitvoer=$(python3 "$HERE/workflow-jobs.py" --jobs "$lezer_bestand" 2>&1 || true)

if grep -q 'bevat geen jobs-blok' <<<"$lezer_uitvoer"; then
  ok "een workflow zonder jobs-blok meldt dat er niets te meten is"
else
  mislukt "een workflow zonder jobs-blok levert geen melding; een lege lijst gaat dan door voor 'niets te classificeren'"
fi

# --- de as-telling ------------------------------------------------------------------------------
for voorvoegsel in deploy-preview- deploy-test-; do
  aantal=$(grep -c "^$voorvoegsel" <<<"$poort_needs" || true)

  [ "$aantal" -eq "$VERWACHT_AANTAL" ] \
    || mislukt "uitrol-poort heeft $aantal needs met voorvoegsel $voorvoegsel, VERWACHT_AANTAL is $VERWACHT_AANTAL"
done

# `changes` en `gate` leveren het oordeel, de bouw-jobs de diagnose; ontbreekt er één, dan leest
# zijn resultaat als leeg.
for job in changes gate build build-externe-stubs build-contract-bootstrap build-demo-images preview-klaarzetten preview-afronding; do
  bevat_regel "$poort_needs" "$job" \
    || mislukt "uitrol-poort heeft $job niet in zijn needs; het resultaat is dan altijd leeg"
done

[ "$fails" -ne "$kruis_fouten" ] \
  || ok "kruiscontrole van de needs met deploy.yml"

# Een stap draait niet meer zodra de run is afgebroken, tenzij zijn `if:` `always()` of
# `cancelled()` noemt. Blijft het oordeel daardoor liggen, dan eindigt de job groen — de job-brede
# `always()` houdt alleen de runner aan, niet de stappen erin.
stap_fouten=$fails

while IFS=$'\t' read -r stap bewaakt; do
  [ "$bewaakt" = 1 ] \
    || mislukt "stap '$stap' van uitrol-poort mist always()/cancelled() en wordt bij een afbreking overgeslagen"
done < <(awk '
  /^  uitrol-poort:/            { job = 1 }
  job && /^    steps:$/         { stappen = 1; next }
  stappen && /^  [a-z]/         { stappen = 0 }
  stappen && /^      - / {
    if (label != "") print label "\t" bewaakt
    label = $0; bewaakt = 0; next
  }
  stappen && /^        if:/ && /(always|cancelled)\(\)/ { bewaakt = 1 }
  END { if (label != "") print label "\t" bewaakt }
' "$DEPLOY_YML")

[ "$fails" -ne "$stap_fouten" ] \
  || ok "elke stap van uitrol-poort overleeft een afbreking"

if [ "$fails" -ne 0 ]; then
  echo "$fails test(s) gefaald." >&2
  exit 1
fi

echo "Alle tests geslaagd."
echo "ASSERTIES=$geslaagd"
