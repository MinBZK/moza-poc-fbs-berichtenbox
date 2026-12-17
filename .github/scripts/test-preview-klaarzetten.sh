#!/usr/bin/env bash
# Unittests voor preview-klaarzetten.sh. Geen netwerk: een curl-stub op het pad schrijft elke
# aanroep weg en geeft per endpoint een geregisseerd antwoord. cross-domain-preview.sh draait als
# echt subproces mee, met dezelfde stub.
#
# Wat hier bewaakt wordt: dat een nieuwe preview klaarstaat zonder uit te rollen, dat een preview
# die al klaarstaat niets nieuws in Operations Manager achterlaat, en dat elke tak die "klaar" zou
# kunnen melden over iets wat niet klaarstaat, rood wordt.

set -euo pipefail

REPO_ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
readonly REPO_ROOT
readonly SCRIPT="$REPO_ROOT/.github/scripts/preview-klaarzetten.sh"
readonly DEPLOY_YML="$REPO_ROOT/.github/workflows/deploy.yml"
readonly CLEANUP_YML="$REPO_ROOT/.github/workflows/cleanup-preview.yml"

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

gelijk() {
  local wat=$1 verwacht=$2 gemeten=$3

  if [ "$verwacht" = "$gemeten" ]; then
    ok "$wat"
  else
    fout "$wat — verwacht '$verwacht', gemeten '$gemeten'"
  fi
}

bevat() {
  local wat=$1 naald=$2 hooiberg=$3

  case "$hooiberg" in
    *"$naald"*) ok "$wat" ;;
    *) fout "$wat — '$naald' ontbreekt in: $hooiberg" ;;
  esac
}

bevat_niet() {
  local wat=$1 naald=$2 hooiberg=$3

  case "$hooiberg" in
    *"$naald"*) fout "$wat — '$naald' staat er toch in: $hooiberg" ;;
    *) ok "$wat" ;;
  esac
}

readonly COMPONENTEN='[{"name":"magazijna","image":"ghcr.io/o/fbs-berichtenmagazijn:pr-7-abc"},{"name":"democonsole","image":"ghcr.io/o/fbs-demo-console:pr-7-abc"}]'
readonly REGELS=(democonsole-naar-redis democonsole-naar-toxiproxy-redis)

readonly LIJST_ZONDER='{"deployments":[{"name":"test"},{"name":"pr-3"}]}'
readonly LIJST_MET='{"deployments":[{"name":"test"},{"name":"pr-7"}]}'
DIGEST="sha256:$(printf 'a%.0s' $(seq 64))"
readonly DIGEST
readonly KOP_MET_DIGEST="HTTP/2 200"$'\r\n'"docker-content-digest: $DIGEST"$'\r\n'
readonly UITGESTELD='{"task_id":"t-1","status":"completed","result":{"status":"success","processing":{"status":"skipped","reason":"rollout_disabled"}}}'
readonly PROJECTREGELS='{"target":"project","config":{"outbound":[{"name":"democonsole-naar-redis"},{"name":"democonsole-naar-toxiproxy-redis"}]}}'
readonly GEZET='{"target":"deployment","deployment":"pr-7","config":{"outbound":[{"name":"democonsole-naar-redis","to":{"deployment":"pr-7"}},{"name":"democonsole-naar-toxiproxy-redis","to":{"deployment":"pr-7"}}]}}'
readonly GEKLOOND='{"target":"deployment","deployment":"pr-7","config":{"outbound":[{"name":"democonsole-naar-redis","to":{"deployment":"test"}},{"name":"democonsole-naar-toxiproxy-redis","to":{"deployment":"test"}}]}}'

werkmap=$(mktemp -d)
trap 'rm -rf "$werkmap"' EXIT

configuratie() {
  local IFS=,

  printf '{"configurations":[%s]}' "$*"
}

# De antwoorden staan in bestanden, zodat de quotes van JSON niet door een heredoc hoeven. Met
# `lijst_rc` doet de stub alsof curl bij het ophalen van de deploymentlijst zelf faalde.
maak_stub() {
  local lijst=$1 upsert=$2 taak=$3 config=$4 lijst_rc=${5:-0}

  printf '%s' "$lijst" >"$werkmap/lijst"
  printf '%s' "$upsert" >"$werkmap/upsert"
  printf '%s' "$taak" >"$werkmap/taak"
  printf '%s' "$config" >"$werkmap/config"
  rm -f "$werkmap/aanroepen" "$werkmap/bodies" "$werkmap/taakreeks" "$werkmap/taakteller"
  printf '%s' '{"token":"leestoken"}' >"$werkmap/ghcr-token"
  printf '%s' "$KOP_MET_DIGEST" >"$werkmap/ghcr-kop"
  echo 0 >"$werkmap/ghcr-kop-rc"

  cat >"$werkmap/curl" <<STUB
#!/usr/bin/env bash
printf '%s\n' "\$*" >>"$werkmap/aanroepen"
for arg in "\$@"; do
  case "\$arg" in
    '{'*) printf '%s\n' "\$arg" >>"$werkmap/bodies" ;;
  esac
done

case "\$*" in
  *ghcr.test/token*) cat "$werkmap/ghcr-token" ;;
  *ghcr.test/v2/*/manifests/*) cat "$werkmap/ghcr-kop"; exit \$(cat "$werkmap/ghcr-kop-rc") ;;
  *:upsert-deployment*) cat "$werkmap/upsert" ;;
  */tasks/*)
    n=\$((\$(cat "$werkmap/taakteller" 2>/dev/null || echo 0) + 1))
    echo "\$n" >"$werkmap/taakteller"

    # De eerste opvragingen volgen `taakreeks`, als die er is; daarna geldt het gewone antwoord.
    case "\$(sed -n "\${n}p" "$werkmap/taakreeks" 2>/dev/null)" in
      curl:*) exit 7 ;;
      http:503) printf 'storing\n503'; exit 0 ;;
      http:403) printf 'geweigerd\n403'; exit 0 ;;
      bezig) printf '{"task_id":"t-1","status":"running"}\n200'; exit 0 ;;
    esac

    cat "$werkmap/taak"
    printf '\n200'
    ;;
  */config/deployment/*) printf '{"task_id":"t-2"}' ;;
  *cross-domain-access/config*) cat "$werkmap/config" ;;
  */deployments*) cat "$werkmap/lijst"; exit $lijst_rc ;;
  *) exit 22 ;;
esac
STUB
  chmod +x "$werkmap/curl"

  # Het wachten slaapt tussen twee opvragingen; de suite niet.
  printf '#!/usr/bin/env bash\nexit 0\n' >"$werkmap/sleep"
  chmod +x "$werkmap/sleep"
}

# Regisseert de eerste opvragingen van een taak, één per argument: `curl:` (curl zelf faalt),
# `http:503`, `http:403` of `bezig`. Na `maak_stub` aanroepen; die wist de reeks.
taakreeks() {
  printf '%s\n' "$@" >"$werkmap/taakreeks"
}

opvragingen() {
  cat "$werkmap/taakteller" 2>/dev/null || echo 0
}

# Zet $RC, $UITVOER en $AANROEPEN, zodat een test op alle drie kan toetsen.
draai() {
  RC=0
  UITVOER=$(PATH="$werkmap:$PATH" ZAD_API_KEY=sleutel ZAD_API_URL=http://api.test ZAD_GHCR_URL=http://ghcr.test bash "$SCRIPT" "$@" 2>&1) || RC=$?
  AANROEPEN=$(cat "$werkmap/aanroepen" 2>/dev/null || true)
}

regelnummer() {
  grep -n -F "$1" "$werkmap/aanroepen" 2>/dev/null | head -1 | cut -d: -f1
}

# --- een nieuwe preview ---------------------------------------------------------------------------
maak_stub "$LIJST_ZONDER" '{"task_id":"t-1","status":"accepted"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"
draai mpfm-w3h pr-7 test "$COMPONENTEN" outbound "${REGELS[@]}"

gelijk "een nieuwe preview staat klaar" 0 "$RC"
bevat "hij wordt aangemaakt zonder uitrol" '/v2/projects/mpfm-w3h/:upsert-deployment?rollout=false' "$AANROEPEN"
# Op hun digest vastgepind, niet de kale tag die de deploy erna upsert: anders wijzigt die deploy
# niets en rolt Operations Manager de preview nooit uit.
gelijk "met naam, kloonbron en de eigen images op hun digest" \
  '{"deploymentName":"pr-7","cloneFrom":"test","components":[{"reference":"magazijna","image":"ghcr.io/o/fbs-berichtenmagazijn:pr-7-abc@'"$DIGEST"'"},{"reference":"democonsole","image":"ghcr.io/o/fbs-demo-console:pr-7-abc@'"$DIGEST"'"}]}' \
  "$(grep deploymentName "$werkmap/bodies" | head -1)"
bevat "de digest komt van de repository van het image" 'http://ghcr.test/token?scope=repository:o/fbs-demo-console:pull' "$AANROEPEN"
bevat "en van zijn tag" 'http://ghcr.test/v2/o/fbs-demo-console/manifests/pr-7-abc' "$AANROEPEN"
bevat "zijn regels worden gezet zonder uitrol" '/config/deployment/pr-7/outbound?rollout=false' "$AANROEPEN"

# Een patch op een deployment die nog niet in het projectbestand staat, heeft niets om aan te hangen.
aanmaken=$(regelnummer ':upsert-deployment')
patchen=$(regelnummer '/config/deployment/')

if [ -n "$aanmaken" ] && [ -n "$patchen" ] && [ "$aanmaken" -lt "$patchen" ]; then
  ok "het aanmaken gaat vóór het zetten van de regels"
else
  fout "het aanmaken gaat niet vóór het zetten van de regels (aanmaken: '$aanmaken', patchen: '$patchen')"
fi

# Een extern image en een image dat al een digest draagt, blijven zoals de deploy ze upsert; het
# portaal van de magazijnen staat zo in de lijst.
maak_stub "$LIJST_ZONDER" '{"task_id":"t-1","status":"accepted"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"
draai mpfm-w3h pr-7 test \
  '[{"name":"redis","image":"redis/redis-stack-server:7.4.0-v3"},{"name":"magazijna","image":"ghcr.io/o/fbs-berichtenmagazijn:pr-7-abc"},{"name":"portaal","image":"ghcr.io/o/moza-portaal:main@sha256:0123"}]' \
  outbound "${REGELS[@]}"

gelijk "een preview met een extern en een vastgepind image staat klaar" 0 "$RC"
gelijk "alleen het eigen image zonder digest wordt vastgepind" \
  '[{"reference":"redis","image":"redis/redis-stack-server:7.4.0-v3"},{"reference":"magazijna","image":"ghcr.io/o/fbs-berichtenmagazijn:pr-7-abc@'"$DIGEST"'"},{"reference":"portaal","image":"ghcr.io/o/moza-portaal:main@sha256:0123"}]' \
  "$(grep deploymentName "$werkmap/bodies" | head -1 | jq -c .components)"
bevat_niet "voor een image met digest wordt geen token gevraagd" 'repository:o/moza-portaal' "$AANROEPEN"
bevat_niet "en geen manifest" '/v2/o/moza-portaal/manifests' "$AANROEPEN"

# Liever rood vóór het aanmaken dan een preview die na de deploy stil `Pending` blijft.
for lijst in '[{"name":"redis","image":"redis:7"}]' '[{"name":"portaal","image":"ghcr.io/o/moza-portaal:main@sha256:0123"}]'; do
  maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"
  draai mpfm-w3h pr-7 test "$lijst" outbound "${REGELS[@]}"

  if [ "$RC" -eq 1 ] && [[ $AANROEPEN != *upsert-deployment* ]] && [[ $UITVOER == *"zou dan niets wijzigen"* ]]; then
    ok "een lijst zonder eigen image om vast te pinnen ($lijst) stopt het script zonder iets aan te maken"
  else
    fout "een lijst zonder eigen image om vast te pinnen ($lijst) gaf rc=$RC, uitvoer: $UITVOER"
  fi
done

# Zonder digest geen wijziging bij de deploy. Elk geval noemt zijn oorzaak in de melding.
geval_digest() {
  local wat=$1 oorzaak=$2

  draai mpfm-w3h pr-7 test "${3:-$COMPONENTEN}" outbound "${REGELS[@]}"

  if [ "$RC" -eq 1 ] && [[ $AANROEPEN != *upsert-deployment* ]] && [[ $UITVOER == *"$oorzaak"* ]]; then
    ok "$wat stopt het script zonder iets aan te maken, met de oorzaak"
  else
    fout "$wat gaf rc=$RC, aanroepen: $AANROEPEN, uitvoer: $UITVOER"
  fi
}

maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"
printf '%s' '{"errors":[{"code":"DENIED"}]}' >"$werkmap/ghcr-token"
geval_digest "een antwoord zonder leestoken" 'geen leestoken van ghcr voor o/fbs-berichtenmagazijn'

maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"
echo 22 >"$werkmap/ghcr-kop-rc"
geval_digest "een manifest dat niet op te vragen is" 'het manifest van o/fbs-berichtenmagazijn:pr-7-abc is niet op te vragen'

for kop in "HTTP/2 200"$'\r\n'"content-type: application/json"$'\r\n' \
  "HTTP/2 200"$'\r\n'"docker-content-digest: sha256:kort"$'\r\n'; do
  maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"
  printf '%s' "$kop" >"$werkmap/ghcr-kop"
  geval_digest "een kop zonder bruikbare digest ($(tr -d '\r' <<<"$kop" | tail -1))" 'geen bruikbare digest'
done

maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"
geval_digest "een eigen image zonder tag" 'draagt geen tag' '[{"name":"magazijna","image":"ghcr.io/o/fbs-berichtenmagazijn"}]'

# Registers schrijven de naam van de kop niet allemaal in kleine letters.
maak_stub "$LIJST_ZONDER" '{"task_id":"t-1","status":"accepted"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"
printf '%s' "HTTP/2 200"$'\r\n'"Docker-Content-Digest: $DIGEST"$'\r\n' >"$werkmap/ghcr-kop"
draai mpfm-w3h pr-7 test "$COMPONENTEN" outbound "${REGELS[@]}"
gelijk "een kop met hoofdletters levert dezelfde digest" 0 "$RC"
bevat "en die staat in de body" "pr-7-abc@$DIGEST" "$(grep deploymentName "$werkmap/bodies" | head -1)"

# --- een preview die al klaarstaat ---------------------------------------------------------------
# Elke uitgestelde wijziging blijft in Operations Manager als "wacht op uitrol" staan tot iemand het
# hele project herverwerkt. Een push op een bestaande preview hoort er dus geen enkele achter te
# laten.
maak_stub "$LIJST_MET" '{"task_id":"t-1"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS" "$GEZET")"
draai mpfm-w3h pr-7 test "$COMPONENTEN" outbound "${REGELS[@]}"

gelijk "een preview die al klaarstaat is geen fout" 0 "$RC"
bevat_niet "hij wordt niet opnieuw aangeboden" 'upsert-deployment' "$AANROEPEN"
bevat_niet "en zijn regels worden niet opnieuw gezet" '/config/deployment/' "$AANROEPEN"

# Een preview die onder de oude volgorde is aangemaakt, draagt de regels van `test`. Die moeten
# alsnog om, anders blijft de console onbereikbaar voor zijn eigen sessiecache.
maak_stub "$LIJST_MET" '{"task_id":"t-1"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS" "$GEKLOOND")"
draai mpfm-w3h pr-7 test "$COMPONENTEN" outbound "${REGELS[@]}"

gelijk "een bestaande preview met de regels van de kloonbron staat daarna klaar" 0 "$RC"
bevat_niet "hij wordt niet opnieuw aangeboden" 'upsert-deployment' "$AANROEPEN"
bevat "maar zijn regels worden omgezet, zonder uitrol" '/config/deployment/pr-7/outbound?rollout=false' "$AANROEPEN"

# --- stil falen ------------------------------------------------------------------------------------
# Rolt Operations Manager toch uit, dan staat de preview weer vóór zijn regels in het cluster — en
# loopt de deploy vast op precies de time-out die dit script voorkomt.
maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' \
  '{"task_id":"t-1","status":"completed","result":{"status":"success","processing":{"status":"completed"}}}' \
  "$(configuratie "$PROJECTREGELS")"
draai mpfm-w3h pr-7 test "$COMPONENTEN" outbound "${REGELS[@]}"

gelijk "een taak die tóch uitrolde stopt het script" 1 "$RC"
bevat "en zegt dat hij uitrolde" 'rolde uit' "$UITVOER"
bevat_niet "de regels worden dan niet meer gezet" '/config/deployment/' "$AANROEPEN"

maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' '{"task_id":"t-1","status":"failed","error_message":"kloonbron onvindbaar"}' \
  "$(configuratie "$PROJECTREGELS")"
draai mpfm-w3h pr-7 test "$COMPONENTEN" outbound "${REGELS[@]}"

gelijk "een gefaalde taak stopt het script" 1 "$RC"
bevat "en noemt de eindtoestand" "eindigde als 'failed'" "$UITVOER"
bevat "met de reden van Operations Manager" 'kloonbron onvindbaar' "$UITVOER"

# HTTP 200 met een foutmelding: curl klaagt niet, dus zonder de taak-id-controle zou het script
# hier "klaar" melden over een deployment die nooit is aangemaakt.
maak_stub "$LIJST_ZONDER" '{"detail":"nee"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"
draai mpfm-w3h pr-7 test "$COMPONENTEN" outbound "${REGELS[@]}"

gelijk "een antwoord zonder taak-id stopt het script" 1 "$RC"
bevat "en zegt waaróm" 'Geen taak-id' "$UITVOER"

# --- een taak die even niet op te vragen is ----------------------------------------------------------
# De deployment is dan al aangeboden. Breekt de stap op één mislukte opvraging af, dan slaat de run
# de deploys over terwijl de preview gewoon klaarstaat. De lus zelf heeft zijn eigen suite
# (test-zad-taak-lib.sh); hier staat dat dit script hem gebruikt, met zijn eigen eisen en meldingen.
#
# De reeks geldt voor de eerste taak (het aanmaken); de taak van de regels erna krijgt het gewone
# antwoord.
maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"
taakreeks curl: bezig http:503 bezig
draai mpfm-w3h pr-7 test "$COMPONENTEN" outbound "${REGELS[@]}"

gelijk "voorbijgaande fouten bij het opvragen breken het klaarzetten niet af" 0 "$RC"
bevat "de deployment is daarna aangemaakt" 'aangemaakt zonder uitrol' "$UITVOER"
bevat "en zijn regels worden nog gezet" '/config/deployment/pr-7/outbound?rollout=false' "$AANROEPEN"

# De eis dat er niet is uitgerold geldt ook na een hik.
maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' \
  '{"task_id":"t-1","status":"completed","result":{"status":"success","processing":{"status":"completed"}}}' \
  "$(configuratie "$PROJECTREGELS")"
taakreeks http:503
draai mpfm-w3h pr-7 test "$COMPONENTEN" outbound "${REGELS[@]}"

gelijk "een taak die na een hik tóch uitrolde stopt het script" 1 "$RC"
bevat "en zegt dat hij uitrolde" 'rolde uit' "$UITVOER"

maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"
# shellcheck disable=SC2046
taakreeks $(printf 'http:503 %.0s' $(seq 40))
draai mpfm-w3h pr-7 test "$COMPONENTEN" outbound "${REGELS[@]}"

gelijk "een taak die niet op te vragen blijft stopt het script" 1 "$RC"
bevat "met de melding dat de deployment onzeker is" 'of de deployment klaarstaat is onbekend' "$UITVOER"
bevat "en de oorzaak erbij" 'laatste: HTTP 503' "$UITVOER"
bevat_niet "de regels worden dan niet meer gezet" '/config/deployment/' "$AANROEPEN"

if [ "$(opvragingen)" -lt 40 ]; then
  ok "en geeft het op vóór de wachttijd om is"
else
  fout "een aanhoudende fout werd $(opvragingen) keer opgevraagd"
fi

maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"
taakreeks http:403
draai mpfm-w3h pr-7 test "$COMPONENTEN" outbound "${REGELS[@]}"

gelijk "een geweigerde sleutel bij het opvragen stopt het script" 1 "$RC"
gelijk "zonder nieuwe poging" 1 "$(opvragingen)"
bevat "en noemt de status" 'HTTP 403' "$UITVOER"

# Het aanmaken zelf wordt niet herhaald: ging het antwoord verloren, dan is niet te zien of de
# deployment al was aangeboden.
maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"
draai mpfm-w3h pr-7 test "$COMPONENTEN" outbound "${REGELS[@]}"

case "$(grep upsert-deployment "$werkmap/aanroepen")" in
  *--retry*) fout "het aanmaken wordt herhaald" ;;
  *POST*) ok "het aanmaken wordt niet herhaald" ;;
  *) fout "er ging geen aanmaakverzoek uit — deze controle meet niets" ;;
esac

# Zonder `cancelled` als eindtoestand wacht het script twee minuten en meldt het dan "nog niet klaar"
# over een taak die allang is afgebroken.
maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' '{"task_id":"t-1","status":"cancelled"}' "$(configuratie "$PROJECTREGELS")"
draai mpfm-w3h pr-7 test "$COMPONENTEN" outbound "${REGELS[@]}"

gelijk "een afgebroken taak stopt het script" 1 "$RC"
bevat "met zijn eindtoestand" "eindigde als 'cancelled'" "$UITVOER"

# --- de deploymentlijst ------------------------------------------------------------------------------
# Een lijst die niet te lezen is, mag niet als "bestaat nog niet" doorgaan: dan zou het script een
# deployment aanbieden op grond van een meting die niets zegt.
for geval in "curl-fout" '<html>storing</html>' 'null' '{"deployments":"geen lijst"}' '{"deployments":[{"name":"pr-3"}]}'; do
  if [ "$geval" = curl-fout ]; then
    maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")" 22
  else
    maak_stub "$geval" '{"task_id":"t-1"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"
  fi

  draai mpfm-w3h pr-7 test "$COMPONENTEN" outbound "${REGELS[@]}"

  if [ "$RC" -eq 1 ] && [[ $AANROEPEN != *upsert-deployment* ]]; then
    ok "een onbruikbare deploymentlijst ($geval) stopt het script zonder iets aan te maken"
  else
    fout "een onbruikbare deploymentlijst ($geval) gaf rc=$RC, aanroepen: $AANROEPEN"
  fi
done

# --- de componentenlijst -----------------------------------------------------------------------------
# Vóór elk API-verkeer: een preview die met een halve lijst wordt aangemaakt, mist die componenten
# ook bij de uitrol erna.
for kapot in 'geen json' '[]' '{}' '[{"name":"magazijna"}]' '[{"name":"","image":"x"}]' '[{"name":"a","image":7}]'; do
  maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"
  draai mpfm-w3h pr-7 test "$kapot" outbound "${REGELS[@]}"

  if [ "$RC" -eq 1 ] && [ -z "$AANROEPEN" ]; then
    ok "een kapotte componentenlijst ('$kapot') stopt het script vóór elke aanroep"
  else
    fout "een kapotte componentenlijst ('$kapot') gaf rc=$RC, aanroepen: $AANROEPEN"
  fi
done

# --- argumentcontrole ------------------------------------------------------------------------------
maak_stub "$LIJST_ZONDER" '{"task_id":"t-1"}' "$UITGESTELD" "$(configuratie "$PROJECTREGELS")"

draai mpfm-w3h pr-7 test "$COMPONENTEN" zijwaarts regel
gelijk "een onbekende richting stopt het script" 1 "$RC"

draai mpfm-w3h pr-7 test "$COMPONENTEN" outbound
gelijk "zonder regelnaam stopt het script" 1 "$RC"

draai mpfm-w3h pr-7 '' "$COMPONENTEN" outbound regel
gelijk "zonder kloonbron stopt het script" 1 "$RC"

draai mpfm-w3h '' test "$COMPONENTEN" outbound regel
gelijk "zonder deployment stopt het script" 1 "$RC"

RC=0
PATH="$werkmap:$PATH" ZAD_API_KEY='' ZAD_API_URL=http://api.test \
  bash "$SCRIPT" mpfm-w3h pr-7 test "$COMPONENTEN" outbound regel >/dev/null 2>&1 || RC=$?
gelijk "zonder ZAD_API_KEY stopt het script" 1 "$RC"

# --- entrypoint --------------------------------------------------------------------------------------
# De workflow roept het script zonder `bash` ervoor aan, en het script roept cross-domain-preview.sh
# en zad-deployment-bestaat.sh op dezelfde manier aan.
for uitvoerbaar in preview-klaarzetten.sh cross-domain-preview.sh zad-deployment-bestaat.sh; do
  if [ -x "$REPO_ROOT/.github/scripts/$uitvoerbaar" ]; then
    ok "$uitvoerbaar is uitvoerbaar"
  else
    fout "$uitvoerbaar is niet uitvoerbaar"
  fi
done

uitvoer=$(ZAD_API_KEY=sleutel bash -c "source '$SCRIPT'" 2>&1)
gelijk "sourcen voert main niet uit" "" "$uitvoer"

# --- de aansluiting op de workflows ------------------------------------------------------------------
# Het script lost alleen iets op als de workflow het op de goede plek en met de goede lijst aanroept.
# Deze controles lezen deploy.yml met een YAML-parser: GitHub leest het bestand ook zo.
while IFS= read -r regel; do
  case "$regel" in
    OK:*) ok "${regel#OK:}" ;;
    FOUT:*) fout "${regel#FOUT:}" ;;
  esac
done < <(python3 - "$DEPLOY_YML" "$CLEANUP_YML" <<'PY' 2>&1 || echo "FOUT:de workflowcontrole zelf viel om"
import re
import sys

import yaml


def jobs(pad):
    with open(pad, encoding="utf-8") as bestand:
        return yaml.safe_load(bestand)["jobs"]


def meld(goed, tekst):
    print(("OK:" if goed else "FOUT:") + tekst)


def legs(job):
    include = (((job or {}).get("strategy") or {}).get("matrix") or {}).get("include") or []
    return sorted(tuple(leg.get(veld) for veld in ("naam", "project", "key")) for leg in include)


deploy, cleanup = jobs(sys.argv[1]), jobs(sys.argv[2])
klaar = deploy.get("preview-klaarzetten") or {}
klaar_legs = legs(klaar)

# Projecten die wel een preview krijgen maar geen netwerkregels tussen projecten: ze roepen niets
# aan en worden alleen via hun publieke route bereikt. Die hebben geen leg in de klaarzetting en
# wel een in de opruiming. Benoemd in plaats van afgeleid, zodat een project dat stil uit de
# klaarzetting verdwijnt hier opvalt.
ZONDER_REGELS = [("stelselregister", "mpfs-rab", "ZAD_API_KEY_STELSELREGISTER"), ("beheerconsole", "fb-m6c", "ZAD_API_KEY_BEHEERCONSOLE")]

meld(len(klaar_legs) == 3, "de klaarzet-matrix in deploy.yml heeft drie legs")
# Een project dat alleen hier staat, laat na elke gesloten PR een preview achter.
meld(
    sorted(klaar_legs + ZONDER_REGELS) == legs(cleanup.get("cleanup-preview-zad")),
    "de opruim-matrix kent de projecten van de klaarzet-matrix plus de projecten zonder netwerkregels",
)
# En andersom: een project zonder regels dat wél een uitrol-job heeft, anders ruimt de opruiming
# iets op wat nooit ontstaat en mist de lijst hierboven zijn reden.
meld(
    all("deploy-preview-" + naam in deploy for naam, _, _ in ZONDER_REGELS),
    "elk project zonder netwerkregels heeft een eigen preview-uitrol",
)

# De derde kopie van de projectlijst: de `PROJECT_*`-env die de uitrol-jobs lezen. Elke preview-uitrol
# wijst naar hetzelfde project, dezelfde key en dezelfde groep als zijn opruim-leg; loopt één van die
# uiteen, dan ruimt de opruiming een ander project op dan waar de preview ontstond. En elke uitrol
# die een `pr-<n>`-deployment aanmaakt, moet zo'n leg hebben — ook een die later bijkomt, onder welke
# jobnaam ook. Zonder dat verifiëren alle bestaande legs met succes dat `pr-<n>` in hún project weg
# is, en blijft de nieuwe preview stil staan.
with open(sys.argv[1], encoding="utf-8") as bestand:
    workflow_env = yaml.safe_load(bestand).get("env") or {}

opruim_legs = {naam: (project, key) for naam, project, key in legs(cleanup.get("cleanup-preview-zad"))}
project_env = {naam: waarde for naam, waarde in workflow_env.items() if naam.startswith("PROJECT_")}

# Leeg is hier een kapotte meting: dan keurt de lus hieronder alles goed.
meld(len(project_env) >= len(opruim_legs) > 0, "deploy.yml en de opruim-matrix noemen projecten")
meld(
    sorted(project_env.values()) == sorted(project for project, _ in opruim_legs.values()),
    "de PROJECT_*-env in deploy.yml noemt precies de projecten van de opruim-matrix",
)

preview_uitrollen = []

for job_naam, job in deploy.items():
    for stap in job.get("steps") or []:
        if "zad-actions/deploy" not in str(stap.get("uses", "")):
            continue

        # `test` en de `fsc-*`-peers zijn vaste deployments en worden nooit opgeruimd. Alleen een
        # letterlijke vaste naam valt daarbuiten: een naam uit een expressie kan bij uitvoering
        # alsnog `pr-<n>` opleveren, en telt dus als preview.
        doel_naam = str((stap.get("with") or {}).get("deployment-name", ""))
        vast = "${{" not in doel_naam and (doel_naam == "test" or re.fullmatch(r"fsc-[a-z0-9-]+", doel_naam))

        if not vast:
            preview_uitrollen.append((job_naam, stap.get("with") or {}))

meld(len(preview_uitrollen) == len(opruim_legs), "elke opruim-leg hoort bij precies één preview-uitrol")

for job_naam, invoer in preview_uitrollen:
    naam = job_naam.removeprefix("deploy-preview-")
    leg = opruim_legs.get(naam)
    env_naam = "PROJECT_" + naam.upper().replace("-", "_")

    if not job_naam.startswith("deploy-preview-") or leg is None:
        meld(False, f"{job_naam} maakt een pr-<n>-deployment aan zonder opruim-leg in cleanup-preview.yml")
        continue

    project, key = leg
    meld(invoer.get("deployment-name") == "pr-${{ github.event.pull_request.number }}", f"de uitrol van {naam} heet pr-<n>")
    meld(workflow_env.get(env_naam) == project, f"{env_naam} in deploy.yml is het project van de opruim-leg")
    meld(invoer.get("project-id") == "${{ env." + env_naam + " }}", f"de uitrol van {naam} leest dat project")
    meld(invoer.get("api-key") == "${{ secrets." + key + " }}", f"de uitrol van {naam} gebruikt de key van de opruim-leg")
    meld(
        (deploy[job_naam].get("concurrency") or {}).get("group") == "zad-" + naam + "-pr-${{ github.event.pull_request.number }}",
        f"de uitrol van {naam} deelt zijn groep met de opruim-leg",
    )

for naam, project, key in ZONDER_REGELS:
    job = deploy.get("deploy-preview-" + naam) or {}
    stappen = [stap for stap in job.get("steps") or [] if "zad-actions/deploy" in str(stap.get("uses", ""))]
    invoer = (stappen[0].get("with") if stappen else None) or {}

    meld(
        invoer.get("components") == "${{ needs.meta.outputs.componenten-" + naam + " }}",
        f"de uitrol van {naam} rolt de componentenlijst uit meta uit",
    )
    meld(invoer.get("clone-from") == "test", f"de preview van {naam} ontstaat uit test")
    meld(
        "componenten-" + naam in ((deploy.get("meta") or {}).get("outputs") or {}),
        f"meta publiceert de componentenlijst van {naam}",
    )

aanroepen = [stap for stap in klaar.get("steps") or [] if "preview-klaarzetten.sh" in str(stap.get("run", ""))]
meld(len(aanroepen) == 1, "preview-klaarzetten roept het script aan")

env = (aanroepen[0].get("env") if aanroepen else None) or {}
meld(
    env.get("COMPONENTEN") == "${{ needs.meta.outputs[format('componenten-{0}', matrix.naam)] }}",
    "de klaarzetting leest de componenten per leg uit meta",
)

meta_outputs = (deploy.get("meta") or {}).get("outputs") or {}
magazijnen = deploy.get("deploy-preview-magazijnen") or {}

for naam, *_ in klaar_legs:
    meld(
        meta_outputs.get(f"componenten-{naam}") == f"${{{{ steps.componenten.outputs.{naam} }}}}",
        f"meta publiceert de componenten van {naam}",
    )

    job = deploy.get(f"deploy-preview-{naam}") or {}
    uitrol = [stap for stap in job.get("steps") or [] if "zad-actions/deploy" in str(stap.get("uses", ""))]
    components = (uitrol[0].get("with") or {}).get("components") if uitrol else None

    # Operations Manager neemt bij het aanmaken alleen de meegegeven componenten over: een lijst die
    # uiteenloopt, levert een preview op waarin de deploy een component zoekt die er niet is.
    #
    # Eén tussenstap mag: een stap in dezelfde job die de lijst uit `meta` leest en er alleen
    # images in vervangt (de berichtenbox-override per preview). Welke componenten erin staan,
    # verandert daar niet; de stap bewaakt zelf dat hij er precies één portaal in vindt.
    bron = f"${{{{ needs.meta.outputs.componenten-{naam} }}}}"
    tussenstap = re.fullmatch(r"\$\{\{ steps\.([a-z-]+)\.outputs\.componenten \}\}", components or "")
    if tussenstap:
        stap = next((s for s in job.get("steps") or [] if s.get("id") == tussenstap.group(1)), {})
        components = (stap.get("env") or {}).get("COMPONENTEN")
    meld(
        components == bron,
        f"deploy-preview-{naam} rolt dezelfde componentenlijst uit",
    )
    meld(
        "preview-klaarzetten" in (job.get("needs") or [])
        and "needs.preview-klaarzetten.result == 'success'" in str(job.get("if", "")),
        f"deploy-preview-{naam} wacht op een geslaagde klaarzetting",
    )

# De console van de magazijnen wordt pas gezond als de inbound-policies in de twee andere projecten
# in het cluster staan.
for peer in ("deploy-preview-uitvraag", "deploy-preview-externe-stubs"):
    meld(
        peer in (magazijnen.get("needs") or []) and f"needs.{peer}.result == 'success'" in str(magazijnen.get("if", "")),
        f"de magazijnen-deploy wacht op een geslaagde {peer}",
    )
PY
)

echo
if [ "$mislukt" -eq 0 ]; then
  echo "Alle tests geslaagd."
else
  echo "Er zijn tests mislukt."
fi

echo "ASSERTIES=$asserties"

exit "$mislukt"
