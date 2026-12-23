#!/usr/bin/env bash
# Toetst dat het doorgeefluik naar de FSC-manager (beheer/contracten-doorgeefluik/haproxy.cfg) alleen
# het lezen van de contractenlijst doorlaat. Het heeft een certificaat waarmee ook te tekenen en in te
# trekken is, dus elke regel die hier wegvalt, geeft het portaal die macht.
#
# De manager is hier een tweede haproxy die een clientcertificaat eist en op alles 200 antwoordt: wat
# het doorgeefluik doorlaat, is daardoor altijd te zien. Beide draaien in één netwerknamespace, zodat
# de suite geen containernetwerk nodig heeft. Daarna mutaties op een kopie, die moeten doorlaten.
#
# Containerprogramma: podman als CONTAINER_HOST gezet is (lokaal), anders docker (de CI-runner).

set -euo pipefail

REPO_ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
readonly REPO_ROOT
readonly CONFIG="$REPO_ROOT/beheer/contracten-doorgeefluik/haproxy.cfg"
readonly TOKEN="testtoken-voor-het-doorgeefluik-0123"
readonly NAAM="manager.test"

if [ -n "${CONTAINER_HOST:-}" ]; then
  CONTAINER=(podman --remote)
else
  CONTAINER=(docker)
fi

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

# Dezelfde haproxy als de router van de FSC-harness.
IMAGE=$(sed -n 's/^ *image: \(haproxy:.*\)$/docker.io\/library\/\1/p' "$REPO_ROOT/demo/environment/magazijn-a/deploy/local/compose.yaml")

if [ -z "$IMAGE" ]; then
  fout "geen haproxy-image in de compose van de FSC-harness"
  echo "ASSERTIES=$asserties"
  exit 1
fi

WERK=$(mktemp -d)
readonly IMAGE WERK
readonly MANAGER="doorgeefluik-test-manager-$$" LUIK="doorgeefluik-test-luik-$$"

opruimen() {
  # Na elkaar: zolang het doorgeefluik in de netwerknamespace van de manager zit, is die niet te verwijderen.
  "${CONTAINER[@]}" rm -f "$LUIK" >/dev/null 2>&1 || true
  "${CONTAINER[@]}" rm -f "$MANAGER" >/dev/null 2>&1 || true
  rm -rf "$WERK"
}
trap opruimen EXIT

# --- certificaten: een interne CA, met een server- en een clientcertificaat eronder ----------------

cd "$WERK"
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 2 -subj "/CN=test-ca" -keyout ca.key -out ca.pem 2>/dev/null

uitgeven() {
  openssl req -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -subj "/CN=$2" -keyout "$1.pem.key" -out "$1.csr" 2>/dev/null
  openssl x509 -req -in "$1.csr" -CA ca.pem -CAkey ca.key -CAcreateserial -days 2 -out "$1.pem" \
    -extfile <(printf 'subjectAltName=DNS:%s' "$2") 2>/dev/null
}

uitgeven server "$NAAM"
uitgeven client portaal.test

cat > manager.cfg <<'CFG'
defaults
    mode http
    timeout connect 2s
    timeout client 10s
    timeout server 5s
frontend manager
    bind :9443 ssl crt /certs/server.pem ca-file /certs/ca.pem verify required
    # Kwam het token van het portaal mee, dan staat het in het antwoord.
    http-request return status 200 content-type application/json lf-string "{\"token\":\"%[req.hdr(authorization)]\"}"
CFG

# Het haproxy-image draait als een andere gebruiker; dit zijn wegwerpsleutels.
chmod 755 "$WERK"
chmod 644 "$WERK"/*

"${CONTAINER[@]}" run -d --name "$MANAGER" -p 127.0.0.1::9180 -v "$WERK:/certs:ro,z" \
  -v "$WERK/manager.cfg:/usr/local/etc/haproxy/haproxy.cfg:ro,z" "$IMAGE" >/dev/null

adres="http://$("${CONTAINER[@]}" port "$MANAGER" 9180/tcp | head -n1)"

# Start het doorgeefluik met configuratie $1; de rest zijn extra argumenten. Faalt als hij niet luistert.
luik() {
  local cfg=$1
  shift

  "${CONTAINER[@]}" rm -f "$LUIK" >/dev/null 2>&1 || true
  "${CONTAINER[@]}" run -d --name "$LUIK" --network "container:$MANAGER" -e FSC_MANAGER=127.0.0.1:9443 "$@" -v "$WERK:/certs:ro,z" \
    -v "$cfg:/usr/local/etc/haproxy/haproxy.cfg:ro,z" "$IMAGE" >/dev/null

  for _ in $(seq 25); do
    [ "$(status)" != 000 ] && return 0
    [ "$("${CONTAINER[@]}" inspect -f '{{.State.Running}}' "$LUIK")" = true ] || return 1
    sleep 0.2
  done

  return 1
}

# De HTTP-status van een verzoek; zonder argumenten het gewone verzoek zonder token.
status() {
  local pad=/v1/contracts

  if [ $# -gt 0 ]; then
    pad=$1
    shift
  fi

  curl -s -o /dev/null -m 5 -w '%{http_code}' --path-as-is "$@" "$adres$pad" || true
}

readonly BEARER="Authorization: Bearer $TOKEN"
readonly GOED=(-e "BEHEERPORTAAL_TOKEN=$TOKEN" -e "FSC_MANAGER_NAAM=$NAAM")

verwacht() {
  local wat=$1 code=$2 gekregen
  shift 2
  gekregen=$(status "$@")

  if [ "$gekregen" = "$code" ]; then ok "$wat: $code"; else fout "$wat: verwacht $code, kreeg $gekregen"; fi
}

# --- wat erdoor mag, en wat niet ------------------------------------------------------------------

if ! luik "$CONFIG" "${GOED[@]}"; then
  fout "het doorgeefluik start niet: $("${CONTAINER[@]}" logs "$LUIK" 2>&1 | tail -n 5)"
  echo "ASSERTIES=$asserties"
  exit 1
fi

verwacht "de lijst lezen" 200 /v1/contracts -H "$BEARER"
verwacht "de lijst lezen met een maximum" 200 '/v1/contracts?limit=1000' -H "$BEARER"
verwacht "zonder token" 401 /v1/contracts
verwacht "met een ander token" 401 /v1/contracts -H "Authorization: Bearer anders"
verwacht "met een leeg token" 401 /v1/contracts -H "Authorization: Bearer "

for methode in POST PUT DELETE PATCH; do
  verwacht "$methode op de lijst" 405 /v1/contracts -H "$BEARER" -X "$methode"
done

for pad in /v1/contracts/x/accept /v1/contracts/x/revoke; do
  verwacht "PUT $pad" 405 "$pad" -H "$BEARER" -X PUT
  verwacht "GET $pad" 404 "$pad" -H "$BEARER"
done

for pad in / /v1/services /v1/contracts/ /v1/contracts/../services /v1/contracts%2f..%2fservices //v1/contracts /V1/CONTRACTS; do
  verwacht "GET $pad" 404 "$pad" -H "$BEARER"
done

if [ "$(curl -s -m 5 -H "$BEARER" "$adres/v1/contracts")" = '{"token":""}' ]; then
  ok "het token gaat niet mee naar de manager"
else
  fout "het token van het portaal komt bij de manager aan"
fi

if "${CONTAINER[@]}" logs "$LUIK" 2>&1 | grep -qF "$TOKEN"; then
  fout "het token staat in de log"
else
  ok "het token staat niet in de log"
fi

# --- instellingen die niet kloppen ----------------------------------------------------------------

if luik "$CONFIG" -e "BEHEERPORTAAL_TOKEN=$TOKEN" -e FSC_MANAGER_NAAM=iemand-anders.test; then
  verwacht "een manager met een andere naam in zijn certificaat" 503 /v1/contracts -H "$BEARER"
else
  fout "het doorgeefluik start niet met een andere naam"
fi

if luik "$CONFIG" -e "FSC_MANAGER_NAAM=$NAAM"; then fout "het doorgeefluik start zonder token"; else ok "zonder token start het niet"; fi
if luik "$CONFIG" -e "BEHEERPORTAAL_TOKEN=$TOKEN"; then fout "het doorgeefluik start zonder naam"; else ok "zonder naam van de manager start het niet"; fi

# --- mutaties: valt een regel weg, dan moet het verzoek erdoor komen ------------------------------

muteer() {
  local wat=$1 regel=$2
  shift 2

  grep -vF "$regel" "$CONFIG" > "$WERK/mutatie.cfg"

  if [ "$(grep -cF "$regel" "$CONFIG")" -ne 1 ] || ! luik "$WERK/mutatie.cfg" "${GOED[@]}"; then
    fout "mutatie '$wat' is niet uit te voeren"
  elif [ "$(status "$@")" = 200 ]; then
    ok "mutatie '$wat' laat door, dus de regel doet het werk"
  else
    fout "mutatie '$wat' verandert niets: de toets bewijst niet dat de regel werkt"
  fi
}

muteer "geen token nodig" "deny_status 401" /v1/contracts
muteer "elke methode" "deny_status 405" /v1/contracts -H "$BEARER" -X POST
muteer "elk pad" "deny_status 404" /v1/services -H "$BEARER"

echo
echo "ASSERTIES=$asserties"

[ "$mislukt" -eq 0 ] || { echo "Er zijn fouten"; exit 1; }
