#!/usr/bin/env bash
# Fixture-tests voor compose-image.sh. Dat script bepaalt welke Prometheus de promtool-toetsen
# draaien en welke images de beheeromgeving op ZAD krijgt. Het werkt op een tekstuele match in
# compose.yaml, en die kan met elke opmaakwijziging omvallen.
#
# Elke assertie toetst naast de exitcode ook de uitvoer. Exitcode 1 betekent zowel "geen regel
# gevonden" als "de regel deugt niet"; zonder de melding blijft deze suite groen terwijl het script
# om de verkeerde reden faalt.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
SCRIPT="$HERE/compose-image.sh"

fails=0
geslaagd=0
ok()   { geslaagd=$((geslaagd + 1)); echo "OK: $1"; }
fout() { echo "FAIL: $1" >&2; fails=$((fails + 1)); }

WERKMAP=$(mktemp -d)
trap 'rm -rf "$WERKMAP"' EXIT

# Elke fixture zijn eigen bestand, zodat een test niet op de resten van een vorige leunt.
compose_met() {
  local bestand
  bestand=$(mktemp "$WERKMAP/compose.XXXXXX")

  printf '%s\n' "$@" > "$bestand"
  printf '%s' "$bestand"
}

# `|| STATUS=$?` en niet `set +e`: een onverwachte fout in de rest van de suite moet nog steeds
# afbreken.
draai() {
  STATUS=0
  UITVOER=$(COMPOSE="$1" "$SCRIPT" "${@:2}" 2>&1) || STATUS=$?
}

verwacht_image() {
  local wat=$1 bestand=$2 pad=$3 verwacht=$4

  draai "$bestand" "$pad"

  if [ "$STATUS" -eq 0 ] && [ "$UITVOER" = "$verwacht" ]; then
    ok "$wat"
  else
    fout "$wat — exit $STATUS, uitvoer: $UITVOER"
  fi
}

verwacht_fout() {
  local wat=$1 bestand=$2 pad=$3 fragment=$4

  draai "$bestand" "$pad"

  if [ "$STATUS" -eq 1 ] && [[ "$UITVOER" == *"$fragment"* ]]; then
    ok "$wat"
  else
    fout "$wat — exit $STATUS, uitvoer: $UITVOER"
  fi
}

# Verzonnen images: een echte tag hier zou de pin-guard (infra-image-pins) als vindplaats tellen, en
# dan faalt de eerstvolgende bump op een pin die niet uniform is.
PAD=docker.io/voorbeeld/app
DIGEST="sha256:$(printf 'a%.0s' {1..64})"
ANDER="sha256:$(printf 'b%.0s' {1..64})"
REF="$PAD:1.2.3@$DIGEST"

# --- de vormen die in compose.yaml kunnen staan ---

verwacht_image "tag met digest" \
  "$(compose_met "  app:" "    image: $REF" "    profiles: [demo]")" "$PAD" "$REF"

verwacht_image "dubbele aanhalingstekens worden gestript" \
  "$(compose_met "    image: \"$REF\"")" "$PAD" "$REF"

verwacht_image "enkele aanhalingstekens worden gestript" \
  "$(compose_met "    image: '$REF'")" "$PAD" "$REF"

verwacht_image "commentaar en witruimte achter de referentie" \
  "$(compose_met "    image: $REF   # Dependabot bumpt deze regel")" "$PAD" "$REF"

verwacht_image "een tag met een v en een punt" \
  "$(compose_met "    image: docker.io/voorbeeld/tool:v0.28.1@$DIGEST")" \
  docker.io/voorbeeld/tool "docker.io/voorbeeld/tool:v0.28.1@$DIGEST"

# Een image waarvan het pad met dat van een ander begint, telt niet mee; anders zou de tweede
# vindplaats als dubbele pin gelden, of de verkeerde winnen.
verwacht_image "een image met een langer pad telt niet mee" \
  "$(compose_met "    image: $PAD-exporter:1.0@$ANDER" "    image: $REF")" "$PAD" "$REF"

verwacht_image "andere images in hetzelfde bestand tellen niet mee" \
  "$(compose_met "    image: docker.io/voorbeeld/ander:3.0@$ANDER" "    image: $REF" "    image: voorbeeld-los:7")" "$PAD" "$REF"

# --- wat geen antwoord oplevert ---

verwacht_fout "geen regel voor het image" \
  "$(compose_met "    image: docker.io/voorbeeld/ander:3.0@$DIGEST")" "$PAD" "vond er 0"

# De punt in `docker.io` is geen regex-joker.
verwacht_fout "de punt in het register telt letterlijk" \
  "$(compose_met "    image: dockerxio/voorbeeld/app:1.2.3@$DIGEST")" "$PAD" "vond er 0"

verwacht_fout "een ander register met hetzelfde pad" \
  "$(compose_met "    image: ghcr.io/voorbeeld/app:1.2.3@$DIGEST")" "$PAD" "vond er 0"

verwacht_fout "alleen in commentaar" \
  "$(compose_met "    # image: $REF")" "$PAD" "vond er 0"

verwacht_fout "twee regels met hetzelfde image" \
  "$(compose_met "    image: $REF" "    image: $PAD:1.2.2@$ANDER")" "$PAD" "vond er 2"

verwacht_fout "twee regels met dezelfde pin" \
  "$(compose_met "    image: $REF" "    image: $REF")" "$PAD" "vond er 2"

# Zonder digest weet niemand wat er draait; zonder tag biedt Dependabot geen bump meer aan.
for ref in "$PAD:1.2.3" "$PAD@$DIGEST" "$PAD:@$DIGEST" "$PAD:1.2.3@" \
  "$PAD:1.2.3@sha256:$(printf 'a%.0s' {1..63})" "$PAD:1.2.3@sha256:$(printf 'A%.0s' {1..64})" \
  "$PAD:1.2.3@sha512:$(printf 'a%.0s' {1..64})" "$PAD:1.2.3@$DIGEST@$ANDER" "$PAD:1.2.3:x@$DIGEST"; do
  verwacht_fout "vorm '${ref#"$PAD"}'" "$(compose_met "    image: $ref")" "$PAD" "heeft niet de vorm"
done

draai "$WERKMAP/bestaat-niet.yaml" "$PAD"

if [ "$STATUS" -eq 1 ] && [[ "$UITVOER" == *"niet te lezen"* ]]; then
  ok "een ontbrekende compose.yaml"
else
  fout "een ontbrekende compose.yaml — exit $STATUS, uitvoer: $UITVOER"
fi

verwacht_gebruik() {
  local wat=$1
  shift
  STATUS=0
  UITVOER=$(COMPOSE="$(compose_met "    image: $REF")" "$SCRIPT" "$@" 2>&1) || STATUS=$?

  if [ "$STATUS" -eq 2 ] && [[ "$UITVOER" == *"gebruik:"* ]]; then
    ok "$wat"
  else
    fout "$wat — exit $STATUS, uitvoer: $UITVOER"
  fi
}

verwacht_gebruik "zonder argument"
verwacht_gebruik "met een leeg argument" ""
verwacht_gebruik "met twee argumenten" "$PAD" extra

# --- de echte compose.yaml ---

# De scripts die deze pins lezen, draaien pas bij een uitrol of in een containerjob. Hier blijkt
# eerder dat een image uit compose.yaml verdwenen is of een andere vorm kreeg.
for pad in docker.io/prom/prometheus docker.io/prom/alertmanager docker.io/grafana/grafana; do
  STATUS=0
  UITVOER=$("$SCRIPT" "$pad" 2>&1) || STATUS=$?

  if [ "$STATUS" -eq 0 ] && [[ "$UITVOER" == "$pad":*@sha256:* ]]; then
    ok "compose.yaml pint $pad"
  else
    fout "compose.yaml pint $pad — exit $STATUS, uitvoer: $UITVOER"
  fi
done

# Het script helpt alleen zolang niemand de pin elders overschrijft. Een letterlijke kopie met
# dezelfde versie haalt de pin-guard nog, maar faalt bij de eerstvolgende bump in de merge queue.
# `docs/plans/` citeert de pin van toen en rolt niets uit.
STATUS=0
UITVOER=$(git -C "$HERE/../.." grep -nIE '(prom/prometheus|prom/alertmanager|grafana/grafana)[:@]' \
  -- . ':!compose.yaml' ':!docs/plans/' 2>&1) || STATUS=$?

if [ "$STATUS" -eq 1 ]; then
  ok "geen letterlijke pin van Prometheus, Alertmanager of Grafana buiten compose.yaml"
else
  fout "geen letterlijke pin van Prometheus, Alertmanager of Grafana buiten compose.yaml — exit $STATUS: $UITVOER"
fi

if [ "$fails" -eq 0 ]; then
  echo "Alle tests geslaagd."
fi

echo "ASSERTIES=$geslaagd"

if [ "$fails" -ne 0 ]; then
  echo "$fails assertie(s) gefaald." >&2
  exit 1
fi
