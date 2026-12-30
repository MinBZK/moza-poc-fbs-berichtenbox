#!/usr/bin/env bash
# Draait de toetsen van de alertregels (beheer/meldingen/toetsen.yml) met promtool, in het image van
# Prometheus zelf. Daarna mutaties op een kopie, die moeten falen; anders bewijst een groene uitkomst
# niets.
#
# Vóór promtool controleert een Python-stap de opzet:
#   - `rule_files` noemt precies de regelbestanden in beheer/meldingen/, zodat een nieuwe dienst niet
#     buiten de toetsen valt (promtool zelf geeft bij een ontbrekend bestand alleen een warning);
#   - elke regel heeft minstens één toets waarin hij afgaat: een toets met `exp_alerts: []` bewijst
#     niet dat een regel kán melden;
#   - de annotaties van een verwachte melding vult hij aan uit de regel zelf (promtool vergelijkt ze
#     exact), met `{{ $labels.x }}` uit de verwachte labels. Noemt een sjabloon een label dat de
#     toets niet verwacht, dan is dat een fout en geen lege plek in de melding.
#
# Containerprogramma: podman als CONTAINER_HOST gezet is (lokaal), anders docker (de CI-runner).

set -euo pipefail

REPO_ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
readonly REPO_ROOT
readonly MELDINGEN="$REPO_ROOT/beheer/meldingen"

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

# Vooraf, zodat een ontbrekend hulpmiddel niet pas halverwege als een onbegrijpelijke fout opduikt.
# macOS levert geen `timeout` (coreutils noemt hem `gtimeout`) en geen PyYAML bij python3.
TIMEOUT_BIN=$(command -v timeout || command -v gtimeout || true)

if [ -z "$TIMEOUT_BIN" ]; then
  fout "timeout(1) ontbreekt (macOS: brew install coreutils)"
  echo "ASSERTIES=$asserties"
  exit 1
fi

if ! python3 -c 'import yaml' 2>/dev/null; then
  fout "python3 mist PyYAML (python3 -m pip install --user pyyaml)"
  echo "ASSERTIES=$asserties"
  exit 1
fi

# De pins van de demo-stack in compose.yaml, die Dependabot bijwerkt. Zo toetst de CI regels en
# configuratie met de versies die de demo en ZAD draaien, ook direct na een bump.
if ! PROMETHEUS_IMAGE=$("$REPO_ROOT/.github/scripts/compose-image.sh" docker.io/prom/prometheus) \
  || ! ALERTMANAGER_IMAGE=$("$REPO_ROOT/.github/scripts/compose-image.sh" docker.io/prom/alertmanager); then
  fout "geen bruikbare pin voor Prometheus of Alertmanager in compose.yaml"
  echo "ASSERTIES=$asserties"
  exit 1
fi

readonly PROMETHEUS_IMAGE ALERTMANAGER_IMAGE

WERK=$(mktemp -d)
trap 'rm -rf "$WERK"' EXIT

# Ophalen met een eigen grens: een hangende pull zou anders de hele job tot zijn timeout vasthouden,
# met de uitkomst van elke andere suite erbij.
for image in "$PROMETHEUS_IMAGE" "$ALERTMANAGER_IMAGE"; do
  if ! "${CONTAINER[@]}" image inspect "$image" >/dev/null 2>&1; then
    if ! "$TIMEOUT_BIN" 180 "${CONTAINER[@]}" pull -q "$image" >/dev/null; then
      fout "kon $image niet binnen drie minuten ophalen"
      echo "ASSERTIES=$asserties"
      exit 1
    fi
  fi
done

# Kopie van de regels plus een aangevulde toetsen.yml in $1; drukt per regel "positief <naam>" af.
klaarzetten() {
  local doel=$1 vreemd

  # Alleen gewone .yml-bestanden direct in de map: een <dienst>.yaml, een symlink of een submap zou
  # buiten de kopie, de rule_files-vergelijking en de toetsen vallen. Geen `-printf`: dat kent de find
  # van macOS niet.
  vreemd=$(find "$MELDINGEN" -mindepth 1 \( ! -path "$MELDINGEN/*.yml" -o ! -type f -o -path "$MELDINGEN/*/*" \) -print \
    | while IFS= read -r pad; do printf '%s ' "${pad#"$MELDINGEN"/}"; done)

  if [ -n "$vreemd" ]; then
    echo "in beheer/meldingen/ hoort alleen <naam>.yml, gevonden: $vreemd" >&2

    return 1
  fi

  mkdir -p "$doel"
  cp "$MELDINGEN"/*.yml "$doel/"

  python3 - "$doel" <<'PY'
import re
import sys
from pathlib import Path

import yaml

doel = Path(sys.argv[1])
toetsen = yaml.safe_load((doel / "toetsen.yml").read_text())

bestanden = {p.name for p in doel.glob("*.yml")} - {"toetsen.yml"}
if set(toetsen["rule_files"]) != bestanden:
    sys.exit(f"rule_files {sorted(toetsen['rule_files'])} is niet gelijk aan de regelbestanden {sorted(bestanden)}")

regels = {}
for naam in toetsen["rule_files"]:
    for groep in yaml.safe_load((doel / naam).read_text())["groups"]:
        for regel in groep["rules"]:
            regels[regel["alert"]] = regel.get("annotations", {})


def vul(tekst, labels, wat):
    def label(m):
        if m.group(1) not in labels:
            sys.exit(f"{wat}: het sjabloon noemt $labels.{m.group(1)}, dat de toets niet verwacht")
        return str(labels[m.group(1)])

    return re.sub(r"\{\{\s*\$labels\.(\w+)\s*\}\}", label, tekst)


positief = set()
for toets in toetsen["tests"]:
    for geval in toets.get("alert_rule_test", []):
        naam = geval["alertname"]
        if naam not in regels:
            sys.exit(f"toets '{toets['name']}' noemt onbekende melding {naam}")

        for verwacht in geval.get("exp_alerts") or []:
            positief.add(naam)
            if "exp_annotations" not in verwacht:
                labels = verwacht.get("exp_labels", {})
                verwacht["exp_annotations"] = {k: vul(v, labels, f"{toets['name']} / {naam}") for k, v in regels[naam].items()}

zonder = sorted(set(regels) - positief)
if zonder:
    sys.exit(f"regels zonder toets waarin ze afgaan: {', '.join(zonder)}")

for naam in sorted(regels):
    print(f"positief {naam}")

(doel / "toetsen.yml").write_text(yaml.safe_dump(toetsen, allow_unicode=True, sort_keys=False))
PY
}

promtool() {
  local map=$1 toets=${2:-.*}

  "${CONTAINER[@]}" run --rm --pull=never -v "$map:/r:ro,z" -w /r --entrypoint /bin/promtool "$PROMETHEUS_IMAGE" test rules --run "$toets" toetsen.yml
}

# --- de echte regels ------------------------------------------------------------------------------

if ! opzet=$(klaarzetten "$WERK/echt" 2>&1); then
  fout "de opzet van de toetsen klopt niet: $opzet"
  echo "ASSERTIES=$asserties"
  exit 1
fi

while IFS= read -r regel; do
  ok "${regel#positief } heeft een toets waarin hij afgaat"
done < <(grep '^positief ' <<<"$opzet")

if uitvoer=$(promtool "$WERK/echt" 2>&1); then
  ok "promtool: alle toetsen van de alertregels slagen"
else
  fout "promtool faalt op de alertregels:"
  echo "$uitvoer"
  echo "ASSERTIES=$asserties"
  # Zonder een groene basis zegt een mislukte mutatie niets.
  exit 1
fi

# --- de Prometheus van de demo-stack --------------------------------------------------------------

# De demo laadt dezelfde regels met een eigen configuratie, plus de hartslag van ZAD. Een
# regelbestand dat daar ontbreekt of verkeerd gespeld is, laat Prometheus zonder melding weg;
# promtool check config ziet het wel.
readonly DEMO_BEHEER="$REPO_ROOT/demo/beheer"
readonly ZAD_BEHEER="$REPO_ROOT/demo/environment/zad-beheer"

for cfg in prometheus.yml prometheus-hostnet.yml; do
  if uitvoer=$("${CONTAINER[@]}" run --rm --pull=never -v "$DEMO_BEHEER:/etc/fbs-beheer:ro,z" \
    -v "$MELDINGEN:/etc/fbs-meldingen:ro,z" \
    -v "$ZAD_BEHEER/hartslag.yml:/etc/regels-zad/hartslag.yml:ro,z" --entrypoint /bin/promtool "$PROMETHEUS_IMAGE" \
    check config "/etc/fbs-beheer/$cfg" 2>&1); then
    ok "promtool check config: demo/beheer/$cfg"
  else
    fout "promtool check config faalt op demo/beheer/$cfg: $(grep -v '^[[:space:]]*$' <<<"$uitvoer" | head -c 300)"
  fi
done

# De Prometheus van `test` op ZAD (demo/environment/zad-beheer): eigen paden en een tokenbestand, dat
# hier een nep-waarde krijgt.
neptoken=$(mktemp -p "$WERK")
echo nep > "$neptoken"

if uitvoer=$("${CONTAINER[@]}" run --rm --pull=never -v "$ZAD_BEHEER/prometheus.yml:/etc/prometheus/prometheus.yml:ro,z" \
  -v "$MELDINGEN:/etc/prometheus/regels:ro,z" -v "$neptoken:/etc/prometheus/beheerpoort-token:ro,z" \
  -v "$ZAD_BEHEER/hartslag.yml:/etc/prometheus/regels-zad/hartslag.yml:ro,z" \
  --entrypoint /bin/promtool "$PROMETHEUS_IMAGE" check config /etc/prometheus/prometheus.yml 2>&1); then
  ok "promtool check config: demo/environment/zad-beheer/prometheus.yml"
else
  fout "promtool check config faalt op demo/environment/zad-beheer/prometheus.yml: $(grep -v '^[[:space:]]*$' <<<"$uitvoer" | head -c 300)"
fi

# De drie configuraties noemen elk regelbestand; de twee van de demo verschillen alleen in hun targets
# (de hostnet-variant ziet de diensten op 127.0.0.1).
if uitvoer=$(python3 - "$DEMO_BEHEER" "$MELDINGEN" "$ZAD_BEHEER" 2>&1 <<'PY'
import pathlib, sys, yaml

beheer, meldingen, zad = (pathlib.Path(p) for p in sys.argv[1:])
bestanden = {p.name for p in meldingen.glob("*.yml") if p.name != "toetsen.yml"}
configs = {naam: yaml.safe_load((beheer / naam).read_text()) for naam in ("prometheus.yml", "prometheus-hostnet.yml")}
for naam, cfg in [*configs.items(), ("zad-beheer/prometheus.yml", yaml.safe_load((zad / "prometheus.yml").read_text()))]:
    # Alleen de regels uit beheer/meldingen/; de hartslag van ZAD toetst de lus hieronder apart.
    genoemd = {pathlib.PurePosixPath(p).name for p in cfg.get("rule_files", []) if "/regels-zad/" not in p}
    if genoemd != bestanden:
        sys.exit(f"{naam}: rule_files {sorted(genoemd)} is niet gelijk aan de regelbestanden {sorted(bestanden)}")
for naam, cfg in configs.items():
    # Zonder hartslag meldt het stelselportaal van de demo dat de monitoring zwijgt.
    if "/etc/regels-zad/hartslag.yml" not in cfg.get("rule_files", []):
        sys.exit(f"{naam}: laadt de hartslag /etc/regels-zad/hartslag.yml niet")
for cfg in configs.values():
    for job in cfg.get("scrape_configs", []) + cfg.get("alerting", {}).get("alertmanagers", []):
        job.pop("static_configs", None)
if configs["prometheus.yml"] != configs["prometheus-hostnet.yml"]:
    sys.exit("prometheus.yml en prometheus-hostnet.yml verschillen buiten hun targets")
PY
); then
  ok "de Prometheus-configuraties noemen elk regelbestand; die van de demo verschillen alleen in hun targets"
else
  fout "$uitvoer"
fi

# De Alertmanager-configuraties, met de versie uit compose.yaml: een bump die een veld weigert, valt
# anders pas op bij de start van de demo of bij een uitrol op ZAD.
for cfg in "$DEMO_BEHEER/alertmanager.yml" "$DEMO_BEHEER/alertmanager-hostnet.yml" "$ZAD_BEHEER/alertmanager.yml"; do
  if uitvoer=$("${CONTAINER[@]}" run --rm --pull=never -v "$cfg:/etc/alertmanager/alertmanager.yml:ro,z" \
    --entrypoint /bin/amtool "$ALERTMANAGER_IMAGE" check-config /etc/alertmanager/alertmanager.yml 2>&1); then
    ok "amtool check-config: ${cfg#"$REPO_ROOT"/}"
  else
    fout "amtool check-config faalt op ${cfg#"$REPO_ROOT"/}: $(grep -v '^[[:space:]]*$' <<<"$uitvoer" | head -c 300)"
  fi
done

# De Alertmanager van de demo verloopt zoals die van ZAD: dezelfde route, en de twee varianten van de
# demo verschillen alleen in het adres van de webhook. Het token ontbreekt lokaal bewust (dev).
if uitvoer=$(python3 - "$DEMO_BEHEER" "$ZAD_BEHEER" 2>&1 <<'PY'
import pathlib, sys, yaml

beheer, zad = (pathlib.Path(p) for p in sys.argv[1:])
# Het adres is de beheerpoort van het stelselportaal in compose.yaml, in hostnet op loopback.
verwacht = {
    "alertmanager.yml": "http://beheerconsole:28093/q/meldingen",
    "alertmanager-hostnet.yml": "http://127.0.0.1:28093/q/meldingen",
}
configs = {naam: yaml.safe_load((beheer / naam).read_text()) for naam in verwacht}
zad_route = yaml.safe_load((zad / "alertmanager.yml").read_text())["route"]
for naam, cfg in configs.items():
    if cfg["route"] != zad_route:
        sys.exit(f"demo/beheer/{naam}: route wijkt af van die van ZAD")
    webhooks = [w for o in cfg["receivers"] for w in o.get("webhook_configs", [])]
    if len(webhooks) != 1:
        sys.exit(f"demo/beheer/{naam}: verwacht precies één webhook, gevonden {len(webhooks)}")
    if webhooks[0].pop("url") != verwacht[naam]:
        sys.exit(f"demo/beheer/{naam}: de webhook gaat niet naar {verwacht[naam]}")
if configs["alertmanager.yml"] != configs["alertmanager-hostnet.yml"]:
    sys.exit("alertmanager.yml en alertmanager-hostnet.yml verschillen buiten het adres van de webhook")
PY
); then
  ok "de Alertmanager van de demo routeert zoals die van ZAD, naar de beheerpoort van het stelselportaal"
else
  fout "$uitvoer"
fi

# --- mutaties: een kapotte regel moet een toets laten falen ---------------------------------------

# Draait alleen de toets die de mutatie hoort te vangen: elke mutatie langs alle toetsen bracht deze
# suite tegen de timeout van de job. Een toetsnaam die niet bestaat, valt op als "blijft groen".
muteer() {
  local wat=$1 toets=$2 bestand=$3 van=$4 naar=$5 map uitvoer

  map="$WERK/mutatie-$asserties"
  klaarzetten "$map" >/dev/null

  python3 - "$map/$bestand" "$van" "$naar" <<'PY'
import sys
pad, van, naar = sys.argv[1:]
tekst = open(pad).read()
assert tekst.count(van) == 1, (pad, van)
open(pad, "w").write(tekst.replace(van, naar))
PY

  # Alleen een falende toets telt: een laadfout of een container die niet start, faalt ook, maar
  # bewijst niet dat de toetsen deze regel bewaken. Een toetsfout noemt de melding en het tijdstip; een
  # laadfout begint met de bestandsnaam.
  if uitvoer=$(promtool "$map" "^$toets" 2>&1); then
    fout "mutatie '$wat' blijft groen: de toetsen bewaken dit niet"
  elif grep -qE '^[[:space:]]+alertname: [A-Za-z0-9_]+, time: ' <<<"$uitvoer" \
    && ! grep -qE '^[^[:space:]]+\.yml: ' <<<"$uitvoer"; then
    ok "mutatie '$wat' wordt gevangen"
  else
    fout "mutatie '$wat' faalt om een andere reden dan een toets: $(grep -v '^[[:space:]]*$' <<<"$uitvoer" | head -c 300)"
  fi
}

muteer "drempel foutpercentage 50%" "foutpercentage geeft binnen tien minuten" berichtenmagazijn.yml 'omgeving!~"pr-.*", status!="429"}[5m])) > 0.05' 'omgeving!~"pr-.*", status!="429"}[5m])) > 0.5'
muteer "previews niet uitgesloten" "een preview meldt niet" stelselregister.yml 'fbs_stelseldocument_geldig_tot_seconds{dienst="stelselregister", omgeving!~"pr-.*"}' 'fbs_stelseldocument_geldig_tot_seconds{dienst="stelselregister"}'
muteer "429 telt als fout" "een bovengrens geeft geen foutmelding" berichtenuitvraag.yml 'omgeving!~"pr-.*", status=~"5.."}' 'omgeving!~"pr-.*", status=~"[45].."}'
muteer "magazijnen samengenomen" "het wissen staat stil" berichtenmagazijn.yml 'min by (omgeving, magazijn) (fbs_retentie_achterstand_oudste_seconds' 'min by (omgeving) (fbs_retentie_achterstand_oudste_seconds'
muteer "4xx telt als uitval" "een magazijn dat uitvalt" berichtenuitvraag.yml 'outcome=~"SERVER_ERROR|UNKNOWN"' 'outcome!="SUCCESS"'
muteer "wisronde zonder geheugen" "de wisronde blijft uit" berichtenmagazijn.yml '(max_over_time(fbs_retentie_laatste_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"}[3d]))' '(fbs_retentie_laatste_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"})'
muteer "elke oorzaak behalve een foutantwoord telt als certificaatfout" "een certificaatfout meldt per bestemming" berichtenmagazijn.yml 'oorzaak="tls_fout"}' 'oorzaak!="http_fout"}'
muteer "certificaatfout dooft te snel" "een certificaatfout meldt per bestemming" berichtenmagazijn.yml 'oorzaak="tls_fout"}[15m]' 'oorzaak="tls_fout"}[5m]'
muteer "wachtende aanmeldingen tellen als mislukt" "de publicatie staat stil" berichtenmagazijn.yml ', status="mislukt"}) > 0' '}) > 0'
muteer "een herstart lost mislukte aanmeldingen op" "de publicatie staat stil" berichtenmagazijn.yml 'status="mislukt"}) > 0
        for: 0m
        keep_firing_for: 20m' 'status="mislukt"}) > 0
        for: 0m'
muteer "een blijvend falende telling geeft Opgelost" "de telling faalt na een herstart" berichtenmagazijn.yml 'keep_firing_for: 20m' 'keep_firing_for: 15m'
muteer "herstel blijft te lang gemeld" "de publicatie staat stil" berichtenmagazijn.yml 'keep_firing_for: 20m' 'keep_firing_for: 25m'
muteer "tien weigeringen melden al" "een piek in geweigerde toegang" berichtenmagazijn.yml 'uitkomst="geweigerd"}[15m])) > 10' 'uitkomst="geweigerd"}[15m])) >= 10'
muteer "een storing telt als afkeuring" "een piek in afkeuringen" berichtenmagazijn.yml 'ongeldige_invoer|te_groot"}[30m])) / ' 'ongeldige_invoer|te_groot|interne_fout"}[30m])) / '
muteer "afkeuringen zonder ondergrens" "een piek in afkeuringen" berichtenmagazijn.yml '[30m])) > 20' '[30m])) > 0'
muteer "mislukte controles zonder aandeel" "een Profiel-service die het magazijn weigert" berichtenmagazijn.yml 'uitkomst="mislukt"}[15m])) > 5 and' 'uitkomst="mislukt"}[15m])) > 5 or'
muteer "een gezonde pod verbergt een pod zonder database" "een magazijn dat zijn database niet bereikt" berichtenmagazijn.yml 'min by (omgeving, magazijn) (fbs_database_bereikbaar' 'max by (omgeving, magazijn) (fbs_database_bereikbaar'
muteer "een gezonde pod verbergt een hangende meting" "een databasemeting die stilstaat" berichtenmagazijn.yml 'max by (omgeving, magazijn) (fbs_database_meting_leeftijd_seconds' 'min by (omgeving, magazijn) (fbs_database_meting_leeftijd_seconds'
muteer "verbindingen van pods opgeteld" "de verbindingen van de database" berichtenmagazijn.yml 'max by (omgeving, magazijn, grens) (' 'sum by (omgeving, magazijn, grens) ('
muteer "pools van pods opgeteld" "de pool van een pod" berichtenmagazijn.yml 'max by (omgeving, magazijn) (agroal_active_count' 'sum by (omgeving, magazijn) (agroal_active_count'
muteer "opschoonfout vergeten na een herstart" "het opschonen van de outbox mislukt" berichtenmagazijn.yml '(max_over_time(fbs_publicatie_opschonen_laatste_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"}[3d])) > max' '(fbs_publicatie_opschonen_laatste_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"}) > max'
muteer "geslaagde opschoonronde van een andere pod telt niet" "het opschonen van de outbox mislukt" berichtenmagazijn.yml '> max by (omgeving, magazijn) (max_over_time(fbs_publicatie_opschonen_laatste_geslaagde_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"}' '> min by (omgeving, magazijn) (max_over_time(fbs_publicatie_opschonen_laatste_geslaagde_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"}'
muteer "opschoonronde zonder geheugen" "het opschonen van de outbox blijft uit" berichtenmagazijn.yml '(time() - max by (omgeving, magazijn) (max_over_time(fbs_publicatie_opschonen_laatste_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"}[3d])))' '(time() - max by (omgeving, magazijn) (fbs_publicatie_opschonen_laatste_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"}))'
muteer "herstarts zonder drempel" "steeds herstarten" berichtenmagazijn.yml '[1h])) >= 3' '[1h])) >= 1'
muteer "verdwenen magazijn telt bij de wisronde" "de wisronde blijft uit" berichtenmagazijn.yml ' and on (omgeving, magazijn) group by (omgeving, magazijn) (process_uptime_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"})
        for: 15m' '
        for: 15m'
muteer "oude versie telt bij het opschonen" "het opschonen van de outbox blijft uit" berichtenmagazijn.yml ' and on (omgeving, magazijn) group by (omgeving, magazijn) (fbs_publicatie_opschonen_laatste_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"})
' ' and on (omgeving, magazijn) group by (omgeving, magazijn) (process_uptime_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"})
'
muteer "geslaagde opschoonronde vergeten na een herstart" "een mislukte opschoonronde na een herstart" berichtenmagazijn.yml '(max_over_time(fbs_publicatie_opschonen_laatste_geslaagde_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"}[3d]))' '(fbs_publicatie_opschonen_laatste_geslaagde_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"})'
muteer "opschoonfout te kort onthouden" "een mislukte opschoonronde na een herstart" berichtenmagazijn.yml '(max_over_time(fbs_publicatie_opschonen_laatste_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"}[3d])) > max' '(max_over_time(fbs_publicatie_opschonen_laatste_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"}[1d])) > max'
muteer "opschoonfout van een verdwenen magazijn" "een mislukte opschoonronde na een herstart" berichtenmagazijn.yml ' and on (omgeving, magazijn) group by (omgeving, magazijn) (max_over_time(fbs_publicatie_opschonen_laatste_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"}[15m]))' ''
muteer "een pod zonder ronde telt" "het opschonen van de outbox blijft uit" berichtenmagazijn.yml 'max by (omgeving, magazijn) (max_over_time(fbs_publicatie_opschonen_laatste_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"}[3d]))) > 129600' 'min by (omgeving, magazijn) (max_over_time(fbs_publicatie_opschonen_laatste_ronde_seconds{dienst="berichtenmagazijn", omgeving!~"pr-.*"}[3d]))) > 129600'
muteer "een gat in de metingen dooft" "het opschonen van de outbox blijft uit" berichtenmagazijn.yml '[12h] offset 36h' '[1h] offset 36h'
muteer "losse mislukkingen melden al" "berichtenuitvraag, weinig verkeer en een storing" berichtenuitvraag.yml '(increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant="dienst"}[15m])) > 0 and sum by (omgeving, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant!="geen"}[15m])) >= 3' '(increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant="dienst"}[15m])) > 0 and sum by (omgeving, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant!="geen"}[15m])) >= 1'
muteer "een storing met weinig verkeer blijft stil" "berichtenuitvraag, weinig verkeer en een storing" berichtenuitvraag.yml '(increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant="dienst"}[15m])) > 0 and sum by (omgeving, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant!="geen"}[15m])) >= 3' '(increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant="dienst"}[15m])) > 0 and sum by (omgeving, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant!="geen"}[15m])) >= 8'
muteer "een korte storing meldt door zonder eis op het eind" "berichtenuitvraag, een storing van enkele minuten" berichtenuitvraag.yml '(increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant!="geen"}[5m] offset 10m)) > 0 and sum by (omgeving, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant!="geen"}[5m])) > 0 unless sum by (omgeving, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant="koppeling"}[15m]))' '(increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant!="geen"}[5m] offset 10m)) > 0 unless sum by (omgeving, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant="koppeling"}[15m]))'
muteer "een korte storing meldt te vroeg zonder eis op het begin" "berichtenuitvraag, een storing van enkele minuten" berichtenuitvraag.yml '(increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant="dienst"}[15m])) > 0 and sum by (omgeving, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant!="geen"}[15m])) >= 3 and sum by (omgeving, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant!="geen"}[5m] offset 10m)) > 0' '(increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant="dienst"}[15m])) > 0 and sum by (omgeving, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant!="geen"}[15m])) >= 3'
muteer "elke koppelingsfout verbergt een storing bij de dienst" "berichtenuitvraag, weinig verkeer en een storing" berichtenuitvraag.yml 'unless sum by (omgeving, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant="koppeling"}[15m])) >= sum by (omgeving, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant="dienst"}[15m]))' 'unless sum by (omgeving, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenuitvraag", omgeving!~"pr-.*", kant="koppeling"}[15m])) > 0'
muteer "een geslaagde aanroep dooft een storing bij de dienst niet" "berichtenmagazijn, grenzen van MagazijnDienstOnbereikbaar" berichtenmagazijn.yml 'sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="koppeling"}[15m])) >= sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="dienst"}[15m])) unless sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="geen"}[15m])) > 0' 'sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="koppeling"}[15m])) >= sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="dienst"}[15m]))'
muteer "een geslaagde aanroep dooft een kapotte koppeling niet" "berichtenmagazijn, grenzen van MagazijnKoppelingStuk" berichtenmagazijn.yml 'sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="dienst"}[15m])) > sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="koppeling"}[15m])) unless sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="geen"}[15m])) > 0' 'sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="dienst"}[15m])) > sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="koppeling"}[15m]))'
muteer "bij een gelijke stand meldt geen van beide" "berichtenmagazijn, grenzen van MagazijnKoppelingStuk" berichtenmagazijn.yml 'unless sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="dienst"}[15m])) > sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="koppeling"}[15m]))' 'unless sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="dienst"}[15m])) >= sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="koppeling"}[15m]))'
muteer "bij een gelijke stand melden ze allebei" "berichtenmagazijn, grenzen van MagazijnDienstOnbereikbaar" berichtenmagazijn.yml 'unless sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="koppeling"}[15m])) >= sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="dienst"}[15m]))' 'unless sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="koppeling"}[15m])) > sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="dienst"}[15m]))'
muteer "de melding blijft niet na" "berichtenmagazijn, weinig verkeer laat MagazijnKoppelingStuk" berichtenmagazijn.yml 'sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="dienst"}[15m])) > sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="koppeling"}[15m])) unless sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="geen"}[15m])) > 0
        for: 0m
        keep_firing_for: 10m
' 'sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="dienst"}[15m])) > sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="koppeling"}[15m])) unless sum by (omgeving, magazijn, afhankelijkheid) (increase(fbs_afhankelijkheid_aanroep_seconds_count{dienst="berichtenmagazijn", omgeving!~"pr-.*", kant="geen"}[15m])) > 0
        for: 0m
'
muteer "for weg bij het foutpercentage" "binnen tien minuten na" berichtenuitvraag.yml 'status!="429"}[5m])) > 0.05
        for: 5m' 'status!="429"}[5m])) > 0.05
        for: 0m'

echo
echo "ASSERTIES=$asserties"

[ "$mislukt" -eq 0 ] || { echo "Er zijn fouten"; exit 1; }
