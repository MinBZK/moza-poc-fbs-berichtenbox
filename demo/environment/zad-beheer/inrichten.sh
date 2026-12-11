#!/usr/bin/env bash
# Richt het ZAD-project fb-bva ("FBS Beheer") in: Prometheus, Alertmanager en Grafana voor `test`,
# en de kant van de stelseldiensten die ze nodig hebben. Uitleg: README.md hiernaast.
#
# Gebruik:
#   inrichten.sh <basis> beheer       fb-bva: componenten, env, bestanden, toegang, netwerk naar buiten
#   inrichten.sh <basis> diensten     uitvraag, magazijnen, stelselregister: beheerpoort als tweede
#                                     poort, het eigen token, de netwerkregel naar binnen
#   inrichten.sh <basis> uitrol       deployment test van fb-bva (de images), de netwerkregels voor
#                                     test invullen, en uitrollen: fb-bva helemaal, van de diensten
#                                     alleen test
#
# <basis> heeft per project een map met een .env.zadctl (zadctl en het projecttoken): fb-bva,
# mpfb-8wh, mpfm-w3h, mpfs-rab. De twee geheimen (beheerpoort-token, meldingen-token) staan in een
# eigen map, standaard <basis>/fbs-beheer-geheimen (GEHEIMEN): een token intrekken mag ze niet
# meenemen. Ontbreken ze, dan maakt `beheer` ze aan. Ze komen nooit op het scherm of in een
# argument: zadctl leest ze uit een bestand.
#
# Elke stap is opnieuw te draaien en zet dan dezelfde toestand: wat ontbreekt komt erbij, wat
# afwijkt (env, geheugen, bestanden, images) wordt overschreven. Alle mutaties gaan met
# --no-rollout, zodat een project in één uitrol landt. Een gewijzigde bijlage of env herstart de pod
# via een revisie-bijlage (zie revisie()). `diensten` en `uitrol` weigeren terwijl er een "Deploy
# ZAD" of "Cleanup ZAD preview" loopt (OM vergrendelt op project); BEHEER_FORCEER=1 slaat dat over.

set -euo pipefail
shopt -s inherit_errexit

HIER=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO=$(cd "$HIER/../../.." && pwd)
readonly HIER REPO
readonly ZADCTL=${ZADCTL:-zadctl}
readonly API=https://operations-manager.rig.prd1.gn2.quattro.rijksapps.nl/api
readonly BEHEER=fb-bva
readonly CONSOLE=fb-m6c

readonly SPIEGEL=rcr.rijksapps.nl/dockerhub-rig

# project component app-poort beheerpoort. De project-ids staan ook in prometheus.yml (de namespace).
readonly DIENSTEN=(
  "mpfb-8wh uitvraag 8086 28086"
  "mpfm-w3h magazijna 8090 28090"
  "mpfm-w3h magazijnb 8090 28090"
  "mpfs-rab stelselregister 8094 28094"
)

[ $# -eq 2 ] || { sed -n '5,11p' "$0" >&2; exit 2; }
readonly BASIS=$1 STAP=$2
readonly GEHEIMEN=${GEHEIMEN:-$BASIS/fbs-beheer-geheimen}

WERK=$(mktemp -d)
readonly WERK
trap 'rm -rf "$WERK"' EXIT

# Voor zad-taak-lib.sh.
CURL=curl
fout() {
  echo "::error::$*" >&2

  exit 1
}
# shellcheck source=.github/scripts/zad-taak-lib.sh
. "$REPO/.github/scripts/zad-taak-lib.sh"

map() { echo "$BASIS/$1"; }

zad() {
  local project=$1
  shift
  (cd "$(map "$project")" && "$ZADCTL" --strict -p "$project" "$@" </dev/null 2>&1) | tail -n 3
}

# Voor toevoegen en koppelen: "bestaat al" betekent dat het er van een vorige run staat. Alleen
# hier; bij een wijziging zou datzelfde slikken een oude waarde laten staan.
zad_mag_bestaan() {
  local project=$1 status=0 uitvoer
  shift
  uitvoer=$(cd "$(map "$project")" && "$ZADCTL" --strict -p "$project" "$@" </dev/null 2>&1) || status=$?
  [ -z "$uitvoer" ] || printf '%s\n' "$uitvoer" | tail -n 3

  if [ "$status" -ne 0 ]; then
    case "$uitvoer" in
      *"already exists"* | *"already assigned"* | *"already bound"*) status=0 ;;
    esac
  fi

  return "$status"
}

sleutel_van() { sed -n 's/^ZAD_API_KEY=//p' "$(map "$1")/.env.zadctl"; }

# Een cross-domain-access-regel op projectniveau, met PATCH zodat de bestaande regels blijven staan
# (`service config set` is een PUT over alles). De PATCH is een taak: pas als die klaar is, kan
# `invullen` de regel vinden.
regel() {
  local project=$1 richting=$2 json=$3 header="$WERK/header" antwoord taak
  (umask 077 && printf 'X-API-Key: %s\n' "$(sleutel_van "$project")" > "$header")
  antwoord=$(curl -sS --max-time 30 --fail-with-body -X PATCH -H @"$header" -H 'Content-Type: application/json' \
    "$API/v2/projects/$project/services/cross-domain-access/config/project/$richting?rollout=false" -d "$json") \
    || fout "PATCH $richting op $project geweigerd: $antwoord"
  rm -f "$header"

  taak=$(sed -n 's/.*"task_id"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' <<<"$antwoord" | head -1)
  [ -n "$taak" ] || fout "Geen taak-id in het antwoord op de PATCH op $project: $antwoord"

  zad_wacht_op_taak "$API" "$(sleutel_van "$project")" "$taak" \
    "de uitkomst van de netwerkregel is onbekend" "de netwerkregel staat mogelijk niet" \
    completed failed error cancelled
  [ "$zad_taak_status" = completed ] || fout "Taak $taak ($project, $richting) eindigde als '$zad_taak_status'"

  echo "$project: $richting-regel gezet"
}

# Het geheim in een bestand, één keer aangemaakt; daarna steeds dezelfde waarde.
geheim() {
  local bestand="$GEHEIMEN/$1"
  (umask 077 && mkdir -p "$GEHEIMEN")
  [ -s "$bestand" ] || (umask 077 && openssl rand -hex 32 | tr -d '\n' > "$bestand")
  [ -s "$bestand" ] || fout "Geheim $bestand is leeg of niet aan te maken"
  echo "$bestand"
}

# Env-waarden uit een bestand, per regel: eerst wijzigen, en alleen als de naam nog niet bestaat
# toevoegen. Per regel, want `set` faalt op een nieuwe naam en `add` op een bestaande, elk voor het
# hele verzoek. Een eerdere waarde blijft zo nooit stil staan. De waarden komen niet in de argv.
env_zetten() {
  local project=$1 component=$2 envbestand=$3 regel enkel="$WERK/env-regel"
  while IFS= read -r regel || [ -n "$regel" ]; do
    regel=${regel%$'\r'}
    [[ $regel =~ ^[[:space:]]*(#|$) ]] && continue
    (umask 077 && printf '%s\n' "$regel" > "$enkel")
    zad "$project" --no-rollout env set -c "$component" --env-file "$enkel" --yes \
      || zad "$project" --no-rollout env add -c "$component" --env-file "$enkel" --yes
  done < "$envbestand"
  rm -f "$enkel"
}

# ZAD mount een bijlage met subPath uit een Secret met een vaste naam, en een uitrol met dezelfde
# images herstart geen pod: een gewijzigde config, regel of env zou nooit binnenkomen. Een bijlage
# met de hash van alle invoer in het mount-pad verandert het pod-template, en dan herstart de pod.
revisie() {
  local component=$1 hash bestand="$WERK/revisie-$1"
  shift
  # Per bestand naam en inhoud, zodat inhoud die tussen twee bestanden verschuift ook telt; de
  # basename, zodat de hash niet aan de checkout hangt.
  hash=$(for f; do printf '%s\0' "${f##*/}"; sha256sum < "$f"; done | sha256sum | cut -c1-12)
  printf '%s\n' "$hash" > "$bestand"
  bestand_naar "$component" "revisie-$component" "$bestand" "/etc/fbs-revisie/$hash"
}

env_uit_geheim() {
  local project=$1 component=$2 naam=$3 bestand=$4 envbestand="$WERK/env"
  (umask 077 && printf '%s=%s\n' "$naam" "$(cat "$bestand")" > "$envbestand")
  [ "$(wc -c < "$envbestand")" -gt $(( ${#naam} + 2 )) ] || fout "Lege waarde voor $naam uit $bestand"
  env_zetten "$project" "$component" "$envbestand"
  rm -f "$envbestand"
}

bestand_naar() {
  local component=$1 id=$2 bron=$3 pad=$4
  zad "$BEHEER" --no-rollout attachment assign "$id" -c "$component" --from-file "$bron" \
    --mount-path "$pad" --replace --upsert --yes
}

beheer() {
  local beheertoken meldtoken d f
  beheertoken=$(geheim beheerpoort-token)
  meldtoken=$(geheim meldingen-token)

  # Zonder --no-rollout: daarmee gaf OM op een project zonder deployment "An internal error
  # occurred". Er is dan ook nog niets uit te rollen. Daarna `update`, zodat een gewijzigde limiet
  # ook bij een bestaand component landt.
  zad_mag_bestaan "$BEHEER" component add prometheus --port 9090 --memory-limit 512Mi
  zad_mag_bestaan "$BEHEER" component add alertmanager --port 9093 --memory-limit 128Mi
  zad_mag_bestaan "$BEHEER" component add grafana --port 3000 --memory-limit 256Mi
  zad "$BEHEER" --no-rollout component update prometheus --memory-limit 512Mi --yes
  zad "$BEHEER" --no-rollout component update alertmanager --memory-limit 128Mi --yes
  zad "$BEHEER" --no-rollout component update grafana --memory-limit 256Mi --yes
  env_zetten "$BEHEER" grafana "$HIER/grafana.env"

  bestand_naar prometheus prometheus-config "$HIER/prometheus.yml" /etc/prometheus/prometheus.yml
  bestand_naar prometheus beheerpoort-token "$beheertoken" /etc/prometheus/beheerpoort-token
  bestand_naar prometheus regels-hartslag "$HIER/hartslag.yml" /etc/prometheus/regels-zad/hartslag.yml
  for f in "$REPO"/beheer/meldingen/*.yml; do
    [ "$(basename "$f")" = toetsen.yml ] && continue
    bestand_naar prometheus "regels-$(basename "$f" .yml)" "$f" "/etc/prometheus/regels/$(basename "$f")"
  done
  bestand_naar alertmanager alertmanager-config "$HIER/alertmanager.yml" /etc/alertmanager/alertmanager.yml
  bestand_naar alertmanager meldingen-token "$meldtoken" /etc/alertmanager/meldingen-token
  bestand_naar grafana grafana-datasource "$HIER/grafana-datasource.yml" /etc/grafana/provisioning/datasources/fbs.yml
  bestand_naar grafana grafana-dashboards "$HIER/grafana-dashboards.yml" /etc/grafana/provisioning/dashboards/fbs.yml
  for d in "$REPO"/beheer/dashboards/*.json; do
    bestand_naar grafana "dashboard-$(basename "$d" .json)" "$d" "/etc/fbs-dashboards/$(basename "$d")"
  done

  local -a regels_bestanden=()
  for f in "$REPO"/beheer/meldingen/*.yml; do
    [ "$(basename "$f")" = toetsen.yml ] || regels_bestanden+=("$f")
  done
  revisie prometheus "$HIER/prometheus.yml" "$HIER/hartslag.yml" "$beheertoken" "${regels_bestanden[@]}"
  revisie alertmanager "$HIER/alertmanager.yml" "$meldtoken"
  revisie grafana "$HIER/grafana.env" "$HIER/grafana-datasource.yml" "$HIER/grafana-dashboards.yml" "$REPO"/beheer/dashboards/*.json

  zad "$BEHEER" --no-rollout service config set health-check -c prometheus \
    --set scheme=http --set port=9090 --set liveness-path=/-/healthy --set readiness-path=/-/ready
  zad "$BEHEER" --no-rollout service config set health-check -c alertmanager \
    --set scheme=http --set port=9093 --set liveness-path=/-/healthy --set readiness-path=/-/ready
  zad "$BEHEER" --no-rollout service config set health-check -c grafana \
    --set scheme=http --set port=3000 --set liveness-path=/api/health --set readiness-path=/api/health

  # Grafana achter de inlogmuur van ZAD: iedereen met een rijksaccount. Prometheus níet: met de muur
  # publiceert de Service alleen de poort van de oauth2-proxy (4180), en dan bereikt Grafana
  # test-prometheus:9090 niet meer. Prometheus heeft dus geen publiek adres; `up` en de regels staan in
  # Grafana.
  zad_mag_bestaan "$BEHEER" --no-rollout service add keycloak
  zad "$BEHEER" --no-rollout service config set keycloak --set 'restrict-access.enabled=false'
  zad_mag_bestaan "$BEHEER" --no-rollout service add authorization-wall
  zad_mag_bestaan "$BEHEER" --no-rollout service assign publish-on-web -c grafana
  zad_mag_bestaan "$BEHEER" --no-rollout service assign authorization-wall -c grafana

  # De TSDB op een volume: de image schrijft /prometheus als `nobody`, en op ZAD draait de pod met
  # een andere UID ("open /prometheus/queries.active: permission denied"). Het volume is wel
  # schrijfbaar, en houdt de meetgegevens vast over een herstart heen. De omvang: zie README.md.
  zad_mag_bestaan "$BEHEER" --no-rollout service persistent-storage add tsdb -c prometheus --size 1Gi --mount-path /prometheus
  # Om dezelfde reden voor Alertmanager: zijn stand (silences, wat al gemeld is) in /alertmanager.
  zad_mag_bestaan "$BEHEER" --no-rollout service persistent-storage add stand -c alertmanager --size 100Mi --mount-path /alertmanager

  # Naar buiten: Prometheus naar elke beheerpoort, Alertmanager naar de console.
  local regels="" project component poort beheerpoort
  for d in "${DIENSTEN[@]}"; do
    read -r project component poort beheerpoort <<<"$d"
    regels+="{\"name\":\"beheer-naar-$component\",\"from\":{\"component\":\"prometheus\"},\"to\":{\"project\":\"$project\",\"component\":\"$component\",\"port\":$beheerpoort}},"
  done
  regels+="{\"name\":\"meldingen-naar-beheerconsole\",\"from\":{\"component\":\"alertmanager\"},\"to\":{\"project\":\"$CONSOLE\",\"component\":\"beheerconsole\",\"port\":28093}}"
  regel "$BEHEER" outbound "{\"add\":[$regels]}"
}

diensten() {
  local beheertoken d project component poort beheerpoort
  geen_lopende_uitrol
  beheertoken=$(geheim beheerpoort-token)

  for d in "${DIENSTEN[@]}"; do
    read -r project component poort beheerpoort <<<"$d"
    # De app-poort eerst: alleen de eerste poort krijgt de publieke route.
    zad "$project" --no-rollout component update "$component" --ports "$poort" --ports "$beheerpoort" --yes
    env_uit_geheim "$project" "$component" BEHEERPOORT_EXTRA_TOKEN "$beheertoken"
    regel "$project" inbound \
      "{\"add\":[{\"name\":\"beheer-naar-$component\",\"to\":{\"component\":\"$component\",\"port\":$beheerpoort},\"from\":{\"project\":\"$BEHEER\",\"component\":\"prometheus\"}}]}"
  done
}

# Een regel op projectniveau noemt geen peer-deployment; voor `test` vult cross-domain-preview.sh
# hem in (dezelfde route als bij de previews), alle regels van een project in één patch.
invullen() {
  local project=$1 richting=$2
  shift 2
  (
    set -a
    # shellcheck disable=SC1090,SC1091
    . "$(map "$project")/.env.zadctl"
    set +a
    ZAD_ROLLOUT=false "$REPO/.github/scripts/cross-domain-preview.sh" zet "$project" test "$richting" "$@"
  )
}

# OM vergrendelt op project: een refresh naast een lopende deploy neemt diens wachtstap over.
geen_lopende_uitrol() {
  [ "${BEHEER_FORCEER:-0}" = 1 ] && return 0

  local workflow aantal
  for workflow in "Deploy ZAD" "Cleanup ZAD preview"; do
    aantal=$(gh run list --repo MinBZK/moza-poc-fbs-berichtenbox --workflow "$workflow" --limit 20 \
      --json status --jq '[.[] | select(.status != "completed")] | length') \
      || fout "Kon niet nagaan of '$workflow' loopt (gh run list faalde); BEHEER_FORCEER=1 slaat de controle over."
    [ "$aantal" = 0 ] || fout "'$workflow' loopt of staat in de wachtrij ($aantal); wacht tot die klaar is."
  done
}

# De pin uit compose.yaml, waar Dependabot hem bijwerkt, met de spiegel van ZAD als register.
spiegel_image() {
  local ref
  ref=$("$REPO/.github/scripts/compose-image.sh" "docker.io/$1")
  echo "$SPIEGEL/${ref#docker.io/}"
}

uitrol() {
  local manifest="$WERK/manifest.yml" d project component poort beheerpoort
  local prometheus_image alertmanager_image grafana_image
  local -A per_project=()
  geen_lopende_uitrol

  prometheus_image=$(spiegel_image prom/prometheus)
  alertmanager_image=$(spiegel_image prom/alertmanager)
  grafana_image=$(spiegel_image grafana/grafana)

  cat > "$manifest" <<EOF
components:
  - name: prometheus
    image: $prometheus_image
  - name: alertmanager
    image: $alertmanager_image
  - name: grafana
    image: $grafana_image
EOF
  # Een upsert: een nieuwe pin landt ook bij een bestaande deployment.
  zad "$BEHEER" --no-rollout deployment create test -f "$manifest"

  for d in "${DIENSTEN[@]}"; do
    read -r project component poort beheerpoort <<<"$d"
    per_project[$project]+="beheer-naar-$component "
  done
  for project in "${!per_project[@]}"; do
    # shellcheck disable=SC2086
    invullen "$project" inbound ${per_project[$project]}
  done
  # shellcheck disable=SC2046
  invullen "$BEHEER" outbound $(printf 'beheer-naar-%s ' uitvraag magazijna magazijnb stelselregister) meldingen-naar-beheerconsole

  # Opnieuw: het invullen hierboven kan minuten duren, en een merge in die tijd start een uitrol.
  geen_lopende_uitrol
  zad "$BEHEER" project refresh
  # Van de diensten alleen test: een projectrefresh zou elke preview opnieuw uitrollen.
  for project in "${!per_project[@]}"; do
    geen_lopende_uitrol
    zad "$project" deployment refresh test
  done
}

case "$STAP" in
  beheer | diensten | uitrol) "$STAP" ;;
  *) sed -n '5,11p' "$0" >&2; exit 2 ;;
esac
