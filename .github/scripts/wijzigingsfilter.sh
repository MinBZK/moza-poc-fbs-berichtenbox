#!/usr/bin/env bash
# Bepaalt uit de bestandenlijst van een PR wát er moet draaien: code-checks, bouwen en uitrollen,
# de test-scope en de fuzz-ronde. Eén plek voor die vier vragen, want ze werden op vier plekken
# los beantwoord (deploy.yml, test.yml, detekt.yml, cflite_pr.yml) met dezelfde patronen. Op een
# PR naar main draait alleen de detectie van deploy.yml, dus een eenzijdige wijziging elders had
# daar geen effect en viel niet op — precies de drift die dit script onmogelijk maakt.
#
# Contract: uitkomsten (`sleutel=waarde`, exact vier regels) op stdout, diagnostiek op stderr.
# De aanroeper controleert dat er vier geldige regels uitkwamen en valt anders terug op alles
# draaien; zie de `run:`-stap in de aanroepende workflows.
#
# Fail-safe is de kern: een overgeslagen job rapporteert 'skipped' en dat telt als succes voor
# branch protection. Elke twijfel — geen PR-context, onbereikbare API, lege lijst, grep-fout —
# valt daarom terug op draaien, nooit op overslaan.
set -euo pipefail

# Raakt code noch uitrol: documentatie en repo-meta. Basis voor beide uitsluitingsfilters
# hieronder, zodat een nieuw meta-bestand op één plek landt.
#
# Meta-bestanden zonder eigen categorie horen hier net zo goed als documentatie: zonder
# `^\.gitignore$` kocht een PR met alleen die regel plus wat documentatie de volledige keten —
# twee testruns, detekt, vier images en drie previews.
# `.claude/` hoort hier ondanks dat het uitvoerbare hooks bevat: die draaien op een
# ontwikkelmachine, niet in CI, en geen enkele check in deze keten dekt ze. Draaien levert er dus
# niets over op; review is daar de maatregel.
# `tools/adr-lint/` pint de ADR-linter voor ontwikkelaars; geen workflow draait hem. Zonder deze
# uitsluiting kocht elke Dependabot-bump van die lockfile de volledige keten met drie previews.
# `charts/` is de Helm-chart voor clusters buiten ZAD: geen Maven-module, geen image, geen
# ZAD-component. ci-scripts.yml toetst hem op elke PR, zonder dit filter.
NIET_CODE='^docs/|\.md$|^\.claude/|^\.github/ISSUE_TEMPLATE/|^\.github/dependabot\.yml$|^\.editorconfig$|^\.gitignore$|^LICENSE$|^apis\.json$|^tools/adr-lint/|^charts/'

# Workflows waarvoor een preview geen bewijs oplevert. Los van NIET_DEPLOYBAAR omdat de unittests
# deze lijst tegen de schijf kruiscontroleren: elke naam moet bestaan, en elke workflow op schijf
# moet óf hier staan óf in UITROL_RELEVANT. Zo dwingt een nieuwe workflow een expliciete keuze af
# in plaats van stilzwijgend drie previews per PR te kosten.
#
# cleanup-preview.yml hoort hier omdat zijn PR-versie nóóit draait: die workflow hangt aan
# `pull_request_target` en gebruikt dus altijd de versie op de default branch. Voor preview-resten.yml
# geldt hetzelfde: die draait op een rooster of handmatig, en dus vanaf main. deploy.yml hoort er
# juist NIET bij — dat bestand bepaalt de uitrol zelf, dus daar is de preview het enige bewijs dat
# de wijziging klopt (een pin-bump van de zad-actions is een wijziging aan dát bestand).
GEEN_PREVIEW_WORKFLOWS='test|detekt|codeql|scorecard|architecture|pin-consistency|cflite_pr|cflite_batch|cflite_cron|fsc-harness-overlays|fuzz-base-image|portaal-pin|ci-scripts|cleanup-preview|preview-resten'

# shellcheck disable=SC2034  # alleen door de kruiscontrole in test-wijzigingsfilter.sh gelezen
UITROL_RELEVANT='deploy'

# De delen van demo/ die buiten de uitrolpoort vallen. Nadrukkelijk niet "die geen image voeden":
# het contract-bootstrap-image komt uit demo/environment/, maar hangt in deploy.yml aan `run` en
# niet aan `deploy` — een wijziging daar bouwt het dus nog steeds.
#
# demo/demo-console/ stond hier tot de console een component van `test` werd. Nu rolt hij mee met
# de keten, previews inbegrepen, dus een consolewijziging hóórt een preview te kopen: anders draait
# de preview een console van een oudere tag en bewijst hij niets over de wijziging. Dat is de dure
# kant van de afweging — een console-PR kost twee jib-builds, de stubs en drie previews — en
# bewust gekozen boven een preview die stil achterloopt.
#
# Bewust per pad opgesomd en niet als kaal `^demo/`: onder demo/ staan Maven-modules, en zo'n
# module kan een eigen image en ZAD-component hebben. Een kale `^demo/`-uitsluiting zou die
# imagebuild overslaan, en dat faalt stil — een overgeslagen job telt als succes voor branch
# protection. demo/magazijn-simulator/ ging dezelfde kant op: eigen image, eigen ZAD-component, dus
# ook buiten deze uitsluiting.
#
# De opsomming staat aan de veilige kant van zijn eigen veroudering: een demo-onderdeel dat hier
# ontbreekt valt uit de uitsluiting en kost een overbodige build. Andersom — een allowlist van
# paden die wél een image voeden — zou een vergeten pad juist een overgeslagen build opleveren, en
# dat is precies de stille faalwijze die dit script moet uitsluiten.
#
# Alleen shellscripts direct onder demo/, en niet meer elk script: genereer-magazijnen.py schrijft de
# ondernemer-stubs die in het fbs-demo-profiel-image gebakken worden. Een wijziging aan de fan-out
# hoort dus een preview te kopen — anders draait die preview een stub van een oudere tag en bewijst
# de groene check niets over de wijziging.
#
# demo/lib/ bevat de modus-keuze van de lokale opstellingen (gesourcet door demo/up.sh en de
# FSC-peer-harnessen); geen image leest hem.
#
# De compose-overlays voor podman en het portaal leest alleen de lokale stack; de deploy leest
# compose.yaml zelf (de pin van de berichtenbox op ZAD) en dat bestand valt hier dus níet onder.
# Ze tellen ook voor de testscope als demo (BUITEN_DEMO hieronder).
LOKALE_OVERLAYS='^compose\.(podman|portaal)[^/]*\.yaml$'
#
# demo/generated/ staat er niet bij: die map is gitignored en haalt dus nooit een bestandenlijst.
DEMO_BUITEN_UITROLPOORT="^demo/environment/|^demo/lib/|^demo/beheer/|^demo/[^/]*\\.sh\$|$LOKALE_OVERLAYS"

# Raakt de uitgerolde applicatie niet. Strenger dan NIET_CODE, want dit is de enige post die
# échte clustercapaciteit kost (pods, volumes, ingress) in plaats van alleen runnertijd.
# Uitgesloten: de Bruno-collectie, de dashboards en alertregels in beheer/ (die laadt een
# Prometheus of Grafana, geen pod; BeheerbestandenTest toetst ze wel), de niet-uitgerolde delen van
# demo/, de fuzz-configuratie, de CI-scripts en de workflows uit GEEN_PREVIEW_WORKFLOWS. Zonder dat filter kostte een PR aan
# bijvoorbeeld de fuzz-configuratie tóch twee jib-builds plus drie previews — uitrollen van een
# image dat per definitie gelijk is aan main.
#
# Het contract-bootstrap-image wordt op een PR beproefd door fsc-harness-overlays.yml en pas
# uitgerold op push naar main. Een uitzondering hier zou de hele deploy-keten (twee jib-images, de
# stubs en drie previews) openzetten voor een wijziging die daar niets mee te maken heeft.
NIET_DEPLOYBAAR="$NIET_CODE|^bruno/|^beheer/|$DEMO_BUITEN_UITROLPOORT|^\.clusterfuzzlite/|^\.github/scripts/|^\.github/workflows/($GEEN_PREVIEW_WORKFLOWS)\.yml\$"

# Raakt de PR niets buiten demo/ en de lokale compose-overlays, dan hoeven berichtenmagazijn, berichtenuitvraag en de libraries
# niet mee gebouwd en getest te worden. `-am` trekt bovendien op wat een demo-module wél uit het
# stelsel gebruikt, dus die kant blijft gedekt. Dat een demo-module níets uit de reactor gebruikt is
# geen gegarandeerde eigenschap; die richting bewaakt vandaag niets.
BUITEN_DEMO="$NIET_CODE|^demo/|$LOKALE_OVERLAYS"

# Allowlist in plaats van een uitsluiting: alleen bronnen die de fuzz-doelen of hun build raken.
# Wordt gecombineerd met de code-uitkomst, anders koopt een README onder services/ een volledige
# fuzz-ronde terwijl de rest van de keten terecht besluit dat er geen code wijzigde.
FUZZ_RELEVANT='^libraries/|^services/|^pom\.xml$|^\.clusterfuzzlite/'

# `grep` geeft 1 bij geen match en 2 bij een echte fout; alleen 1 mag tot overslaan leiden, want
# een overgeslagen job telt als succes in de required checks. Een echte fout valt daarom terug op
# wél draaien — bij een uitsluitingsfilter (`-vE`) én bij de allowlist (`-E`) is `return 0` de
# draaien-kant.
#
# Herestring in plaats van een pipe: `grep -q` sluit de pipe bij de eerste match, en met
# `pipefail` promoveert die SIGPIPE tot een mislukte pipeline — waarna het filter stilzwijgend zou
# besluiten dat er niets te doen valt.
grep_fail_safe() {
  local bestanden=$1
  shift

  local rc=0
  grep -q "$@" <<<"$bestanden" || rc=$?

  case "$rc" in
    0) return 0 ;;
    1) return 1 ;;
    *)
      echo "::warning::Filter kon niet beoordelen (grep rc=$rc) — uitkomst fail-safe op draaien." >&2
      return 0
      ;;
  esac
}

# Alles aan: geen PR-bestandenlijst om tegen af te zetten (push naar main, workflow_dispatch), of
# een lijst die niet op te halen of leeg is. $1 = 'true' voor een PR zonder uitrol (bot of draft);
# dan valt alléén het uitrollen af.
alles_aan() {
  local zonder_uitrol=${1:-false}

  echo "run=true"

  if [ "$zonder_uitrol" = "true" ]; then
    echo "deploy=false"
  else
    echo "deploy=true"
  fi

  echo "demo-only=false"
  echo "fuzz=true"
}

# $2 = 'true' voor een PR zonder uitrol (bot of draft): dan valt alléén het uitrollen af.
classificeer() {
  local bestanden=$1
  local zonder_uitrol=${2:-false}

  # Leeg betekent "niets vastgesteld", niet "niets te doen". De uitsluitingsfilters vallen daar
  # vanzelf op draaien, de allowlist voor fuzz juist niet — vandaar deze expliciete tak, zodat
  # alle vier de uitkomsten dezelfde kant op vallen.
  if [ -z "$bestanden" ]; then
    echo "::warning::Lege bestandenlijst — niets vastgesteld, alles draait fail-safe." >&2
    alles_aan "$zonder_uitrol"

    return 0
  fi

  local code=false

  if grep_fail_safe "$bestanden" -vE "$NIET_CODE"; then
    code=true
    echo "run=true"
  else
    echo "Alleen documentatie en repo-meta gewijzigd — code-checks en deploy overgeslagen." >&2
    echo "run=false"
  fi

  local deploy=false

  if [ "$zonder_uitrol" = "true" ]; then
    echo "deploy=false"
  elif grep_fail_safe "$bestanden" -vE "$NIET_DEPLOYBAAR"; then
    deploy=true
    echo "deploy=true"
  else
    echo "Geen wijziging die de images of de uitrol raakt — bouwen en deployen overgeslagen." >&2
    echo "deploy=false"
  fi

  # `demo-only` scopet de test-job naar de demo-modules; `deploy` rolt previews uit van de twee
  # services. Die twee mogen nooit samen aanstaan: de uitrolpoort accepteert een geslaagde
  # test-check, en bij een demo-only-run zijn die services in díe run niet getest. De uitrol zou
  # dan ongetoetste code dragen zonder dat er iets roods verschijnt.
  #
  # Een demo-module met een eigen image (uitzondering op DEMO_BUITEN_UITROLPOORT) valt dus terug op de
  # volle test-scope. Dat is de dure maar juiste kant: wat uitgerold wordt, hoort getest te zijn.
  if grep_fail_safe "$bestanden" -vE "$BUITEN_DEMO"; then
    echo "demo-only=false"
  elif [ "$deploy" = "true" ]; then
    echo "Uitsluitend demo/ geraakt, maar de wijziging raakt de uitrol — volle test-scope." >&2
    echo "demo-only=false"
  else
    echo "Uitsluitend demo/ geraakt — test-job scoped naar de demo-modules." >&2
    echo "demo-only=true"
  fi

  if [ "$code" = "true" ] && grep_fail_safe "$bestanden" -E "$FUZZ_RELEVANT"; then
    echo "fuzz=true"
  else
    echo "Geen fuzz-relevante codewijzigingen — fuzzing overgeslagen." >&2
    echo "fuzz=false"
  fi
}

main() {
  # De merge queue toetst de PR opnieuw, nu bovenop de actuele main en de PR's die vóór hem in de
  # rij staan — dus altijd de volle code-checks, ongeacht welke bestanden de PR zelf raakt. Wat al
  # op de PR bewezen is en aan die PR vastzit, valt af: de preview (er is geen PR-nummer om een
  # `pr-<n>` aan te hangen) en de fuzz-ronde (`code-change`-modus fuzzt de diff van de PR, die
  # hier niet bestaat). Er staat geen PR-lijst om af te wegen, dus ook geen `gh`-aanroep.
  if [ "${EVENT:-}" = "merge_group" ]; then
    echo "run=true"
    echo "deploy=false"
    echo "demo-only=false"
    echo "fuzz=false"

    return 0
  fi

  if [ "${EVENT:-}" != "pull_request" ]; then
    alles_aan

    return 0
  fi

  local zonder_uitrol=false

  # Het type komt van GitHub zelf (enum), niet uit door de indiener bepaalde tekst.
  if [ "${PR_AUTHOR_TYPE:-}" = "Bot" ]; then
    # Luid loggen: een overgeslagen deploy laat de required checks 'skipped' (= succes)
    # rapporteren, dus een onterechte overslag moet in de run-samenvatting zichtbaar zijn.
    # Alleen het uitrollen valt af — zad-actions weigert een bot-PR zelf (`skip-bot-prs`), dus de
    # preview komt er toch niet en de images zouden nooit een pod bereiken. De code-checks draaien
    # wél: een dependency-bump hoort getoetst te worden, en welke checks nodig zijn volgt uit
    # dezelfde bestandsanalyse als bij een gewone PR.
    echo "::notice::PR van een bot — zad-actions deployt die niet, dus bouwen we ook niet." >&2
    zonder_uitrol=true
  fi

  # Een draft-PR krijgt geen preview: bij veel gelijktijdige PR's bekijkt niemand ze allemaal, en elke
  # preview kost drie deployments aan clustercapaciteit. `ready_for_review` start een nieuwe run op
  # dezelfde commit, en die rolt alsnog uit. Alleen de letterlijke `true` schakelt uit, zodat een
  # ontbrekende of onverwachte waarde op uitrollen valt.
  #
  # De overgeslagen previewchecks tellen op de draft als succes. Dat laat geen ongetoetste merge
  # door: GitHub merget geen draft, en de run van `ready_for_review` vervangt die checks.
  if [ "${PR_DRAFT:-}" = "true" ]; then
    echo "::notice::Draft-PR — geen preview; die volgt zodra de PR ready for review is." >&2
    zonder_uitrol=true
  fi

  local bestanden
  if ! bestanden=$(gh api --paginate "repos/${REPO:-}/pulls/${PR:-}/files" --jq '.[].filename'); then
    echo "::warning::Kon gewijzigde bestanden niet ophalen — alles draait fail-safe." >&2
    alles_aan "$zonder_uitrol"

    return 0
  fi

  echo "Gewijzigde bestanden:" >&2
  printf '%s\n' "$bestanden" >&2

  classificeer "$bestanden" "$zonder_uitrol"
}

# Alleen uitvoeren bij directe aanroep, zodat de unittests de functies kunnen sourcen.
if [ "${BASH_SOURCE[0]}" = "$0" ]; then
  main "$@"
fi
