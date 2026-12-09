#!/usr/bin/env bash
# Stelt vast dat elk image dat een build-job hoort te publiceren, ook in het register staat, in een
# vorm die ook een arm64-node start.
#
# Een build die `BUILD SUCCESS` meldt, bewijst niet dat er iets gepubliceerd is: een push die stil
# niets doet, een pom zonder jib-extensie of een `quarkus.container-image.name` die afwijkt van wat de
# uitrol verwacht, eindigen allemaal groen. Daarom het register zelf vragen, op de naam en tag die de
# uitrol meegeeft.
#
# De vorm telt mee omdat de demo ook op een cluster op een Mac draait (k3d, arm64). Containerd daar
# weigert een index zonder linux/arm64 ("no match for platform"); een provenance-attestation naast
# amd64 maakt van een `docker build` al zo'n index. Een los manifest start daar wel, onder
# emulatie, zoals de jib-images.
#
# Elk ontbrekend of verkeerd gevormd image wordt gemeld, niet alleen het eerste: wie er één
# repareert, hoort niet pas bij de volgende run van de tweede te horen. Een lege lijst faalt ook —
# dan meet deze controle niets.
#
# Met IMAGES_ANONIEM=1 vraagt het script hetzelfde zonder login, met een lege docker-configuratie.
# ZAD haalt images anoniem op: een pakket dat (nog) privé is, levert anders een groene uitrol op
# waarvan de pod nooit start.
#
# Gebruik:
#   [IMAGES_ANONIEM=1] images-gepubliceerd.sh <registry>/<owner> <tag> <naam>...

set -euo pipefail

# Overschrijfbaar zodat de unittests het register kunnen onderscheppen zonder netwerk.
DOCKER=${IMAGES_DOCKER:-docker}
readonly POGINGEN=3
readonly WACHT=${IMAGES_WACHT:-5}
readonly ANONIEM=${IMAGES_ANONIEM:-0}

# Print het manifest van $1 zoals het register het teruggeeft. Een mislukte opvraging is niet per se
# een ontbrekend image: een 5xx of een netwerkhik krijgt nog twee kansen. Zit het image er wél, dan
# kost dit niets.
manifest() {
  local ref=$1 poging raw

  for poging in $(seq "$POGINGEN"); do
    # De foutmelding van de laatste poging bewaren, in een bestand: deze functie draait in een
    # subshell. Anoniem onderscheidt die melding "privé" van "niet bereikt".
    if raw=$("$DOCKER" buildx imagetools inspect --raw "$ref" 2>"$FOUTBESTAND"); then
      printf '%s\n' "$raw"
      return 0
    fi

    if [ "$poging" -lt "$POGINGEN" ]; then
      sleep "$WACHT"
    fi
  done

  return 1
}

# Slaagt voor een los image-manifest, of een index met linux/arm64 erin. Leest het manifest van stdin;
# wat geen van beide is, ook onleesbare JSON, faalt.
op_arm64_te_starten() {
  jq -e 'if has("manifests")
    then any(.manifests[]; .platform.os == "linux" and .platform.architecture == "arm64")
    else has("config") end' >/dev/null 2>&1
}

# Wat er wél stond, voor de melding: zonder zie je niet of de build-vlag zijn werk deed.
vorm() {
  jq -r '(.mediaType // "een manifest zonder mediaType")
    + (if has("manifests") then " met " + ([.manifests[].platform | "\(.os)/\(.architecture)"] | join(", ")) else "" end)' \
    2>/dev/null || echo "een onleesbaar manifest"
}

main() {
  if [ "$#" -lt 3 ]; then
    echo "::error title=Publicatiecontrole meet niets::Gebruik: $0 <registry>/<owner> <tag> <naam>... — zonder images valt er niets te controleren."

    exit 1
  fi

  # Zonder jq zou elk image als verkeerd gevormd lezen.
  if ! command -v jq >/dev/null; then
    echo "::error title=Publicatiecontrole zonder jq::jq ontbreekt; de vorm van de manifests is niet te controleren."

    exit 1
  fi

  local basis=$1 tag=$2
  shift 2

  # Werkmap voor de foutmelding van de laatste opvraging, en anoniem voor de docker-configuratie.
  WERK=$(mktemp -d)
  trap 'rm -rf "$WERK"' EXIT
  FOUTBESTAND=$WERK/fout

  if [ "$ANONIEM" = 1 ]; then
    # Een configuratie zonder credentials, ook niet die van een eerdere `docker login`. Niet leeg: bij
    # een config zonder auths zoekt de CLI zelf een credential store, en die kan er wel een hebben.
    DOCKER_CONFIG=$WERK/docker
    export DOCKER_CONFIG
    mkdir "$DOCKER_CONFIG"
    printf '{"auths":{"anoniem.invalid":{}}}\n' >"$DOCKER_CONFIG/config.json"

    # Zonder de buildx-plugin (die bij sommige installaties onder ~/.docker staat) faalt elke
    # opvraging, en zou elk pakket ten onrechte als privé gemeld worden.
    if ! "$DOCKER" buildx version >/dev/null 2>&1; then
      echo "::error title=Publicatiecontrole meet niets::buildx is niet te vinden met een eigen DOCKER_CONFIG; de anonieme controle kan niets vragen."

      exit 1
    fi
  fi

  local naam ref raw laatste_fout ontbrekend=() niet_op_arm64=()

  for naam in "$@"; do
    ref="$basis/$naam:$tag"

    if ! raw=$(manifest "$ref"); then
      laatste_fout=$(cat "$FOUTBESTAND" 2>/dev/null || true)

      if [ "$ANONIEM" = 1 ] && grep -qiE 'denied|unauthorized|forbidden|401|403' <<<"$laatste_fout"; then
        echo "::error title=Image niet anoniem op te halen::$naam is zonder login niet op te halen als $ref; ZAD haalt images anoniem op, dus de pod zou niet starten. Zet het pakket op public."
      elif [ "$ANONIEM" = 1 ]; then
        echo "::error title=Register niet bereikt::$naam is anoniem niet opgevraagd als $ref, maar niet omdat het privé is: $(head -c 300 <<<"$laatste_fout")"
      else
        echo "::error title=Image niet gepubliceerd::$naam staat niet in het register als $ref; de uitrol zou een image zetten dat niet bestaat."
      fi

      ontbrekend+=("$naam")
    elif ! op_arm64_te_starten <<<"$raw"; then
      echo "::error title=Image niet te starten op arm64::$naam staat als $ref in het register als $(vorm <<<"$raw"), niet als los manifest of als index met linux/arm64; containerd op een arm64-node, zoals k3d op een Mac, weigert het. Bouw het met docker build --provenance=false, of voor beide platforms."
      niet_op_arm64+=("$naam")
    elif [ "$ANONIEM" = 1 ]; then
      echo "Anoniem op te halen: $ref"
    else
      echo "Gepubliceerd: $ref"
    fi
  done

  if [ "${#ontbrekend[@]}" -gt 0 ]; then
    if [ "$ANONIEM" = 1 ]; then
      echo "Niet anoniem op te halen: ${ontbrekend[*]}" >&2
    else
      echo "Niet gepubliceerd: ${ontbrekend[*]}" >&2
    fi
  fi

  if [ "${#niet_op_arm64[@]}" -gt 0 ]; then
    echo "Niet te starten op arm64: ${niet_op_arm64[*]}" >&2
  fi

  if [ "${#ontbrekend[@]}" -gt 0 ] || [ "${#niet_op_arm64[@]}" -gt 0 ]; then
    exit 1
  fi
}

main "$@"
