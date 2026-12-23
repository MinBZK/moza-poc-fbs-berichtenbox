#!/usr/bin/env bash
# shellcheck source-path=SCRIPTDIR
# Start de demo-stack en kiest zelf de werkbare modus: docker, bridge of hostnet (zie
# demo/lib/podman-modus.sh voor wat ze betekenen en hoe de keuze valt). Dezelfde werkwijze als
# demo/environment/<peer>/deploy/local/up.sh voor de FSC-peer-harnessen.
#
# In hostnet komt er een derde compose-bestand bovenop de basis en de podman-overlay. Dat bestand
# heeft geen healthchecks (zie de reden daar), dus start die modus uitsluitend via dit script: een
# kale `up -d` meldt daar succes zodra de containers gestart zijn, ook als Postgres nog
# initialiseert. In bridge doen de healthchecks uit compose.yaml dat werk wél.
#
# Gebruik:
#   demo/up.sh [up]                 # modus automatisch bepalen en starten
#   MODUS=hostnet demo/up.sh        # forceren
#   DEMO_HOST=10.0.0.5 demo/up.sh
#   demo/up.sh down [-v]            # afbreken, met de bestanden van de laatste start
#   demo/up.sh ps                   # status
#   demo/up.sh compose <args…>      # elk ander compose-commando, bv. `logs -f berichtenuitvraag`
#
# De modus van de laatste start staat in demo/generated/.modus; `down`, `ps` en `compose` lezen
# hem terug, zodat geen vervolgcommando met minder compose-bestanden de stack half omzet.
#
# DEMO_HOST is het adres waaronder het stelseldocument de magazijnen noemt; default localhost. Het
# verandert geen bind: op dat adres zijn ze pas bereikbaar met DEMO_BIND=0.0.0.0 (zie compose.yaml
# en de toelichting bij de laatste controle onderaan dit script).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

# shellcheck source=lib/podman-modus.sh
. "$ROOT/demo/lib/podman-modus.sh"

# De basis draait ook op Docker; de podman-modi zijn overlays erop. Podman gaat voor zodra het op
# PATH staat — Docker kiezen naast podman gaat via DOCKER_HOST (zie modus_engine).
# shellcheck disable=SC2034  # gelezen door modus_engine en modus_past_op_engine.
MODUS_DOCKER_TOEGESTAAN=1

MODUS_BESTAND="$ROOT/demo/generated/.modus"
COMMANDO="${1:-up}"
if [ "$#" -gt 0 ]; then shift; fi

case "$COMMANDO" in
    up|down|ps|compose) ;;
    *)
        echo "Onbekend commando '$COMMANDO'; kies up, down, ps of compose <args…>." >&2
        exit 2
        ;;
esac

if [ "$COMMANDO" = "up" ] && [ "$#" -gt 0 ]; then
    echo "\`up\` neemt geen argumenten; gebruik \`compose up …\` voor een gerichte start." >&2
    exit 2
fi

export DEMO_HOST="${DEMO_HOST:-localhost}"

# De realm van de lokale Keycloak wordt alleen in een nieuwe container ingelezen. Met de hash van het
# bestand in zijn omgeving maakt compose hem opnieuw aan zodra het bestand verandert, en anders niet.
# Alleen als het bestand er is: `ps` en `down` hebben de hash niet nodig, en draaien ook buiten de repo.
FBS_REALM_SHA=""
REALM_BESTAND="$ROOT/demo/keycloak/fbs-demo-realm.json"

if [ -r "$REALM_BESTAND" ]; then
    FBS_REALM_SHA="$(python3 -c 'import hashlib, sys; print(hashlib.sha256(open(sys.argv[1], "rb").read()).hexdigest()[:16])' "$REALM_BESTAND")"
fi

export FBS_REALM_SHA

# DEMO_BIND stuurt op welk hostadres compose publiceert (zie compose.yaml). Alleen loopback of de
# wildcard: elke controle in dit script gaat over 127.0.0.1, en dat adres blijft bij beide
# bereikbaar. Bij een specifiek adres (`DEMO_BIND=10.0.0.5`) zouden die probes 180 seconden lang
# aflopen en de start laten falen terwijl de stack gezond draait.
case "${DEMO_BIND:-127.0.0.1}" in
    127.0.0.1|0.0.0.0) ;;
    *)
        echo "FOUT: DEMO_BIND='${DEMO_BIND}' wordt niet ondersteund; gebruik 127.0.0.1 (default) of 0.0.0.0." >&2
        echo "      De controles in dit script gaan over 127.0.0.1; een specifiek adres laat ze aflopen." >&2
        exit 2
        ;;
esac

# Doorgeven aan compose én aan de generator vanaf één plek; beide hebben hun eigen default. De
# grootste ondernemer heeft honderd aangesloten organisaties, waarvan twee echt, dus onder de 98
# weigert de generator — daar valt van die ondernemer niets te bouwen.
export DEMO_MAGAZIJNEN="${DEMO_MAGAZIJNEN:-98}"

DEMO_IMAGES=(
    localhost/fbs-demo/fbs-beheerconsole:demo
    localhost/fbs-demo/fbs-berichtenmagazijn:demo
    localhost/fbs-demo/fbs-berichtenuitvraag:demo
    localhost/fbs-demo/fbs-demo-console:demo
    localhost/fbs-demo/fbs-demo-personas:demo
    localhost/fbs-demo/fbs-magazijnportaal:demo
    localhost/fbs-demo/fbs-magazijn-simulator:demo
    localhost/fbs-demo/fbs-stelselregister:demo
)

# --- gereedschap, engine en modus -------------------------------------------------------------

if [ "$COMMANDO" = "up" ]; then
    modus_gereedschap curl python3 openssl
else
    modus_gereedschap
fi

modus_engine
modus_compose_kiezen

if [ "$COMMANDO" = "up" ]; then
    echo "[1/4] netwerkmodus bepalen"
    modus_voor_start "$MODUS_BESTAND" demo/up.sh docker bridge hostnet
else
    modus_teruglezen "$MODUS_BESTAND" demo/up.sh docker bridge hostnet
fi

# De portaalversie bepaalt de set compose-bestanden net zo goed als de modus. Zonder vastleggen
# zou een vervolgcommando in een nieuwe shell de Berichtenbox stil terugzetten op de gepinde versie.
# Een expliciet gezette variabele wint en wordt het nieuwe vastgelegde punt; `down` wist hem.
PORTAAL_IMAGE="${PORTAAL_IMAGE:-$(modus_instelling "$MODUS_BESTAND" PORTAAL_IMAGE)}"
INSTELLINGEN=()

if [ -n "$PORTAAL_IMAGE" ]; then
    export PORTAAL_IMAGE
    INSTELLINGEN+=("PORTAAL_IMAGE=$PORTAAL_IMAGE")
fi

if [ "$COMMANDO" != "up" ] && [ "$COMMANDO" != "down" ] && [ -s "$MODUS_BESTAND" ]; then
    modus_onthouden "$MODUS_BESTAND" "${INSTELLINGEN[@]+"${INSTELLINGEN[@]}"}"
fi

C=("${COMPOSE_BIN[@]}" -f compose.yaml)

case "$MODUS" in
    bridge) C+=(-f compose.podman.yaml) ;;
    hostnet) C+=(-f compose.podman.yaml -f compose.podman-hostnet.yaml) ;;
esac

# De overlay alleen meegeven wanneer de variabele gezet is: hij draagt `:?` en zou een gewone start
# anders afbreken met de vraag om een waarde.
if [ -n "$PORTAAL_IMAGE" ]; then
    C+=(-f compose.portaal-versie.yaml)

    if [ "$COMMANDO" = "up" ]; then
        echo "[1/4] berichtenbox: $PORTAAL_IMAGE (PORTAAL_IMAGE overschrijft de pin)"
    fi
fi

C+=(--profile demo)

case "$COMMANDO" in
    down)
        "${C[@]}" down "$@"
        rm -f "$MODUS_BESTAND"
        exit 0
        ;;
    ps)
        exec "${C[@]}" ps "$@"
        ;;
    compose)
        exec "${C[@]}" "$@"
        ;;
esac

modus_render_controleren "${C[@]}"
modus_engine_bereikbaar
modus_poorten_vrij "${C[@]}"

echo "[2/4] artefacten genereren"
# Docker adresseert op container-DNS, net als bridge, en krijgt dus dezelfde artefacten.
if [ "$MODUS" = "hostnet" ]; then
    "$ROOT/demo/podman-prepare.sh" hostnet
else
    "$ROOT/demo/podman-prepare.sh" bridge
fi
# De sleutelketen van het stelselregister. Maakt alleen wat ontbreekt; een bestaande root blijft
# staan, zodat een app die hem heeft vastgelegd na een herstart van de stack blijft werken.
"$ROOT/demo/environment/stelselregister/pki/maak-keten.sh"
# De root voor het stelselportaal, dat hem als waarde neemt en niet als bestand: één regel met \n,
# die compose in een waarde tussen dubbele aanhalingstekens terugzet naar regeleinden.
# Losse toewijzing: errexit grijpt niet in bij een command substitution binnen een argument, en een
# lege waarde start het portaal stil zonder root.
ROOT_PEM="$ROOT/demo/environment/stelselregister/pki/out/root.pem"

if [ ! -s "$ROOT_PEM" ]; then
    echo "FOUT: $ROOT_PEM ontbreekt of is leeg. Herstel: demo/up.sh down, verwijder" >&2
    echo "      demo/environment/stelselregister/pki/out en start opnieuw (de root in ca/ blijft)." >&2
    exit 1
fi

ROOT_PEM_REGEL="$(awk '{ printf "%s\\n", $0 }' "$ROOT_PEM")"
printf 'STELSELDOCUMENT_ROOT_PEM="%s"\n' "$ROOT_PEM_REGEL" > "$ROOT/demo/generated/beheerconsole.env"

# --- starten ----------------------------------------------------------------------------------

# Podman kent de eigen images als `localhost/…`, Docker zonder dat voorvoegsel; de overlay van de
# podman-modi zet de namen daarom om, en hier wordt per engine de eigen naam opgevraagd.
ontbrekende_images() {
    local image

    for image in "${DEMO_IMAGES[@]}"; do
        if [ "$PODMAN_RUNTIME" -eq 1 ]; then
            podman image exists "$image" || echo "$image"
        else
            docker image inspect "${image#localhost/}" >/dev/null 2>&1 || echo "${image#localhost/}"
        fi
    done
}

ONTBREEKT=()

# Geen `mapfile`: die bestaat pas vanaf bash 4 en macOS levert bash 3.2 als /bin/bash.
while IFS= read -r image; do ONTBREEKT+=("$image"); done < <(ontbrekende_images)

if [ "${#ONTBREEKT[@]}" -gt 0 ]; then
    echo "Deze demo-images ontbreken lokaal:" >&2
    printf '  %s\n' "${ONTBREEKT[@]}" >&2
    echo "Bouw ze eerst met jib (zie docs/demo-runbook.md §2)." >&2
    exit 1
fi

# Bewijst dat ónze container draait. Dat is in een gedeelde netns de enige betrouwbare controle:
# een poortprobe daar kan net zo goed beantwoord worden door een service die de gebruiker al had
# draaien, terwijl onze container op 'address already in use' is gestopt. Het containerlog noemt
# dan precies welke poort bezet was.
vereis_draaiend() {
    local svc uit fout

    fout="$(mktemp -t vereis-draaiend.XXXXXX)"

    for svc in "$@"; do
        # stderr apart houden: podman schrijft bij elke compose-aanroep een provider-banner naar
        # stderr, en die zou de leeg-test — de eigenlijke controle — altijd laten slagen.
        if ! uit="$("${C[@]}" ps -q --status running "$svc" 2>"$fout")"; then
            echo "FOUT: kon de status van '$svc' niet opvragen: $(tail -3 "$fout")" >&2
            rm -f "$fout"
            exit 1
        fi

        if [ -z "$uit" ]; then
            echo "FOUT: container '$svc' draait niet." >&2
            "${C[@]}" logs --tail=30 "$svc" >&2 || true
            rm -f "$fout"
            exit 1
        fi
    done

    rm -f "$fout"
}

# wacht_op <label> <compose-service|-> <commando…>
wacht_op() {
    local naam="$1" svc="$2" eind=$((SECONDS + 180)) uitvoer status
    shift 2

    while :; do
        # `status=$?` ná een `if` leest de status van het if-statement (altijd 0), niet die van
        # de conditie; vandaar de else-tak.
        #
        # stdin dicht: met opgevangen uitvoer sluit `compose exec` (v5) pas af als stdin sluit, en
        # dat is hier de terminal. Hij negeert bovendien SIGTERM; zonder `-k` hing het script dan
        # eindeloos in plaats van na de wachttijd te stoppen.
        if uitvoer="$("$TIMEOUT_BIN" -k 5 10 "$@" 2>&1 </dev/null)"; then
            break
        else
            status=$?
        fi

        if [ "$SECONDS" -ge "$eind" ]; then
            echo "TIMEOUT: $naam kwam niet omhoog (laatste exit $status)." >&2

            if [ "$status" -eq 124 ] || [ "$status" -eq 137 ]; then
                echo "  de laatste poging liep in de timeout van 10s" >&2
            fi

            if [ -n "$uitvoer" ]; then
                printf '%s\n' "$uitvoer" >&2
            fi

            if [ "$svc" != "-" ]; then
                "${C[@]}" logs --tail=30 "$svc" >&2 || true
            fi

            exit 1
        fi

        sleep 2
    done

    echo "  ✓ $naam"
}

INFRA=(redis postgres-a postgres-b postgres-uitvraag postgres-simulator profiel-service
       magazijn-a magazijn-b aanmeld-stub notificatie-stub toxiproxy keycloak)
SERVICES=(berichtenmagazijn-a berichtenmagazijn-b magazijn-simulator berichtenuitvraag demo-console
          demo-personas stelselregister portaal demo-proxy prometheus alertmanager grafana
          beheerconsole magazijnportaal-a magazijnportaal-b)

# Vóór de eerste container: ook een start die halverwege faalt, moet met `down` op te ruimen zijn.
mkdir -p "$(dirname "$MODUS_BESTAND")"
modus_onthouden "$MODUS_BESTAND" "${INSTELLINGEN[@]+"${INSTELLINGEN[@]}"}"

echo "[3/4] infra starten ($MODUS)"
"${C[@]}" up -d "${INFRA[@]}"

# `up -d` geeft 0 zodra een container gestart is, ook als hij een seconde later crasht; daarom
# eerst de containerstatus, dan pas de functionele probes.
vereis_draaiend "${INFRA[@]}"

# Postgres-b, het LDV-logboek van de uitvraag en de database van de simulator luisteren in hostnet
# op hun eigen PGPORT (5433, 5434 en 5435), in bridge intern gewoon op 5432; `pg_isready` draait
# binnen de container en volgt die keuze.
PGPORT_B=5432
PGPORT_UITVRAAG=5432
PGPORT_SIMULATOR=5432
[ "$MODUS" = "hostnet" ] && PGPORT_B=5433 && PGPORT_UITVRAAG=5434 && PGPORT_SIMULATOR=5435

wacht_op "redis"      redis      "${C[@]}" exec -T redis redis-cli ping
wacht_op "postgres-a" postgres-a "${C[@]}" exec -T postgres-a pg_isready -U berichtenmagazijn -d berichtenmagazijn
wacht_op "postgres-b" postgres-b "${C[@]}" exec -T postgres-b pg_isready -U berichtenmagazijn -d berichtenmagazijn -p "$PGPORT_B"
wacht_op "postgres-uitvraag" postgres-uitvraag "${C[@]}" exec -T postgres-uitvraag pg_isready -U ldv -d ldv_logging -p "$PGPORT_UITVRAAG"

# Deze twee draaien vanaf de host: in bridge via de gepubliceerde poort, in hostnet via diezelfde
# poort in de gedeelde netns. Zonder ze meldt het script succes terwijl register of
# profielvoorkeuren onbereikbaar zijn.
wacht_op "profiel-service" profiel-service curl -sSf --max-time 3 http://127.0.0.1:8089/__admin/mappings
wacht_op "postgres-simulator" postgres-simulator "${C[@]}" exec -T postgres-simulator \
    pg_isready -U magazijnsimulator -d magazijnsimulator -p "$PGPORT_SIMULATOR"
# De realm zelf en niet alleen health: zonder geïmporteerde realm is Keycloak ook ready, en dan start
# geen portaal.
wacht_op "keycloak (realm fbs-demo)" keycloak curl -sSf --max-time 3 -o /dev/null \
    http://127.0.0.1:8180/realms/fbs-demo/.well-known/openid-configuration

# De portalen vragen een login. Onder het profiel dev nemen ze ook een bearer-token aan; token()
# haalt er een bij de lokale Keycloak met de password-grant die de client in de demo-realm toestaat.
# Elke fout zegt van wie hij komt: een 401 van Keycloak en een 401 van een portaal lijken anders op
# elkaar.
PORTAAL_API='
import json, sys, urllib.error, urllib.parse, urllib.request

def token(wie):
    login = urllib.parse.urlencode({"grant_type": "password", "client_id": "beheerportaal",
        "client_secret": "lokale-demo-beheerportaal-geheim-niet-voor-productie",
        "username": wie, "password": wie}).encode()
    try:
        antwoord = urllib.request.urlopen(
            "http://127.0.0.1:8180/realms/fbs-demo/protocol/openid-connect/token", login, timeout=3)
    except urllib.error.HTTPError as e:
        reden = e.read()[:200].decode("utf-8", "replace")
        sys.exit(f"Keycloak geeft geen token voor {wie}: HTTP {e.code} {reden}")
    except urllib.error.URLError as e:
        sys.exit(f"Keycloak onbereikbaar: {e.reason}")
    return json.load(antwoord)["access_token"]

def portaal(poort, pad, wie="alice"):
    verzoek = urllib.request.Request(f"http://127.0.0.1:{poort}{pad}",
        headers={"Authorization": "Bearer " + token(wie), "Accept": "application/json"})
    try:
        return json.load(urllib.request.urlopen(verzoek, timeout=3))
    except urllib.error.HTTPError as e:
        sys.exit(f"portaal {poort}, {pad} als {wie}: HTTP {e.code}")

def inlogpagina(poort):
    # Het begin van de code-flow, zoals een browser: zonder sessie stuurt / naar Keycloak, en die
    # toont de inlogpagina alleen als hij client en terugkeer-URI kent.
    verzoek = urllib.request.Request(f"http://127.0.0.1:{poort}/", headers={"Accept": "text/html"})
    try:
        adres = urllib.request.urlopen(verzoek, timeout=3).geturl()
    except urllib.error.HTTPError as e:
        sys.exit(f"portaal {poort}: de inlogpagina van Keycloak geeft HTTP {e.code} (client of terugkeer-URI onbekend?)")
    if ":8180/" not in adres:
        sys.exit(f"portaal {poort}: / stuurt niet naar Keycloak maar naar {adres}")
'
wacht_op "keycloak geeft een token" keycloak python3 -c "$PORTAAL_API"'
token("alice")'

# Elke proxy afzonderlijk controleren, niet of de admin-API leeft en ook niet of één bekende naam
# er staat. Toxiproxy stopt namelijk bij de eerste listener die niet kan binden, laat de rest van
# het bestand ongeladen en blijft daarna gezond draaien met een status 200 op `GET /proxies` — dus
# noch de containerstatus noch een steekproef op één naam ziet het. In een gedeelde netns is een
# bezette proxy-poort een reëel geval, en de keten is dan stil kapot.
PROXY_BRON="$ROOT/toxiproxy/proxies.json"

if [ "$MODUS" = "hostnet" ]; then
    PROXY_BRON="$ROOT/demo/generated/proxies-host.json"
fi

# Niet alleen de namen vergelijken maar ook waar elke proxy luistert en naartoe stuurt. De
# demo-console maakt de proxies namelijk zélf aan en zet ze elke reconcile-ronde terug; staan haar
# adressen niet op deze modus ingesteld, dan houdt Toxiproxy dezelfde zes namen over met upstreams
# die hier niet bestaan. Op namen alleen is dat niet te zien, en de keten is dan stil kapot.
#
# Als tekst in een variabele en niet als shell-functie: `wacht_op` draait zijn commando onder
# timeout(1), en die kan geen functie aanroepen.
PROXY_CHECK='
import json, sys, urllib.request

def sleutel(proxy):
    # Toxiproxy geeft een listen op 0.0.0.0 terug als "[::]:<poort>"; alleen de poort vergelijken.
    return proxy["name"], proxy["listen"].rsplit(":", 1)[-1], proxy["upstream"]

verwacht = {sleutel(p) for p in json.load(open(sys.argv[1]))}
actief = {sleutel(p) for p in json.load(urllib.request.urlopen("http://127.0.0.1:8474/proxies", timeout=3)).values()}
afwijkend = verwacht - actief

if afwijkend:
    print("proxies wijken af van " + sys.argv[1] + ":", file=sys.stderr)

    for naam, poort, upstream in sorted(afwijkend):
        print(f"  verwacht {naam} op poort {poort} naar {upstream}", file=sys.stderr)

    print("  actief: " + ", ".join(f"{n}:{p}->{u}" for n, p, u in sorted(actief)), file=sys.stderr)
    sys.exit(1)
'

wacht_op "toxiproxy" toxiproxy python3 -c "$PROXY_CHECK" "$PROXY_BRON"

# Een poortprobe bewijst niet dat ónze container antwoordde: crasht hij op een bezette poort, dan
# neemt de bestaande host-service het antwoord over. Daarom na afloop opnieuw de status.
vereis_draaiend "${INFRA[@]}"

echo "[4/4] services starten en afwachten"
"${C[@]}" up -d "${SERVICES[@]}"
# Prometheus en Alertmanager lezen hun configuratie alleen bij het starten, en `up` maakt ze niet
# opnieuw aan als alleen een gemount bestand veranderde. Zonder dit draait een tweede start met de
# regels en de meldroute van de vorige.
"${C[@]}" up -d --force-recreate --no-deps prometheus alertmanager
# Pas na de recreate: tot dan stuurt de vorige Alertmanager nog hartslagen, en die bewijzen niets
# over de configuratie van deze start.
HARTSLAG_VANAF="$(date +%s)"
# De demo-proxy is nginx, en nginx zoekt de adressen van zijn bestemmingen één keer op, bij het
# starten. Draaide hij al terwijl `up` de diensten erachter opnieuw startte, dan kregen die in bridge
# een nieuw IP en stuurt nginx nog naar het oude: elke aanroep loopt dan in een timeout. Een herstart
# laat hem opnieuw opzoeken.
"${C[@]}" restart demo-proxy
vereis_draaiend "${SERVICES[@]}"

wacht_op "berichtenmagazijn-a" berichtenmagazijn-a curl -sSf --max-time 3 http://127.0.0.1:8090/q/health/ready
wacht_op "berichtenmagazijn-b" berichtenmagazijn-b curl -sSf --max-time 3 http://127.0.0.1:8091/q/health/ready
wacht_op "magazijn-simulator"  magazijn-simulator  curl -sSf --max-time 3 http://127.0.0.1:8092/q/health/ready
wacht_op "uitvraag"            berichtenuitvraag   curl -sSf --max-time 3 http://127.0.0.1:8086/q/health/ready
wacht_op "stelselregister"     stelselregister     curl -sSf --max-time 3 http://127.0.0.1:8094/q/health/ready
wacht_op "beheerconsole"       beheerconsole       curl -sSf --max-time 3 http://127.0.0.1:8093/q/health/ready
wacht_op "magazijnportaal-a"   magazijnportaal-a   curl -sSf --max-time 3 http://127.0.0.1:8190/q/health/ready
wacht_op "magazijnportaal-b"   magazijnportaal-b   curl -sSf --max-time 3 http://127.0.0.1:8191/q/health/ready
wacht_op "console"             demo-console        curl -sSf --max-time 3 http://127.0.0.1:8095/
wacht_op "portaal"             portaal             curl -sSf --max-time 3 -o /dev/null http://127.0.0.1:8096/
# Via de proxy, want dat is het adres waarop de demo gegeven wordt; een probe op de container zelf
# zou een kapotte route naar de personadienst niet opmerken.
wacht_op "demo-proxy"          demo-proxy          curl -sSf --max-time 3 http://127.0.0.1:8097/api/demo/personas
# Beheer: Prometheus is pas klaar als hij zijn regels geladen heeft, Alertmanager als zijn configuratie
# geldig is, en Grafana als de database er is.
wacht_op "prometheus"          prometheus          curl -sSf --max-time 3 http://127.0.0.1:9095/-/ready
wacht_op "alertmanager"        alertmanager        curl -sSf --max-time 3 http://127.0.0.1:9096/-/ready
wacht_op "grafana"             grafana             curl -sSf --max-time 3 http://127.0.0.1:3095/api/health

# Health zegt niet of het stelselportaal het document kan toetsen: zonder root, met een andere
# uitgever of zonder stelselregister is het ook ready. Daarom de uitkomst zelf. En de meldketen,
# schakel voor schakel: Prometheus leest elk target, de hartslag gaat af, en het portaal ontvangt hem
# na deze start. Een hartslag van vóór de start telt niet: het portaal bewaart hem in het geheugen,
# dus een tweede start zou anders op een oude slagen.
STELSEL_CHECK="$PORTAAL_API"'
v = portaal(8093, "/api/v1/stelsel")["verificatie"]
status, reden = v["status"], v.get("reden", "geen reden")
sys.exit(0 if status == "GELDIG" else f"stelseldocument: {status} ({reden})")
'
TARGETS_CHECK='
import json, sys, urllib.request
targets = json.load(urllib.request.urlopen("http://127.0.0.1:9095/api/v1/targets", timeout=3))["data"]["activeTargets"]
niet_up = [t["scrapeUrl"] + ": " + t["health"] + " " + t.get("lastError", "") for t in targets if t["health"] != "up"]
sys.exit("; ".join(niet_up) if niet_up else (0 if targets else "geen targets"))
'
WATCHDOG_CHECK='
import json, sys, urllib.request
alerts = json.load(urllib.request.urlopen("http://127.0.0.1:9095/api/v1/alerts", timeout=3))["data"]["alerts"]
sys.exit(0 if any(a["labels"].get("alertname") == "Watchdog" and a["state"] == "firing" for a in alerts) else "Watchdog gaat niet af")
'
# Zonder fromisoformat: Python vóór 3.11 (macOS) leest geen fractie van negen cijfers met een Z.
HARTSLAG_CHECK="$PORTAAL_API"'
from datetime import datetime, timezone
h = portaal(8093, "/api/v1/meldingen").get("laatsteHartslag")
if not h:
    sys.exit("nog geen hartslag van Alertmanager")
t = datetime.strptime(h[:19], "%Y-%m-%dT%H:%M:%S").replace(tzinfo=timezone.utc).timestamp()
sys.exit(0 if t >= float(sys.argv[1]) - 2 else f"laatste hartslag {h} is van vóór deze start")
'
wacht_op "stelselportaal toetst het stelseldocument" beheerconsole python3 -c "$STELSEL_CHECK"
# Elk magazijnportaal vindt zijn eigen magazijn in datzelfde document.
AANSLUITING_CHECK="$PORTAAL_API"'
for poort in (8190, 8191):
    a = portaal(poort, "/api/v1/aansluiting")
    if a["verificatie"]["status"] != "GELDIG" or "inschrijving" not in a:
        sys.exit(f"portaal {poort}: {a}")
'
wacht_op "magazijnportalen vinden hun inschrijving"  stelselregister python3 -c "$AANSLUITING_CHECK"
wacht_op "prometheus leest elk target"               prometheus    python3 -c "$TARGETS_CHECK"
wacht_op "hartslag gaat af in prometheus"            prometheus    python3 -c "$WATCHDOG_CHECK"
wacht_op "hartslag in het stelselportaal"            alertmanager  python3 -c "$HARTSLAG_CHECK" "$HARTSLAG_VANAF"
# De beheerpoorten van de magazijnportalen: niemand stuurt er meldingen heen, dus alleen of ze
# luisteren. Zonder -f: elk HTTP-antwoord telt.
wacht_op "beheerpoort magazijnportaal-a" magazijnportaal-a curl -sS --max-time 3 -o /dev/null http://127.0.0.1:28190/q/meldingen
wacht_op "beheerpoort magazijnportaal-b" magazijnportaal-b curl -sS --max-time 3 -o /dev/null http://127.0.0.1:28191/q/meldingen
# Inloggen op elk portaal: de inlogpagina (client en terugkeer-URI), en de rollen van bob. Die heeft
# meekijker in het stelselportaal en bij magazijn A, en niets bij B; zo valt een verwisselde of
# ontbrekende MAGAZIJN_OIN op, want health is ook groen als het inloggen kapot is.
INLOGGEN_CHECK="$PORTAAL_API"'
for poort, verwacht in ((8093, ["meekijker"]), (8190, ["meekijker"]), (8191, [])):
    inlogpagina(poort)
    rollen = portaal(poort, "/api/v1/ik", "bob")["rollen"]
    if rollen != verwacht:
        sys.exit(f"portaal {poort}: bob heeft {rollen}, verwacht {verwacht}")
'
wacht_op "inloggen op de drie portalen" keycloak python3 -c "$INLOGGEN_CHECK"

# Opnieuw, nu de console draait: die maakt de proxies zelf aan en overschrijft daarmee wat er uit
# het bestand geladen was. Wijken haar adressen af van deze modus, dan blijkt dat pas hier — de
# eerdere controle draaide voordat ze bestond.
wacht_op "toxiproxy (na de console)" demo-console python3 -c "$PROXY_CHECK" "$PROXY_BRON"

# Ook de infra opnieuw: die draagt tijdens het starten van de services de zwaarste last
# (migraties, vier tegelijk verbindende clients) en is sinds de vorige controle niet meer bekeken.
vereis_draaiend "${INFRA[@]}" "${SERVICES[@]}"

# Bewust GEEN probe op $DEMO_HOST: het bedieningspaneel bindt standaard op loopback (geen
# authenticatie, en POST /api/demo/legen doet een TRUNCATE op beide magazijn-databases). Een probe
# op een ander adres zou dus per definitie aflopen op een timeout en de start laten falen terwijl
# de stack gezond draait. DEMO_HOST stuurt alleen de magazijnadressen in het stelseldocument. Van
# een andere machine kom je bij de demo via een tunnel naar de demo-proxy,
# bijvoorbeeld `ssh -L 8097:127.0.0.1:8097 <host>`: het portaal zet zijn persona-cookie met
# `Secure`, en dat bewaart een browser over gewone HTTP alleen voor loopback.
if [ "$DEMO_HOST" != "localhost" ]; then
    echo "Let op: DEMO_HOST zet alleen de magazijnadressen in het stelseldocument; de demo zelf (poort"
    echo "       8097) luistert op ${DEMO_BEDIENING_BIND:-127.0.0.1}. Open hem via een tunnel naar 127.0.0.1:8097"
    echo "       (zie docs/demo-runbook.md §5b): op een ander adres onthoudt het portaal geen persona."
fi

echo
# Bewust de loopback-URL en niet ${DEMO_HOST}: de demo-proxy bindt standaard alleen op 127.0.0.1,
# dus een kopieerbare regel met een ander adres wijst naar iets dat niet bestaat.
echo "Draait ($MODUS). Demo: http://127.0.0.1:8097/bediening/"
echo "Beheer: http://127.0.0.1:3095/ (Grafana), http://127.0.0.1:9095/alerts (Prometheus) en http://127.0.0.1:9096/ (Alertmanager)"
echo "Beheerportalen: http://127.0.0.1:8093/ (stelselportaal), http://127.0.0.1:8190/ en http://127.0.0.1:8191/ (magazijnportaal naast A en B)"
echo "  Inloggen als alice (alle rollen) of bob (meekijker), wachtwoord gelijk aan de naam; Keycloak: http://localhost:8180/admin/ (admin/admin)"
