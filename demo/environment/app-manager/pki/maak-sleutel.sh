#!/usr/bin/env bash
# Maakt de sleutel waarmee de demo-App Manager credentials ondertekent, de regels waarmee het
# stelselregister die App Manager in het stelseldocument zet, en de regels waarmee de
# magazijn-simulator zijn credentials aanneemt.
#
#   ./maak-sleutel.sh          maakt een sleutel als die er nog niet is; de properties elke keer opnieuw
#   ./maak-sleutel.sh <map>    hetzelfde in een andere map, als absoluut pad: een eigen sleutel voor
#                              een gedeelde omgeving, los van die van de demo op deze machine
#
# Uitvoer (standaard onder out/, buiten git, zie .gitignore), per afnemer een eigen map:
#   out/app-manager/sleutel.pem                   private key (PKCS#8) en public key (SPKI), voor
#                                                 APP_MANAGER_SLEUTEL_PAD; alleen voor de eigenaar
#   out/stelselregister/app-managers.properties   alleen de publieke coördinaten, voor
#                                                 SMALLRYE_CONFIG_LOCATIONS van het stelselregister
#   out/magazijn-simulator/app-managers.properties
#                                                 dezelfde coördinaten onder de prefix van de
#                                                 simulator, voor diens SMALLRYE_CONFIG_LOCATIONS
#
# OIN, kid en geldigheid zijn de defaults van de App Manager, zodat die alleen het pad nodig heeft.
# Een bestaande sleutel blijft staan: App Manager, stelseldocument en simulator houden zo na elke
# start dezelfde. Voor een nieuwe sleutel: gooi de uitvoermap weg, draai dit script en start App
# Manager, stelselregister en simulator opnieuw.
set -euo pipefail

UIT="${1:-out}"

if [[ $# -gt 0 && "$UIT" != /* ]]; then
    echo "gebruik: maak-sleutel.sh [absoluut pad van de uitvoermap]" >&2
    exit 2
fi

cd "$(dirname "$0")"

OIN="00000000000000001100"
NAAM="Demo-App Manager"
KID="app-manager-1"
GELDIG_TOT="2099-01-01T00:00:00Z"

SLEUTEL="$UIT/app-manager/sleutel.pem"
PROPERTIES="$UIT/stelselregister/app-managers.properties"
SIMULATOR="$UIT/magazijn-simulator/app-managers.properties"

command -v openssl >/dev/null || { echo "openssl ontbreekt" >&2; exit 1; }
command -v python3 >/dev/null || { echo "python3 ontbreekt" >&2; exit 1; }

# Alleen een map die dit script zelf maakt, of de eigen out/ (ook als absoluut pad opgegeven), gaat
# hieronder open voor anderen: een bestaande map die iemand opgeeft, zoals de homedir, houdt zijn
# rechten. Faalt de eerste run in een nieuwe map halverwege, gooi die map dan weg; anders blijft hij
# dicht.
eigen_map=false

if [[ ! -e "$UIT" ]]; then
    eigen_map=true
elif [[ "$(CDPATH='' cd -- "$UIT" && pwd -P)" == "$(pwd -P)/out" ]]; then
    eigen_map=true
fi

umask 077
mkdir -p "$UIT/app-manager" "$UIT/stelselregister" "$UIT/magazijn-simulator"

tijdelijk=()
trap 'rm -f "${tijdelijk[@]+"${tijdelijk[@]}"}"' EXIT

if [[ ! -s "$SLEUTEL" ]]; then
    ec="$(mktemp "$UIT/app-manager/.ec.XXXXXX")"
    nieuw="$(mktemp "$UIT/app-manager/.sleutel.XXXXXX")"
    tijdelijk+=("$ec" "$nieuw")

    # Via ecparam en pkcs8 in plaats van genpkey: dat werkt ook met de LibreSSL van macOS, en de
    # App Manager leest alleen een PRIVATE KEY-blok (PKCS#8), geen EC PRIVATE KEY.
    openssl ecparam -name prime256v1 -genkey -noout -out "$ec"
    openssl pkcs8 -topk8 -nocrypt -in "$ec" -out "$nieuw"
    openssl ec -in "$ec" -pubout 2>/dev/null >> "$nieuw"
    # Pas op zijn plek als hij compleet is: een half bestand zou de volgende run voor een sleutel houden.
    mv "$nieuw" "$SLEUTEL"
    echo "nieuwe sleutel gemaakt: $(realpath "$SLEUTEL")"
fi

# Uit de private key afgeleid en niet uit het PUBLIC KEY-blok: de App Manager ondertekent met de
# private key, dus het document hoort naar díe sleutel te wijzen. Een P-256-SPKI is altijd 91
# bytes: een vaste kop van 27 bytes tot en met de 04 van een ongecomprimeerd punt, dan x en y van
# 32 bytes. Een afwijkende kop zou coördinaten van verkeerde plekken opleveren.
coordinaten="$(openssl pkey -in "$SLEUTEL" -pubout -outform DER | python3 -c '
import base64, sys

der = sys.stdin.buffer.read()
kop = bytes.fromhex("3059301306072a8648ce3d020106082a8648ce3d03010703420004")

if len(der) != 91 or not der.startswith(kop):
    sys.exit("de sleutel is geen P-256-sleutel in de verwachte vorm")

b64url = lambda b: base64.urlsafe_b64encode(b).rstrip(b"=").decode()
print(b64url(der[27:59]), b64url(der[59:91]))
')"
read -r X Y <<<"$coordinaten"

# Elk bestand pas op zijn plek als het compleet is. De container van het stelselregister draait onder
# een eigen gebruiker en leest zijn map via een bind-mount; de coördinaten zijn publiek. De map van de
# App Manager blijft alleen voor de eigenaar.
publiceer() {
    local doel="$1" nieuw

    nieuw="$(mktemp "$(dirname "$doel")/.properties.XXXXXX")"
    tijdelijk+=("$nieuw")
    cat > "$nieuw"
    chmod 644 "$nieuw"
    mv "$nieuw" "$doel"
    chmod 755 "$(dirname "$doel")"
}

if [[ "$eigen_map" == true ]]; then
    chmod 755 "$UIT"
fi

publiceer "$PROPERTIES" <<PROPERTIES
# Gemaakt door demo/environment/app-manager/pki/maak-sleutel.sh, uit app-manager/sleutel.pem ernaast.
stelseldocument.app-managers."${OIN}".naam=${NAAM}
stelseldocument.app-managers."${OIN}".sleutels."${KID}".x=${X}
stelseldocument.app-managers."${OIN}".sleutels."${KID}".y=${Y}
stelseldocument.app-managers."${OIN}".sleutels."${KID}".geldig-tot=${GELDIG_TOT}
PROPERTIES

# Dezelfde sleutel: de simulator neemt zijn App Managers uit de configuratie, niet uit het
# stelseldocument. Zonder deze regels neemt geen gesimuleerd magazijn een credential aan.
publiceer "$SIMULATOR" <<PROPERTIES
# Gemaakt door demo/environment/app-manager/pki/maak-sleutel.sh, uit app-manager/sleutel.pem ernaast.
simulator.rechtstreeks.app-managers."${OIN}".sleutels."${KID}".x=${X}
simulator.rechtstreeks.app-managers."${OIN}".sleutels."${KID}".y=${Y}
simulator.rechtstreeks.app-managers."${OIN}".sleutels."${KID}".geldig-tot=${GELDIG_TOT}
PROPERTIES

echo "sleutel van de App Manager: $(realpath "$SLEUTEL")"
echo "voor het stelselregister:   $(realpath "$PROPERTIES")"
echo "voor de magazijn-simulator: $(realpath "$SIMULATOR")"
echo "  ${OIN} kid=${KID} x=${X} y=${Y}"
