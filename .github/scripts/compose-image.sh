#!/usr/bin/env bash
#
# Print de gepinde referentie van een infra-image uit compose.yaml.
#
# Dependabot werkt alleen compose.yaml bij. Een script dat hetzelfde image ergens anders draait (de
# promtool-toetsen, de beheeromgeving op ZAD) leest de pin hier. Zo is een bump in één PR compleet,
# en blijft er geen tweede vindplaats achter op de oude versie.
#
# Gebruik: compose-image.sh <register/pad>, bijvoorbeeld docker.io/grafana/grafana. Er moet precies
# één regel zijn, met tag én digest; anders exit 1, met de reden op stderr.
set -euo pipefail

REPO_ROOT=${REPO_ROOT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}
COMPOSE=${COMPOSE:-$REPO_ROOT/compose.yaml}

if [ $# -ne 1 ] || [ -z "$1" ]; then
  echo "gebruik: $0 <register/pad>, bijvoorbeeld docker.io/grafana/grafana" >&2
  exit 2
fi

readonly PAD=$1

if [ ! -f "$COMPOSE" ] || [ ! -r "$COMPOSE" ]; then
  echo "$COMPOSE is niet te lezen" >&2
  exit 1
fi

# Letterlijk vergelijken, niet als regex: de punt in `docker.io` zou anders elk teken matchen. Na het
# pad moet de tag of de digest beginnen, zodat `prom/prometheus` geen `prom/prometheus-exporter`
# oppikt. Aanhalingstekens zijn geldige YAML maar horen niet bij de referentie.
mapfile -t treffers < <(
  awk -v pad="$PAD" '
    /^[[:space:]]*image:/ {
      ref = $0
      sub(/^[[:space:]]*image:[[:space:]]*/, "", ref)
      sub(/[[:space:]]+#.*$/, "", ref)
      sub(/[[:space:]]+$/, "", ref)
      gsub(/["\047]/, "", ref)
      if (index(ref, pad ":") == 1 || index(ref, pad "@") == 1) print ref
    }' "$COMPOSE"
)

# Een tweede service met hetzelfde image kan een andere pin hebben. Dan is er geen goed antwoord, en
# zou de eerste regel stilzwijgend winnen.
if [ "${#treffers[@]}" -ne 1 ]; then
  echo "verwachtte precies één image-regel voor ${PAD} in ${COMPOSE}, maar vond er ${#treffers[@]}" >&2
  exit 1
fi

image=${treffers[0]}

# Tag én digest. De digest legt vast wat er draait. De tag is wat Dependabot vergelijkt en wat een
# mens leest; zonder tag biedt Dependabot geen bump meer aan.
if ! [[ ${image#"$PAD"} =~ ^:[A-Za-z0-9_][A-Za-z0-9._-]{0,127}@sha256:[0-9a-f]{64}$ ]]; then
  echo "'${image}' heeft niet de vorm <pad>:<tag>@sha256:<64 hex-tekens>" >&2
  exit 1
fi

printf '%s\n' "$image"
