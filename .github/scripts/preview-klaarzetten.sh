#!/usr/bin/env bash
# Zet een preview-deployment en zijn cross-domain-regels klaar in het projectbestand, zonder uit te
# rollen. De deploy-actie die daarna draait, vindt bij zijn eerste uitrol alles al op zijn plek.
#
# Waarom dit bestaat: Operations Manager lost een cross-domain-regel op op het moment dat hij de
# deployment rendert. Bestaat de peer-deployment dan nog niet, dan slaat hij de regel over
# (`resolve.py`: "deployment ... not found in project ..., skipped") en rendert hij hem niet opnieuw
# zodra die peer er wél is. Een nieuwe preview ontstaat in drie projecten en noemt in elk de andere
# twee, dus wie ze één voor één uitrolt, laat bij de eerste de netwerkregels weg. Daar komt bij dat
# een gekloonde preview de regels van `test` erft, met `test` als peer: de console van de magazijnen
# bereikt dan de sessiecache niet, wordt nooit gezond, en de deploy loopt vast op de sync-wacht van
# Operations Manager (300 s).
#
# Met `rollout=false` schrijft Operations Manager een wijziging alleen weg. De resolver leest het
# projectbestand, dus een deployment die zo is aangemaakt, telt voor de andere projecten al als
# bestaand.
#
# Alleen wat ontbreekt: een bestaande deployment wordt niet opnieuw aangeboden, en regels die al
# goed staan worden niet opnieuw gezet. Een uitgestelde wijziging blijft in Operations Manager als
# "wacht op uitrol" meetellen tot iemand het hele project herverwerkt, ook nadat de deploy hem heeft
# uitgerold. Een volgende commit hoeft niets klaar te zetten: zijn deploy draagt een nieuwe
# image-tag, rendert de deployment dus opnieuw, en de peers bestaan dan al.
#
# Een nieuwe preview krijgt hier de images van de kloonbron, niet die van de PR. Operations Manager
# rolt een upsert die het projectbestand niet verandert niet uit (`processing: skipped`, ook met
# `rollout=true`), en de deploy-actie upsert daarna precies de lijst van de PR. Stond die hier al,
# dan wijzigt de deploy niets, rendert Operations Manager de preview nooit en blijft hij `Pending`.
# Met de images van de kloonbron is de deploy een echte wijziging. Zo'n image komt nooit in het
# cluster: hier wordt niets uitgerold, en de deploy erna zet de images van de PR.
#
# Gebruik:
#   ZAD_API_KEY=... preview-klaarzetten.sh <project> <deployment> <kloonbron> <componenten-json> \
#     inbound|outbound <regel>...
#
# <componenten-json> is de lijst die ook de deploy-actie krijgt: [{"name": ..., "image": ...}].
# Operations Manager neemt bij het aanmaken alleen de meegegeven componenten over en kopieert ze
# niet van de kloonbron.

set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
readonly HERE

# shellcheck source=.github/scripts/zad-taak-lib.sh
source "$HERE/zad-taak-lib.sh"

readonly STANDAARD_API_URL='https://operations-manager.rig.prd1.gn2.quattro.rijksapps.nl/api'

# Overschrijfbaar zodat de unittests het HTTP-verkeer kunnen onderscheppen zonder netwerk.
CURL=${ZAD_CURL:-curl}

fout() {
  echo "::error::$*" >&2

  exit 1
}

# De body voor `:upsert-deployment`, uit de componentenlijst van de deploy-actie. Faalt op alles wat
# geen niet-lege lijst met een naam en image per component is: een preview die met een halve lijst
# wordt aangemaakt, mist die componenten ook bij de uitrol erna.
#
# Met <bron-images> ({"<component>": "<image>"}) krijgt elk component dat de kloonbron kent diens
# image; een component dat alleen de PR heeft, houdt het zijne.
upsert_body() {
  local deployment=$1 bron=$2 componenten=$3 bron_images=${4:-'{}'}

  jq -c --arg d "$deployment" --arg b "$bron" --argjson bi "$bron_images" '
    if type != "array" or length == 0 then error("geen niet-lege lijst")
    elif any(.[]; (.name | type) != "string" or .name == "" or (.image | type) != "string" or .image == "")
      then error("component zonder name of image")
    else {deploymentName: $d, cloneFrom: $b,
      components: [.[] | {reference: .name, image: ($bi[.name] // .image)}]}
    end' <<<"$componenten" 2>/dev/null
}

# De images van de kloonbron als {"<component>": "<image>"}, uit de deploymentlijst van het project.
# Faalt als de lijst niet te lezen is of de kloonbron er zonder bruikbare componenten in staat.
bron_images() {
  local api_url=$1 api_key=$2 project=$3 bron=$4 lijst

  lijst=$("$CURL" -sSf --max-time 30 --retry 3 --retry-connrefused \
    -H "X-API-Key: $api_key" -H 'Accept: application/json' \
    "$api_url/v2/projects/$project/deployments") || return 1

  jq -ce --arg b "$bron" '
    [.deployments[] | select(.name == $b)] as $treffers
    | if ($treffers | length) != 1 then error("kloonbron niet precies één keer in de lijst")
      else $treffers[0].components end
    | if type != "array" or length == 0 then error("kloonbron zonder componenten")
      elif any(.[]; (.reference | type) != "string" or (.image | type) != "string" or .image == "")
        then error("component van de kloonbron zonder reference of image")
      else map({key: .reference, value: .image}) | from_entries
      end' <<<"$lijst" 2>/dev/null
}

# Wacht op de taak en eist dat hij níet heeft uitgerold. Rolt Operations Manager toch uit — een
# API die de vlag negeert of een pad dat hem niet kent — dan staat de preview weer vóór zijn regels
# in het cluster, en eindigt de deploy na 300 s op precies de time-out die dit script voorkomt.
wacht_op_uitgestelde_taak() {
  local api_url=$1 api_key=$2 taak=$3 verwerking

  zad_wacht_op_taak "$api_url" "$api_key" "$taak" \
    "of de deployment klaarstaat is onbekend" "de deployment staat mogelijk niet klaar" \
    completed failed cancelled

  [ "$zad_taak_status" = completed ] \
    || fout "Taak $taak eindigde als '$zad_taak_status': $(jq -r '.error_message // .result.error // ""' <<<"$zad_taak_antwoord" 2>/dev/null)"

  verwerking=$(jq -r '.result.processing.status // "ontbreekt"' <<<"$zad_taak_antwoord" 2>/dev/null) \
    || verwerking=onleesbaar

  [ "$verwerking" = skipped ] \
    || fout "Taak $taak rolde uit (verwerking: $verwerking) terwijl rollout=false gevraagd was."
}

main() {
  local project=${1:-} deployment=${2:-} bron=${3:-} componenten=${4:-} richting=${5:-}
  [ "$#" -ge 5 ] && shift 5 || shift "$#"

  [ -n "$project" ] || fout "Geen project opgegeven."
  [ -n "$deployment" ] || fout "Geen deployment opgegeven."
  [ -n "$bron" ] || fout "Geen kloonbron opgegeven."

  case "$richting" in
    inbound | outbound) ;;
    *) fout "Richting moet inbound of outbound zijn, was '$richting'." ;;
  esac

  [ "$#" -gt 0 ] || fout "Geen regelnaam opgegeven."

  local api_key=${ZAD_API_KEY:-}
  [ -n "$api_key" ] || fout "ZAD_API_KEY ontbreekt; zonder sleutel valt er niets klaar te zetten."

  local api_url=${ZAD_API_URL:-$STANDAARD_API_URL}

  # Vóór het eerste API-verkeer, zodat een kapotte lijst niets half achterlaat.
  local body
  body=$(upsert_body "$deployment" "$bron" "$componenten") \
    || fout "De componentenlijst is geen niet-lege JSON-lijst met een name en image per component."

  # De kloonbron als canary: een lijst zonder kloonbron is geen bruikbare meting, en het aanmaken zou
  # daarna toch falen.
  local rc=0
  "$HERE/zad-deployment-bestaat.sh" "$project" "$deployment" "$bron" >/dev/null || rc=$?

  case "$rc" in
    0)
      echo "$project/$deployment bestaat al; niet opnieuw aangeboden."
      ;;
    1)
      local antwoord taak bron_beeld

      bron_beeld=$(bron_images "$api_url" "$api_key" "$project" "$bron") \
        || fout "De images van de kloonbron '$bron' in $project zijn niet te lezen; zonder die images rolt de deploy de preview niet uit."

      body=$(upsert_body "$deployment" "$bron" "$componenten" "$bron_beeld") \
        || fout "De body voor $project/$deployment is niet op te stellen."

      # Zonder één afwijkend image wijzigt de deploy niets, en blijft de preview `Pending`.
      jq -e --argjson c "$componenten" '
        ($c | map({key: .name, value: .image}) | from_entries) as $pr
        | any(.components[]; .image != $pr[.reference])' <<<"$body" >/dev/null 2>&1 \
        || fout "Geen component van $deployment krijgt een ander image dan de kloonbron '$bron'; de deploy zou dan niets wijzigen, en een upsert zonder wijziging rolt Operations Manager niet uit."

      # Zonder herhaling: ging het antwoord onderweg verloren, dan is niet te zien of de deployment
      # al is aangeboden. Een herstart van de job ziet dat wel, aan de deploymentlijst hierboven.
      antwoord=$("$CURL" -sSf -X POST \
        -H "X-API-Key: $api_key" -H 'Content-Type: application/json' \
        "$api_url/v2/projects/$project/:upsert-deployment?rollout=false" -d "$body") \
        || fout "Het aanmaken van $project/$deployment is geweigerd."

      taak=$(jq -r '.task_id // ""' <<<"$antwoord" 2>/dev/null) || taak=""
      [ -n "$taak" ] || fout "Geen taak-id in het antwoord van de API: $antwoord"

      wacht_op_uitgestelde_taak "$api_url" "$api_key" "$taak"

      echo "$project/$deployment aangemaakt zonder uitrol (taak $taak)."
      ;;
    *)
      fout "De deploymentlijst van $project is niet te lezen of mist de kloonbron '$bron'; of $deployment bestaat, is onbekend."
      ;;
  esac

  ZAD_ROLLOUT=false "$HERE/cross-domain-preview.sh" zet "$project" "$deployment" "$richting" "$@"
}

# Alleen uitvoeren bij directe aanroep, zodat de unittests de functies kunnen sourcen.
if [ "${BASH_SOURCE[0]}" = "$0" ]; then
  main "$@"
fi
