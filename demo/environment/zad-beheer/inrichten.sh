#!/usr/bin/env bash
# Richt het ZAD-project fb-bva ("FBS Beheer") in: Prometheus, Alertmanager en Grafana voor `test`,
# en de kant van de stelseldiensten die ze nodig hebben. Uitleg: README.md hiernaast.
#
# Gebruik:
#   inrichten.sh <basis> beheer       fb-bva: componenten, bestanden, toegang, netwerk naar buiten
#   inrichten.sh <basis> diensten     uitvraag, magazijnen, stelselregister: beheerpoort als tweede
#                                     poort, het eigen token, de netwerkregel naar binnen
#   inrichten.sh <basis> uitrol       per project één `project refresh`
#
# <basis> heeft per project een map met een .env.zadctl (zadctl en het projecttoken): fbs-beheer
# voor fb-bva, en mpfb-8wh, mpfm-w3h, mpfs-rab. In fbs-beheer staan ook de twee geheimen,
# beheerpoort-token en meldingen-token; ontbreken ze, dan maakt `beheer` ze aan. Ze komen nooit
# op het scherm of in een argument: zadctl leest ze uit een bestand.
#
# Elke stap is opnieuw te draaien: wat er al staat, wordt overgeslagen of overschreven met dezelfde
# waarde. Alle mutaties gaan met --no-rollout, zodat een project in één `uitrol` landt; zo laat een
# onderbroken netwerk geen half uitgerold project achter.

set -euo pipefail

HIER=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO=$(cd "$HIER/../../.." && pwd)
readonly HIER REPO
readonly ZADCTL=${ZADCTL:-zadctl}
readonly API=https://operations-manager.rig.prd1.gn2.quattro.rijksapps.nl/api
readonly BEHEER=fb-bva

readonly SPIEGEL=rcr.rijksapps.nl/dockerhub-rig
readonly PROMETHEUS_IMAGE=$SPIEGEL/prom/prometheus:v3.5.0@sha256:63805ebb8d2b3920190daf1cb14a60871b16fd38bed42b857a3182bc621f4996
readonly ALERTMANAGER_IMAGE=$SPIEGEL/prom/alertmanager:v0.28.1@sha256:27c475db5fb156cab31d5c18a4251ac7ed567746a2483ff264516437a39b15ba
readonly GRAFANA_IMAGE=$SPIEGEL/grafana/grafana:12.1.1@sha256:a1701c2180249361737a99a01bc770db39381640e4d631825d38ff4535efa47d

# project component app-poort beheerpoort
readonly DIENSTEN=(
  "mpfb-8wh uitvraag 8086 28086"
  "mpfm-w3h magazijna 8090 28090"
  "mpfm-w3h magazijnb 8090 28090"
  "mpfs-rab stelselregister 8094 28094"
)

[ $# -eq 2 ] || { sed -n '5,10p' "$0" >&2; exit 2; }
readonly BASIS=$1 STAP=$2

map() { if [ "$1" = "$BEHEER" ]; then echo "$BASIS/fbs-beheer"; else echo "$BASIS/$1"; fi; }

# zadctl in de map van het project. "Bestaat al" bij toevoegen of koppelen is geen fout: dan stond
# het er van een vorige run.
zad() {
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

# Een cross-domain-access-regel op projectniveau, met PATCH zodat de bestaande regels blijven staan
# (`service config set` is een PUT over alles). De sleutel komt uit .env.zadctl, via een header-bestand.
regel() {
  local project=$1 richting=$2 json=$3 sleutel antwoord
  sleutel=$(mktemp)
  # shellcheck disable=SC2064
  trap "rm -f '$sleutel'" RETURN
  sed -n 's/^ZAD_API_KEY=/X-API-Key: /p' "$(map "$project")/.env.zadctl" > "$sleutel"
  antwoord=$(curl -sS --fail-with-body -X PATCH -H @"$sleutel" -H 'Content-Type: application/json' \
    "$API/v2/projects/$project/services/cross-domain-access/config/project/$richting?rollout=false" -d "$json") || {
      echo "PATCH $richting op $project geweigerd: $antwoord" >&2
      return 1
    }
  echo "$project: $richting-regel gezet"
}

# Het geheim in een bestand, één keer aangemaakt; daarna steeds dezelfde waarde.
geheim() {
  local bestand="$BASIS/fbs-beheer/$1"
  [ -s "$bestand" ] || (umask 077 && openssl rand -hex 32 | tr -d '\n' > "$bestand")
  echo "$bestand"
}

# Een env-waarde uit een bestand, als toevoeging of als wijziging; de waarde komt niet in de argv.
env_uit_bestand() {
  local project=$1 component=$2 naam=$3 bestand=$4 envbestand
  envbestand=$(mktemp)
  # shellcheck disable=SC2064
  trap "rm -f '$envbestand'" RETURN
  (umask 077 && printf '%s=%s\n' "$naam" "$(cat "$bestand")" > "$envbestand")
  zad "$project" --no-rollout env add -c "$component" --env-file "$envbestand" --yes \
    || zad "$project" --no-rollout env set -c "$component" --env-file "$envbestand" --yes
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
  # occurred". Er is dan ook nog niets uit te rollen.
  zad "$BEHEER" component add prometheus --port 9090 --memory-limit 512Mi
  zad "$BEHEER" component add alertmanager --port 9093 --memory-limit 128Mi
  zad "$BEHEER" component add grafana --port 3000 --memory-limit 256Mi \
    -e GF_AUTH_ANONYMOUS_ENABLED=true -e GF_AUTH_ANONYMOUS_ORG_ROLE=Viewer \
    -e GF_AUTH_DISABLE_LOGIN_FORM=true -e GF_AUTH_BASIC_ENABLED=false \
    -e GF_PLUGINS_PLUGIN_ADMIN_ENABLED=false -e GF_PLUGINS_PREINSTALL_DISABLED=true \
    -e GF_PLUGINS_PUBLIC_KEY_RETRIEVAL_DISABLED=true -e GF_SECURITY_DISABLE_GRAVATAR=true \
    -e GF_ANALYTICS_REPORTING_ENABLED=false -e GF_ANALYTICS_CHECK_FOR_UPDATES=false \
    -e GF_ANALYTICS_CHECK_FOR_PLUGIN_UPDATES=false -e GF_NEWS_NEWS_FEED_ENABLED=false \
    -e GF_GRAFANA_COM_URL=http://127.0.0.1:9 -e GF_GRAFANA_COM_API_URL=http://127.0.0.1:9/api \
    -e GF_DASHBOARDS_DEFAULT_HOME_DASHBOARD_PATH=/etc/fbs-dashboards/berichtenmagazijn.json

  bestand_naar prometheus prometheus-config "$HIER/prometheus.yml" /etc/prometheus/prometheus.yml
  bestand_naar prometheus beheerpoort-token "$beheertoken" /etc/prometheus/beheerpoort-token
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

  zad "$BEHEER" --no-rollout service config set health-check -c prometheus \
    --set scheme=http --set port=9090 --set liveness-path=/-/healthy --set readiness-path=/-/ready
  zad "$BEHEER" --no-rollout service config set health-check -c alertmanager \
    --set scheme=http --set port=9093 --set liveness-path=/-/healthy --set readiness-path=/-/ready
  zad "$BEHEER" --no-rollout service config set health-check -c grafana \
    --set scheme=http --set port=3000 --set liveness-path=/api/health --set readiness-path=/api/health

  # Grafana achter de inlogmuur van ZAD: iedereen met een rijksaccount, dan anoniem alleen-lezen.
  zad "$BEHEER" --no-rollout service add keycloak
  zad "$BEHEER" --no-rollout service config set keycloak --set 'restrict-access.enabled=false'
  zad "$BEHEER" --no-rollout service add authorization-wall
  zad "$BEHEER" --no-rollout service assign publish-on-web -c grafana
  zad "$BEHEER" --no-rollout service assign authorization-wall -c grafana
  # Prometheus ook, voor /targets en /alerts: achter dezelfde muur.
  zad "$BEHEER" --no-rollout service assign publish-on-web -c prometheus
  zad "$BEHEER" --no-rollout service assign authorization-wall -c prometheus

  # De TSDB op een volume: de image schrijft /prometheus als `nobody`, en op ZAD draait de pod met
  # een andere UID ("open /prometheus/queries.active: permission denied"). Het volume is wel
  # schrijfbaar, en houdt de meetgegevens bovendien vast over een herstart heen.
  zad "$BEHEER" --no-rollout service persistent-storage add tsdb -c prometheus --size 1Gi --mount-path /prometheus

  # Naar buiten: Prometheus naar elke beheerpoort, Alertmanager naar de console.
  local regels="" project component poort beheerpoort
  for d in "${DIENSTEN[@]}"; do
    read -r project component poort beheerpoort <<<"$d"
    regels+="{\"name\":\"beheer-naar-$component\",\"from\":{\"component\":\"prometheus\"},\"to\":{\"project\":\"$project\",\"component\":\"$component\",\"port\":$beheerpoort}},"
  done
  regels+='{"name":"meldingen-naar-beheerconsole","from":{"component":"alertmanager"},"to":{"project":"fb-m6c","component":"beheerconsole","port":8093}}'
  regel "$BEHEER" outbound "{\"add\":[$regels]}"
}

diensten() {
  local beheertoken d project component poort beheerpoort
  beheertoken=$(geheim beheerpoort-token)

  for d in "${DIENSTEN[@]}"; do
    read -r project component poort beheerpoort <<<"$d"
    # De app-poort eerst: alleen de eerste poort krijgt de publieke route.
    zad "$project" --no-rollout component update "$component" --ports "$poort" --ports "$beheerpoort" --yes
    env_uit_bestand "$project" "$component" BEHEERPOORT_EXTRA_TOKEN "$beheertoken"
    regel "$project" inbound \
      "{\"add\":[{\"name\":\"beheer-naar-$component\",\"to\":{\"component\":\"$component\",\"port\":$beheerpoort},\"from\":{\"project\":\"$BEHEER\",\"component\":\"prometheus\"}}]}"
  done
}

# Een regel op projectniveau noemt geen peer-deployment; voor `test` vult cross-domain-preview.sh
# hem in (dezelfde route als bij de previews). Met de sleutel van het project in de omgeving.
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

uitrol() {
  local manifest d project component poort beheerpoort
  local -a uit=()
  manifest=$(mktemp)
  # shellcheck disable=SC2064
  trap "rm -f '$manifest'" RETURN
  cat > "$manifest" <<EOF
components:
  - name: prometheus
    image: $PROMETHEUS_IMAGE
  - name: alertmanager
    image: $ALERTMANAGER_IMAGE
  - name: grafana
    image: $GRAFANA_IMAGE
EOF
  zad "$BEHEER" --no-rollout deployment create test -f "$manifest"

  for d in "${DIENSTEN[@]}"; do
    read -r project component poort beheerpoort <<<"$d"
    uit+=("beheer-naar-$component")
    invullen "$project" inbound "beheer-naar-$component"
  done
  invullen "$BEHEER" outbound "${uit[@]}" meldingen-naar-beheerconsole

  for project in "$BEHEER" mpfb-8wh mpfm-w3h mpfs-rab; do
    zad "$project" project refresh
  done
}

case "$STAP" in
  beheer | diensten | uitrol) "$STAP" ;;
  *) sed -n '5,10p' "$0" >&2; exit 2 ;;
esac
