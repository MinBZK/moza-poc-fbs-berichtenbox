#!/usr/bin/env bash
# SPDX-License-Identifier: EUPL-1.2
#
# Controleert de charts fbs-dienst en fbs-demo zonder cluster: lint, schema's, beleidsregels en de
# renders die moeten falen. Draait in ci-scripts.yml en lokaal; vereist helm, conftest en kubeconform.
#
#   charts/controleer.sh
#
# Een fout die hier boven komt, komt anders pas in het cluster boven: als een pod niet start of
# een route een 500 geeft.
set -euo pipefail

CHARTS=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
CHART="$CHARTS/fbs-dienst"
POLICY="$CHARTS/policy"

# De versie van de clusters op het fieldlab van Fundament.
KUBERNETES_VERSIE=1.36.0
# Schema's, elk gepind op een commit: zonder pin kan de uitkomst veranderen zonder diff hier. De
# CRD-catalogus staat op Gateway API 1.6.1 (experimental), de versie die de Envoy-plug-in van
# Fundament installeert.
K8S_SCHEMAS='https://raw.githubusercontent.com/yannh/kubernetes-json-schema/f7d855e49c34b039c9ef2196444910275e31e09e/{{.NormalizedKubernetesVersion}}-standalone{{.StrictSuffix}}/{{.ResourceKind}}{{.KindSuffix}}.json'
CRD_SCHEMAS='https://raw.githubusercontent.com/datreeio/CRDs-catalog/501527ab9c40c827144c8f45945b25a023e344ce/{{.Group}}/{{.ResourceKind}}_{{.ResourceAPIVersion}}.json'

# De diensten die de chart moet kunnen installeren. Bij naam, zodat een verdwenen values-bestand
# opvalt in plaats van een kleinere lus op te leveren.
DIENSTEN=(berichtenuitvraag berichtenmagazijn magazijnportaal stelselregister)

# Het exacte aantal controles en een ondergrens voor de rego-tests, zodat een geschrapte controle
# of een rego-test die niet meer laadt opvalt in plaats van een kortere, groene run op te leveren.
# Elke wijziging van het aantal is zo een zichtbare diff.
VERWACHTE_CONTROLES=578
MINIMUM_REGO_TESTS=124

for gereedschap in helm conftest kubeconform; do
  if ! command -v "$gereedschap" >/dev/null; then
    echo "FOUT: $gereedschap ontbreekt op het PATH." >&2
    exit 2
  fi
done

WERK=$(mktemp -d)
trap 'rm -rf "$WERK"' EXIT
mkdir -p "$WERK/schemas"

fouten=0
geslaagd=0

ok() {
  geslaagd=$((geslaagd + 1))
  echo "OK: $*"
}

fout() {
  fouten=$((fouten + 1))
  echo "FOUT: $*"
}

# conftest slaagt ook als een namespace geen enkele regel heeft (een hernoemd package), en meldt
# warnings en exceptions zonder te falen. Daarom: geslaagd, minstens één test, geen warning, geen
# exception. $1 = label, rest = argumenten voor conftest test.
conftest_met_regels() {
  local label=$1 uitvoer
  shift

  if ! uitvoer=$(conftest test --no-color --fail-on-warn "$@" 2>&1); then
    printf '%s\n' "$uitvoer"
    fout "$label"
  elif grep -q '^0 tests' <<<"$uitvoer"; then
    printf '%s\n' "$uitvoer"
    fout "$label: geen enkele regel geëvalueerd"
  elif ! grep -q ', 0 exceptions' <<<"$uitvoer"; then
    printf '%s\n' "$uitvoer"
    fout "$label: een exception schakelt regels uit"
  else
    ok "$label"
  fi
}

# Telt een vaste tekst in een render. $1 = label, $2 = beschrijving, $3 = tekst, $4 = aantal.
toets_aantal() {
  local label=$1 wat=$2 tekst=$3 verwacht=$4 gevonden
  gevonden=$(grep -cF -- "$tekst" "$WERK/$label.yaml" || true)

  if [ "$gevonden" -eq "$verwacht" ]; then
    ok "$label: $wat"
  else
    fout "$label: $wat ('$tekst' ${gevonden}x, verwacht ${verwacht}x)"
  fi
}

# Een render die moet slagen, zonder verdere controle. $1 = label, rest = argumenten voor helm.
# Ook hier TOETS_CHART en TOETS_RELEASE.
toets_slaagt() {
  local label=$1
  shift

  if helm template "${TOETS_RELEASE:-fbs}" "${TOETS_CHART:-$CHART}" --namespace fbs "$@" >/dev/null 2>"$WERK/slaagt.log"; then
    ok "$label: render slaagt"
  else
    cat "$WERK/slaagt.log"
    fout "$label: render faalde"
  fi
}

# Toetst één render. $1 = label, rest = argumenten voor helm. TOETS_CHART en TOETS_RELEASE kiezen
# een andere chart of releasenaam (de demo); standaard fbs-dienst als release fbs.
toets_render() {
  local label=$1
  shift
  local manifest="$WERK/$label.yaml"

  if ! helm lint --strict --quiet "${TOETS_CHART:-$CHART}" "$@" >"$WERK/lint.log" 2>&1; then
    cat "$WERK/lint.log"
    fout "$label: helm lint"
    return
  fi

  ok "$label: helm lint"

  if ! helm template "${TOETS_RELEASE:-fbs}" "${TOETS_CHART:-$CHART}" --namespace fbs "$@" >"$manifest" 2>"$WERK/template.log"; then
    cat "$WERK/template.log"
    fout "$label: helm template"
    return
  fi

  ok "$label: helm template"

  # kubeconform heeft geen eigen HTTP-timeout; zonder grens hangt hij op een haperend netwerk.
  if timeout 60 kubeconform -strict -summary -kubernetes-version "$KUBERNETES_VERSIE" -cache "$WERK/schemas" \
      -schema-location "$K8S_SCHEMAS" -schema-location "$CRD_SCHEMAS" "$manifest"; then
    ok "$label: kubeconform"
  else
    fout "$label: kubeconform"
  fi

  conftest_met_regels "$label: beleidsregels per manifest" --namespace main --policy "$POLICY" "$manifest"
  conftest_met_regels "$label: samenhang van de release" --combine --namespace samenhang --policy "$POLICY" "$manifest"
}

# Telt de objecten per soort in een render. $1 = label, $2 = verwachte soorten, gesorteerd.
toets_soorten() {
  local label=$1 verwacht=$2 gevonden
  gevonden=$(sed -n 's/^kind: //p' "$WERK/$label.yaml" 2>/dev/null | sort | paste -sd, - || true)

  if [ "$gevonden" = "$verwacht" ]; then
    ok "$label: objecten $gevonden"
  else
    fout "$label: objecten '$gevonden', verwacht '$verwacht'"
  fi
}

# Zoekt een regel in een render. $1 = label, $2 = beschrijving, $3 = vaste tekst.
toets_bevat() {
  local label=$1 wat=$2 tekst=$3

  if grep -qF -- "$tekst" "$WERK/$label.yaml"; then
    ok "$label: $wat"
  else
    fout "$label: $wat (verwacht '$tekst')"
  fi
}

toets_bevat_niet() {
  local label=$1 wat=$2 tekst=$3

  if grep -qF -- "$tekst" "$WERK/$label.yaml"; then
    fout "$label: $wat (onverwacht '$tekst')"
  else
    ok "$label: $wat"
  fi
}

# Een render die moet falen, met een melding die de oorzaak noemt. $1 = label, $2 = verwacht
# fragment van de melding, rest = argumenten voor helm. Ook hier TOETS_CHART en TOETS_RELEASE.
toets_weigering() {
  local label=$1 verwacht=$2
  shift 2

  if helm template "${TOETS_RELEASE:-fbs}" "${TOETS_CHART:-$CHART}" --namespace fbs "$@" >/dev/null 2>"$WERK/weigering.log"; then
    fout "$label: render slaagde, maar had moeten falen"
  elif grep -qF -- "$verwacht" "$WERK/weigering.log"; then
    ok "$label: geweigerd ($verwacht)"
  else
    cat "$WERK/weigering.log"
    fout "$label: geweigerd, maar zonder de melding '$verwacht'"
  fi
}

echo "== beleidsregels zelf =="

# Het aantal geslaagde tests telt, niet het totaal: een test met een todo_-voorvoegsel telt
# conftest als overgeslagen, en die run is groen.
if uitvoer=$(conftest verify --no-color --policy "$POLICY" 2>&1); then
  printf '%s\n' "$uitvoer" | tail -1
  aantal=$(sed -n 's/^[0-9]* tests, \([0-9]*\) passed.*/\1/p' <<<"$uitvoer" | tail -1)

  if ! grep -q ', 0 skipped' <<<"$uitvoer"; then
    fout "conftest verify: overgeslagen tests"
  elif [ "${aantal:-0}" -ge "$MINIMUM_REGO_TESTS" ]; then
    ok "conftest verify: $aantal tests geslaagd"
  else
    fout "conftest verify: ${aantal:-0} tests geslaagd, verwacht minstens $MINIMUM_REGO_TESTS"
  fi
else
  printf '%s\n' "$uitvoer"
  fout "conftest verify"
fi

# Een bestand in een ander package valt buiten de run, en conftest blijft dan groen. conftest leest
# de map recursief, dus elke submap telt mee.
verkeerd=$(
  find "$POLICY" -name '*.rego' ! -path "$POLICY/samenhang/*" ! -path "$POLICY/demo/*" -exec grep -L '^package main$' {} +
  find "$POLICY/samenhang" -name '*.rego' -exec grep -L '^package samenhang$' {} +
  find "$POLICY/demo" -name '*.rego' -exec grep -L '^package demo$' {} +
)

if [ -z "$verkeerd" ]; then
  ok "beleidsregels: elk bestand in package main, samenhang of demo"
else
  fout "beleidsregels: verkeerd package in $verkeerd"
fi

echo "== renders per dienst en scenario =="

scenarios=("$CHART"/ci/*-values.yaml)

if [ ! -e "${scenarios[0]}" ]; then
  fout "geen scenario's in $CHART/ci/"
  scenarios=()
fi

basis="Deployment,NetworkPolicy,PodDisruptionBudget,Service,ServiceAccount"

for dienst in "${DIENSTEN[@]}"; do
  waarden="$CHART/diensten/$dienst.yaml"

  if [ ! -f "$waarden" ]; then
    fout "$dienst: $waarden ontbreekt"
    continue
  fi

  for scenario in "${scenarios[@]}"; do
    naam=$(basename "$scenario" -values.yaml)
    toets_render "$dienst-$naam" -f "$waarden" -f "$scenario"
  done

  toets_soorten "$dienst-standaard" "$basis"
  toets_soorten "$dienst-gateway" "Deployment,HTTPRoute,NetworkPolicy,PodDisruptionBudget,Service,ServiceAccount"
  toets_soorten "$dienst-ingress" "Deployment,Ingress,NetworkPolicy,PodDisruptionBudget,Service,ServiceAccount"
  toets_bevat "$dienst-gateway" "getal vanaf 1e6 zonder exponent" 'value: "10485760"'
  toets_bevat_niet "$dienst-gateway" "geen /q in de route" 'value: "/q'
  # Inkomend alleen van de eigen Gateway: één selector op de naam van die Gateway.
  toets_aantal "$dienst-gateway" "inkomend alleen van de eigen Gateway" "owning-gateway-name: 'fundament-gateway'" 1
  toets_bevat_niet "$dienst-standaard" "beheerpoort dicht zonder keuze" 'name: beheer'
  toets_bevat_niet "$dienst-standaard" "geen netwerkregel voor de beheerpoort" 'beheer.fbs.minbzk.nl/'

  for poort in 53 8053; do
    for protocol in UDP TCP; do
      paar=$(grep -A1 -E "port: $poort\$" "$WERK/$dienst-gateway.yaml" | grep -c "protocol: $protocol" || true)

      if [ "$paar" -eq 1 ]; then
        ok "$dienst-gateway: DNS op $poort/$protocol"
      else
        fout "$dienst-gateway: DNS op $poort/$protocol ${paar}x, verwacht 1x"
      fi
    done
  done
done

for dienst in berichtenuitvraag berichtenmagazijn magazijnportaal; do
  toets_aantal "$dienst-gateway" "uitgaand naar de proxy's van de Gateway" 'port: 10443' 1
  toets_aantal "$dienst-gateway" "uitgaand alleen naar Envoy-proxy's" 'app.kubernetes.io/managed-by: envoy-gateway' 1
  toets_bevat_niet "$dienst-gateway" "geen platte HTTP naar de Gateway" 'port: 10080'
done

toets_aantal "stelselregister-gateway" "stelselregister niet naar de Gateway" 'port: 10443' 0
toets_aantal "berichtenuitvraag-gateway" "streams zonder request-timeout" 'request: 0s' 1

for pad in /api/v1/berichten/_ophalen /api/v1/berichten/_volgen; do
  toets_aantal "berichtenuitvraag-gateway" "stream $pad in de streamregel" "value: \"$pad\"" 1
done

for dienst in berichtenmagazijn magazijnportaal stelselregister; do
  toets_aantal "$dienst-gateway" "geen streamregel zonder streams" 'request: 0s' 0
done

for dienst in berichtenuitvraag berichtenmagazijn magazijnportaal; do
  toets_aantal "$dienst-gateway" "bijlagen met een ruime request-timeout" 'request: 5m' 1
done

toets_aantal "stelselregister-gateway" "stelselregister met de standaard-timeout" 'request: 5m' 0
toets_aantal "stelselregister-standaard" "keystore-mount en -volume met dezelfde naam" 'name: keystore' 2
toets_bevat "stelselregister-standaard" "keystore gemount" 'mountPath: /etc/stelselregister'
toets_bevat "stelselregister-standaard" "keystore alleen-lezen" 'readOnly: true'
toets_bevat "stelselregister-standaard" "keystore alleen voor de groep" 'defaultMode: 0440'
toets_bevat "stelselregister-standaard" "keystore uit <fullname>-keystore" 'secretName: fbs-stelselregister-keystore'

echo "== magazijnportaal en beheerpoort =="

portaal=(-f "$CHART/diensten/magazijnportaal.yaml" -f "$CHART/ci/standaard-values.yaml")

# De route noemt elk scherm bij naam. Een scherm dat hier ontbreekt, werkt binnen de app wel maar geeft
# bij verversen of een link een 404 van de Gateway. De schermen staan in de toets van het portaal, de
# losse bestanden in public/.
WEBUI="$CHARTS/../services/beheerconsole/src/main/webui"
mapfile -t schermen < <(
  sed -nE 's|^ *\["(/[a-z-]*)", ".*|\1|p' "$WEBUI/src/portalen/magazijn.test.ts"
  find "$WEBUI/public" -type f -printf '/%P\n'
)

if [ "${#schermen[@]}" -ge 9 ]; then
  ok "magazijnportaal: ${#schermen[@]} schermen en bestanden gevonden"
else
  fout "magazijnportaal: ${#schermen[@]} schermen en bestanden gevonden, verwacht minstens 9"
fi

in_route=$(grep -A1 'type: Exact' "$WERK/magazijnportaal-gateway.yaml" | sed -n 's/^ *value: "\(.*\)"$/\1/p' | sort)
verwacht=$(printf '%s\n' "${schermen[@]}" /uitloggen /openapi.json | sort)

if [ "$in_route" = "$verwacht" ]; then
  ok "magazijnportaal: de route noemt precies de schermen van het portaal"
else
  diff <(echo "$verwacht") <(echo "$in_route") || true
  fout "magazijnportaal: ingress.paths wijkt af van de schermen van het portaal (< ontbreekt, > te veel)"
fi

toets_aantal "magazijnportaal-gateway" "de bestanden van de app in de route" 'value: "/assets"' 1
toets_bevat "magazijnportaal-standaard" "één instantie, ook tijdens een uitrol" 'type: Recreate'
toets_aantal "magazijnportaal-standaard" "uitgaand naar de beheerpoort van het magazijn" 'port: 28090' 1
toets_aantal "magazijnportaal-standaard" "uitgaand naar de identity provider" 'port: 443' 1
toets_slaagt "magazijnportaal-eigen-inlog" "${portaal[@]}" --set ingress.enabled=true \
  --set ingress.hostname=a.example.nl --set cluster.gateway.name=gw
toets_render "magazijnportaal-voorbeeld" -f "$CHART/diensten/magazijnportaal.yaml" \
  -f "$CHARTS/voorbeelden/magazijnportaal.yaml" --set dienst.image.tag=main-0123abc

toets_render "beheerpoort" -f "$CHART/diensten/berichtenmagazijn.yaml" -f "$CHART/ci/gateway-values.yaml" \
  --set beheerpoort.enabled=true --set fullnameOverride=berichtenmagazijn
toets_aantal "beheerpoort" "op de container, de Service en in de NetworkPolicy" 'ort: 28090' 3
toets_aantal "beheerpoort" "de Service wijst naar de beheerpoort van de container" 'targetPort: beheer' 1
toets_bevat_niet "beheerpoort" "beheerpoort niet in de route" '          port: 28090'

# Het label uit het voorbeeld moet zijn wat de NetworkPolicy van het magazijn vraagt.
for label in beheerpoort magazijnportaal-voorbeeld; do
  toets_aantal "$label" "hetzelfde label aan beide kanten" 'beheer.fbs.minbzk.nl/berichtenmagazijn: "true"' 1
done

# De beheerpoort blijft alleen voor het label open, ook als de applicatiepoort voor iedereen open staat
# en als er geen andere bronnen zijn.
# Zonder toets_render: het beleid keurt allowExternal af, maar wie hem toch zet, houdt deze poort dicht.
helm template fbs "$CHART" --namespace fbs "${portaal[@]}" --set beheerpoort.enabled=true \
  --set networkPolicy.allowExternal=true >"$WERK/beheerpoort-allow-external.yaml"
toets_aantal "beheerpoort-allow-external" "de beheerpoort alleen voor het label" 'beheer.fbs.minbzk.nl/' 1
toets_aantal "beheerpoort-allow-external" "de applicatiepoort zonder bronnen" 'podSelector:' 3
toets_render "beheerpoort-zonder-bronnen" "${portaal[@]}" --set beheerpoort.enabled=true \
  --set networkPolicy.addExternalClientAccess=false --set networkPolicy.ingressNSMatchLabels=null
toets_aantal "beheerpoort-zonder-bronnen" "alleen de regel voor de beheerpoort" 'podSelector:' 3

for naam in QUARKUS_MANAGEMENT_PORT _PROD_QUARKUS_MANAGEMENT_PORT QUARKUS_MANAGEMENT_HOST QUARKUS_MANAGEMENT_ENABLED; do
  toets_weigering "beheerpoort-$naam" "$naam staat in dienst.env" "${portaal[@]}" \
    --set beheerpoort.enabled=true --set "dienst.env.$naam=9000"
done

toets_weigering "beheerpoort-als-tekst" 'beheerpoort.enabled is "false"' "${portaal[@]}" --set-string beheerpoort.enabled=false
toets_weigering "beheerpoort-zonder-networkpolicy" "beheerpoort.enabled vraagt networkPolicy.enabled=true" "${portaal[@]}" \
  --set beheerpoort.enabled=true --set networkPolicy.enabled=false
toets_weigering "beheerpoort-vijf-cijfers" "geeft beheerpoort 218093" "${portaal[@]}" \
  --set beheerpoort.enabled=true --set dienst.containerPorts.http=18093

for type in NodePort LoadBalancer; do
  toets_weigering "beheerpoort-$type" "beheerpoort.enabled vraagt service.type=ClusterIP" "${portaal[@]}" \
    --set beheerpoort.enabled=true --set "service.type=$type"
done

for dienst in berichtenuitvraag berichtenmagazijn stelselregister; do
  toets_weigering "eigen-inlog-$dienst" "ingress.eigenInlog geldt alleen voor het magazijnportaal" \
    -f "$CHART/diensten/$dienst.yaml" -f "$CHART/ci/gateway-values.yaml" --set ingress.eigenInlog=true
done

echo "== bijzondere values =="

uitvraag=(-f "$CHART/diensten/berichtenuitvraag.yaml" -f "$CHART/ci/standaard-values.yaml")
stelsel=(-f "$CHART/diensten/stelselregister.yaml" -f "$CHART/ci/standaard-values.yaml")

# Zonder bronnen moet de regel wegvallen: een ingress-regel met lege `from` laat juist alles toe.
toets_render "zonder-bronnen" "${uitvraag[@]}" \
  --set networkPolicy.addExternalClientAccess=false --set networkPolicy.ingressNSMatchLabels=null
toets_bevat "zonder-bronnen" "inkomend verkeer helemaal dicht" '  ingress: []'

toets_render "hpa" "${uitvraag[@]}" --set dienst.autoscaling.hpa.enabled=true
toets_soorten "hpa" "Deployment,HorizontalPodAutoscaler,NetworkPolicy,PodDisruptionBudget,Service,ServiceAccount"

toets_render "hpa-min-is-max" "${uitvraag[@]}" --set dienst.autoscaling.hpa.enabled=true \
  --set dienst.autoscaling.hpa.minReplicas=3 --set dienst.autoscaling.hpa.maxReplicas=3

toets_render "pdb-min-available" "${uitvraag[@]}" --set dienst.pdb.minAvailable=1
toets_bevat "pdb-min-available" "minAvailable gezet" 'minAvailable: 1'
toets_bevat_niet "pdb-min-available" "alleen minAvailable" 'maxUnavailable'
toets_render "pdb-nul" "${uitvraag[@]}" --set dienst.pdb.maxUnavailable=0
toets_bevat "pdb-nul" "maxUnavailable 0 blijft 0" 'maxUnavailable: 0'

# Met --set ...=null verdwijnt de sleutel; de PDB moet dan op de standaard terugvallen.
for veld in minAvailable maxUnavailable; do
  toets_render "pdb-$veld-null" "${uitvraag[@]}" --set "dienst.pdb.$veld=null"
  toets_aantal "pdb-$veld-null" "valt terug op maxUnavailable: 1" 'maxUnavailable: 1' 1
  toets_bevat_niet "pdb-$veld-null" "geen veld zonder waarde" 'minAvailable:'
done

toets_render "onveilig-toegestaan" "${uitvraag[@]}" \
  --set dienst.allowUnsafeFlags=true --set-string dienst.env.FBS_REDIS_UNSAFE_ALLOW_PLAINTEXT=true
toets_bevat "onveilig-toegestaan" "klep staat in de env" 'name: "FBS_REDIS_UNSAFE_ALLOW_PLAINTEXT"'

# De tag-vormen die de keten publiceert: main-<sha7>, pr-<n>-<sha7>, en met -r<n>/-k<n> erachter.
for t in main-0123abc pr-12-0123abc pr-12-0123abc-r2 pr-12-0123abc-k7 pr-12-0123abc-r2-k7; do
  toets_render "tag-$t" -f "$CHART/diensten/berichtenuitvraag.yaml" -f "$CHART/ci/standaard-values.yaml" \
    --set dienst.image.tag="$t"
  toets_bevat "tag-$t" "de tag staat in het image" "image: ghcr.io/minbzk/fbs-berichtenuitvraag:$t"
done

# Een digest mag naast elke tag; dan telt de digest, en de tag valt weg.
toets_render "digest-met-vaste-tag" "${uitvraag[@]}" --set dienst.image.tag=latest \
  --set dienst.image.digest=sha256:0000000000000000000000000000000000000000000000000000000000000000
toets_bevat "digest-met-vaste-tag" "de digest staat in het image" \
  'image: ghcr.io/minbzk/fbs-berichtenuitvraag@sha256:0000000000000000000000000000000000000000000000000000000000000000'
toets_bevat_niet "digest-met-vaste-tag" "geen vaste tag in het image" ':latest'

# Exact / en een Exact-stream zijn toegestaan; /q blijft dicht.
route_aan=(--set ingress.enabled=true --set ingress.allowUnauthenticated=true --set ingress.hostname=a.example.nl \
  --set cluster.gateway.name=gw)
toets_slaagt "route-exact-root" "${uitvraag[@]}" "${route_aan[@]}" \
  --set-json 'ingress.paths=[{"type":"Exact","value":"/"},{"type":"PathPrefix","value":"/api/v1"}]'
toets_slaagt "stream-op-exact-pad" "${uitvraag[@]}" "${route_aan[@]}" --set-json 'ingress.streamPaths=["/openapi.json"]'

# Het voorbeeld met een database uit CloudNativePG: het JDBC-adres wordt in de pod samengesteld uit
# de velden van het Secret, met TLS die de server controleert tegen de CA van het Cluster.
toets_render "magazijn-cnpg" -f "$CHART/diensten/berichtenmagazijn.yaml" -f "$CHARTS/voorbeelden/berichtenmagazijn-cnpg.yaml" \
  -f "$CHART/ci/standaard-values.yaml" --set ingress.enabled=true --set ingress.allowUnauthenticated=true \
  --set ingress.hostname=magazijn.example.nl --set cluster.gateway.name=web
toets_bevat "magazijn-cnpg" "JDBC-adres met TLS" \
  'value: jdbc:postgresql://$(DB_HOST):$(DB_PORT)/$(DB_NAME)?sslmode=verify-full&sslrootcert=/etc/fbs/db-ca/ca.crt'
toets_aantal "magazijn-cnpg" "datasource en logboek uit hetzelfde Secret" 'name: db-app' 5
toets_aantal "magazijn-cnpg" "datasource en logboek controleren de server" 'sslmode=verify-full&sslrootcert=/etc/fbs/db-ca/ca.crt' 2
toets_bevat_niet "magazijn-cnpg" "geen sslmode zonder servercontrole" 'sslmode=require'
toets_bevat "magazijn-cnpg" "CA gemount op het pad uit de URL" 'mountPath: /etc/fbs/db-ca'
# Alleen het certificaat: het Secret <cluster>-ca bevat ook de sleutel waarmee de CA tekent.
toets_aantal "magazijn-cnpg" "alleen ca.crt uit het CA-Secret" 'key: ca.crt' 1
toets_bevat_niet "magazijn-cnpg" "geen CA-sleutel in de pod" 'ca.key'

# Het stelselregister zet de schakelaar zelf: zijn route rendert zonder.
toets_slaagt "stelselregister-route" -f "$CHART/diensten/stelselregister.yaml" -f "$CHART/ci/standaard-values.yaml" \
  --set ingress.enabled=true --set ingress.hostname=a.example.nl --set cluster.gateway.name=gw

# Een naam van precies 63 tekens: release fbs, een streepje en een nameOverride van 59.
toets_slaagt "naam-63-tekens" "${uitvraag[@]}" --set nameOverride="$(printf 'a%.0s' $(seq 1 59))"

# NOTES.txt rendert alleen bij een install; --dry-run=client raakt geen cluster. Zonder route en
# zonder Gateway-naam laat de NetworkPolicy geen Gateway binnen, en een apart gemaakte route geeft
# een 503.
toets_notes() {
  local label=$1 verwacht=$2
  shift 2

  if ! helm install fbs "$CHART" --namespace fbs --dry-run=client "$@" >"$WERK/$label.yaml" 2>&1; then
    cat "$WERK/$label.yaml"
    fout "$label: helm install --dry-run"
  elif [ "$verwacht" = ja ]; then
    toets_bevat "$label" "NOTES waarschuwt voor de Gateway" "laat de NetworkPolicy geen Gateway binnen"
  else
    toets_bevat_niet "$label" "NOTES zonder Gateway-waarschuwing" "laat de NetworkPolicy geen Gateway binnen"
  fi
}

toets_notes "notes-zonder-gateway" ja "${uitvraag[@]}"
toets_notes "notes-met-gateway" nee "${uitvraag[@]}" --set cluster.gateway.name=web
toets_notes "notes-met-route" nee "${uitvraag[@]}" "${route_aan[@]}"
toets_notes "notes-eigen-labels" nee "${uitvraag[@]}" \
  --set-json 'networkPolicy.ingressNSPodMatchLabels={"gateway.envoyproxy.io/owning-gateway-name":null,"gateway.envoyproxy.io/owning-gateway-namespace":null,"app.kubernetes.io/name":"eigen-proxy"}'
toets_notes "notes-ingress-modus" nee "${uitvraag[@]}" --set cluster.routingMode=ingress

# Een eigen extraVolumes vervangt de lijst uit diensten/; de keystore mag daar niet aan hangen.
toets_render "stelselregister-extra-volume" "${stelsel[@]}" \
  --set-json 'dienst.extraVolumes=[{"name":"register","configMap":{"name":"register"}}]' \
  --set-json 'dienst.extraVolumeMounts=[{"name":"register","mountPath":"/etc/register"}]'
toets_bevat "stelselregister-extra-volume" "keystore blijft gemount" 'mountPath: /etc/stelselregister'

echo "== twee magazijnen in één namespace =="

# De plug-in "berichtenmagazijn" installeert per organisatie een release. Twee releases mogen
# elkaars objecten niet overschrijven, elkaars pods niet selecteren en elkaars aanroepers niet
# toelaten.
magazijn=(-f "$CHART/diensten/berichtenmagazijn.yaml" -f "$CHART/ci/gateway-values.yaml")

if helm template org-a "$CHART" --namespace fbs "${magazijn[@]}" --set ingress.hostname=org-a.example.nl >"$WERK/org-a.yaml" \
    && helm template org-b "$CHART" --namespace fbs "${magazijn[@]}" --set ingress.hostname=org-b.example.nl >"$WERK/org-b.yaml"; then
  dubbel=$(cat "$WERK/org-a.yaml" "$WERK/org-b.yaml" \
    | awk '/^kind: /{k=$2} /^  name: /{print k "/" $2}' | sort | uniq -d)

  if [ -z "$dubbel" ]; then
    ok "twee magazijnen: geen gedeelde objectnamen"
  else
    fout "twee magazijnen delen objecten: $dubbel"
  fi

  instanties=$(sed -n 's/^ *app.kubernetes.io\/instance: //p' "$WERK/org-a.yaml" | sort -u | paste -sd, -)

  if [ "$instanties" = "org-a" ]; then
    ok "twee magazijnen: selectors en labels per release"
  else
    fout "release org-a draagt instance-labels '$instanties'"
  fi

  if grep -qF 'client.fbs.minbzk.nl/org-a-berichtenmagazijn: "true"' "$WERK/org-a.yaml" \
      && ! grep -q 'org-b' "$WERK/org-a.yaml"; then
    ok "twee magazijnen: aanroepers per release"
  else
    fout "release org-a laat niet alleen de eigen aanroepers toe"
  fi
else
  fout "twee magazijnen: render faalde"
fi

echo "== renders die moeten falen =="

tag=(--set dienst.image.tag=main-0000000)
mesh=(--set dienst.tlsTermination=mesh)
kaal_uitvraag=(-f "$CHART/diensten/berichtenuitvraag.yaml")

toets_weigering "zonder-values-bestand" "dienst.image.repository is leeg" "${tag[@]}" "${mesh[@]}"
toets_weigering "zonder-tag" "dienst.image.tag of dienst.image.digest is verplicht" "${kaal_uitvraag[@]}" "${mesh[@]}"
toets_weigering "tag-latest" 'dienst.image.tag "latest" is geen main-<sha7>' "${uitvraag[@]}" --set dienst.image.tag=latest
toets_weigering "tag-main" 'dienst.image.tag "main" is geen main-<sha7>' "${uitvraag[@]}" --set dienst.image.tag=main
for t in pr-12 main-012345 main-01234567 main-0123ABC main-0123abc-r pr-12-0123abc-x1; do
  toets_weigering "tag-$t" "dienst.image.tag \"$t\" is geen main-<sha7>" "${uitvraag[@]}" --set dienst.image.tag="$t"
done

toets_weigering "zonder-tls-keuze" 'dienst.tlsTermination "" is ongeldig' "${kaal_uitvraag[@]}" "${tag[@]}"
toets_weigering "tls-keuze-onbekend" 'dienst.tlsTermination "gateway" is ongeldig' "${kaal_uitvraag[@]}" "${tag[@]}" \
  --set dienst.tlsTermination=gateway
toets_weigering "tls-app" "dienst.tlsTermination=app levert de chart niet" "${kaal_uitvraag[@]}" "${tag[@]}" \
  --set dienst.tlsTermination=app
toets_weigering "tls-via-env" "HTTP_TLS_TERMINATION staat in dienst.env of extraEnvVars" "${uitvraag[@]}" \
  --set dienst.env.HTTP_TLS_TERMINATION=mesh
toets_weigering "tls-via-extra-env" "HTTP_TLS_TERMINATION staat in dienst.env of extraEnvVars" "${uitvraag[@]}" \
  --set-json 'dienst.extraEnvVars=[{"name":"HTTP_TLS_TERMINATION","value":"mesh"}]'

# Elke klep, in elke schrijfwijze die Quarkus leest, via dienst.env en via extraEnvVars.
for klep in FBS_REDIS_UNSAFE_ALLOW_PLAINTEXT FBS_LDV_UNSAFE_ALLOW_PLAINTEXT_ENDPOINT \
    FBS_OUTWAY_UNSAFE_ALLOW_UNVERIFIED_TLS fbs_redis_unsafe_allow_plaintext; do
  toets_weigering "klep-env-$klep" "$klep zet een TLS-eis uit" "${uitvraag[@]}" --set-string "dienst.env.$klep=true"
done

toets_weigering "klep-property-vorm" "fbs.redis.unsafe-allow-plaintext zet een TLS-eis uit" "${uitvraag[@]}" \
  --set-json 'dienst.env={"fbs.redis.unsafe-allow-plaintext":"true"}'
toets_weigering "klep-extra-env" "FBS_REDIS_UNSAFE_ALLOW_PLAINTEXT zet een TLS-eis uit" "${uitvraag[@]}" \
  --set-json 'dienst.extraEnvVars=[{"name":"FBS_REDIS_UNSAFE_ALLOW_PLAINTEXT","value":"true"}]'
toets_weigering "klep-toestemming-als-tekst" "FBS_REDIS_UNSAFE_ALLOW_PLAINTEXT zet een TLS-eis uit" "${uitvraag[@]}" \
  --set-string dienst.allowUnsafeFlags=false --set-string dienst.env.FBS_REDIS_UNSAFE_ALLOW_PLAINTEXT=true

# Ook wat run-java.sh in het image op de java-opdrachtregel zet of laadt, en de vorm met een
# profielvoorvoegsel (_PROD_X is %prod.x).
for naam in QUARKUS_PROFILE SMALLRYE_CONFIG_PROFILE QUARKUS_CONFIG_PROFILE_PARENT SMALLRYE_CONFIG_PROFILE_PARENT \
    QUARKUS_CONFIG_LOCATIONS SMALLRYE_CONFIG_LOCATIONS JAVA_TOOL_OPTIONS JDK_JAVA_OPTIONS _JAVA_OPTIONS \
    JAVA_OPTS JAVA_OPTS_APPEND JAVA_OPTIONS GC_CONTAINER_OPTIONS GC_MAX_METASPACE_SIZE JAVA_APP_DIR \
    JAVA_MAIN_CLASS JAVA_DEBUG_PORT JBOSS_CONTAINER_UTIL_LOGGING_MODULE _PROD_QUARKUS_CONFIG_LOCATIONS \
    _PROD_JAVA_OPTS_APPEND; do
  toets_weigering "profiel-$naam" "$naam kan het Quarkus-profiel of de config wijzigen" "${uitvraag[@]}" \
    --set-string "dienst.env.$naam=dev"
done

# De schrijfwijzen die SmallRye naar dezelfde property vertaalt.
toets_weigering "profiel-property-vorm" "quarkus.profile kan het Quarkus-profiel of de config wijzigen" "${uitvraag[@]}" \
  --set-json 'dienst.env={"quarkus.profile":"dev"}'
toets_weigering "tls-property-vorm" "http.tls-termination staat in dienst.env of extraEnvVars" "${uitvraag[@]}" \
  --set-json 'dienst.env={"http.tls-termination":"mesh"}'
toets_weigering "tls-fbs-vorm" "FBS_HTTP_TLS_TERMINATION staat in dienst.env of extraEnvVars" "${uitvraag[@]}" \
  --set-string dienst.env.FBS_HTTP_TLS_TERMINATION=mesh
toets_weigering "tls-profielvorm" "_PROD_FBS_HTTP_TLS_TERMINATION staat in dienst.env of extraEnvVars" "${uitvraag[@]}" \
  --set-string dienst.env._PROD_FBS_HTTP_TLS_TERMINATION=mesh
toets_weigering "eigen-http-poort" "QUARKUS_HTTP_PORT staat in dienst.env of extraEnvVars" "${uitvraag[@]}" \
  --set-string dienst.env.QUARKUS_HTTP_PORT=9000
# De lijst als geheel: een verboden naam na een toegestane.
toets_weigering "profiel-extra-env-tweede" "QUARKUS_PROFILE kan het Quarkus-profiel of de config wijzigen" "${uitvraag[@]}" \
  --set-json 'dienst.extraEnvVars=[{"name":"A","value":"1"},{"name":"QUARKUS_PROFILE","value":"dev"}]'
toets_weigering "env-geen-map" "dienst.env is geen map" "${uitvraag[@]}" --set-json 'dienst.env=["QUARKUS_PROFILE"]'
toets_weigering "extra-env-geen-lijst" "dienst.extraEnvVars is geen lijst" "${uitvraag[@]}" \
  --set-json 'dienst.extraEnvVars={"name":"QUARKUS_PROFILE","value":"dev"}'
toets_weigering "env-naam-met-cijfer" '"1ABC" is ongeldig' "${uitvraag[@]}" --set-json 'dienst.env={"1ABC":"x"}'
toets_weigering "profiel-extra-env" "QUARKUS_PROFILE kan het Quarkus-profiel of de config wijzigen" "${uitvraag[@]}" \
  --set-json 'dienst.extraEnvVars=[{"name":"QUARKUS_PROFILE","value":"dev"}]'
# Een naam in extraEnvVars mag een template zijn; de controle kijkt naar het resultaat.
toets_weigering "profiel-extra-env-template" "QUARKUS_PROFILE kan het Quarkus-profiel of de config wijzigen" "${uitvraag[@]}" \
  --set-json 'dienst.extraEnvVars=[{"name":"QUARKUS_{{ \"PROFILE\" }}","value":"dev"}]'
toets_weigering "env-naam-met-yaml" "is ongeldig: alleen letters, cijfers" "${uitvraag[@]}" \
  --set-json 'dienst.env={"A\n- name: QUARKUS_PROFILE":"dev"}'
toets_weigering "eigen-command" "dienst.command en dienst.args kan de chart niet toestaan" "${uitvraag[@]}" \
  --set-json 'dienst.command=["java","-Dquarkus.profile=dev","-jar","quarkus-run.jar"]'
toets_weigering "eigen-args" "dienst.command en dienst.args kan de chart niet toestaan" "${uitvraag[@]}" \
  --set-json 'dienst.args=["-Dquarkus.profile=dev"]'

route=(--set ingress.enabled=true --set ingress.allowUnauthenticated=true --set ingress.hostname=a.example.nl)

# Alleen het stelselregister zet de schakelaar zelf; uitvraag en magazijn vragen hem expliciet.
for dienst in berichtenuitvraag berichtenmagazijn; do
  toets_weigering "route-zonder-toestemming-$dienst" "ingress.enabled vraagt ingress.allowUnauthenticated=true" \
    -f "$CHART/diensten/$dienst.yaml" -f "$CHART/ci/standaard-values.yaml" \
    --set ingress.enabled=true --set ingress.hostname=a.example.nl --set cluster.gateway.name=gw
done

toets_weigering "route-toestemming-als-tekst" "ingress.enabled vraagt ingress.allowUnauthenticated=true" "${uitvraag[@]}" \
  --set ingress.enabled=true --set-string ingress.allowUnauthenticated=false --set ingress.hostname=a.example.nl \
  --set cluster.gateway.name=gw
toets_weigering "route-zonder-hostnaam" "ingress.hostname is verplicht" "${uitvraag[@]}" \
  --set ingress.enabled=true --set ingress.allowUnauthenticated=true --set cluster.gateway.name=gw
toets_weigering "route-zonder-gateway" "cluster.gateway.name is verplicht" "${uitvraag[@]}" "${route[@]}"

for leeg in --set-string --set; do
  toets_weigering "route-zonder-listener$leeg" "cluster.gateway.sectionName is verplicht" "${uitvraag[@]}" "${route[@]}" \
    --set cluster.gateway.name=gw "$leeg" cluster.gateway.sectionName=
done
toets_weigering "route-zonder-paden" "ingress.paths is leeg" "${uitvraag[@]}" "${route[@]}" \
  --set cluster.gateway.name=gw --set ingress.paths=null

for waarde in / /q /q/health/ready; do
  toets_weigering "route-pad-$waarde" "\"$waarde\" zet /q open" "${uitvraag[@]}" "${route[@]}" \
    --set cluster.gateway.name=gw --set-json "ingress.paths=[{\"type\":\"PathPrefix\",\"value\":\"$waarde\"}]"
done

for waarde in /q /q/health/ready; do
  toets_weigering "route-exact-$waarde" "\"$waarde\" zet /q open" "${uitvraag[@]}" "${route[@]}" \
    --set cluster.gateway.name=gw --set-json "ingress.paths=[{\"type\":\"Exact\",\"value\":\"$waarde\"}]"
done

toets_weigering "route-pad-tweede" '"/q" zet /q open' "${uitvraag[@]}" "${route[@]}" --set cluster.gateway.name=gw \
  --set-json 'ingress.paths=[{"type":"PathPrefix","value":"/api/v1"},{"type":"PathPrefix","value":"/q"}]'

toets_weigering "route-pad-zonder-slash" '"api/v1" begint niet met /' "${uitvraag[@]}" "${route[@]}" \
  --set cluster.gateway.name=gw --set-json 'ingress.paths=[{"type":"PathPrefix","value":"api/v1"}]'

for stream in /geheim /q/health/ready api/v1/x /api/v1x /openapi.json/x; do
  toets_weigering "stream-$stream" "ingress.streamPaths: \"$stream\" valt niet onder ingress.paths" "${uitvraag[@]}" "${route[@]}" \
    --set cluster.gateway.name=gw --set-json "ingress.streamPaths=[\"$stream\"]"
done

toets_weigering "stream-tweede" 'ingress.streamPaths: "/geheim" valt niet onder ingress.paths' "${uitvraag[@]}" "${route[@]}" \
  --set cluster.gateway.name=gw --set-json 'ingress.streamPaths=["/api/v1/berichten/_ophalen","/geheim"]'

toets_weigering "stream-bij-ingress" "ingress.streamPaths werkt alleen met een HTTPRoute" \
  -f "$CHART/diensten/berichtenuitvraag.yaml" -f "$CHART/ci/standaard-values.yaml" "${route[@]}" \
  --set cluster.routingMode=ingress --set ingress.tls=true
toets_weigering "timeout-bij-ingress" "ingress.requestTimeout werkt alleen met een HTTPRoute" \
  -f "$CHART/diensten/berichtenmagazijn.yaml" -f "$CHART/ci/standaard-values.yaml" "${route[@]}" \
  --set cluster.routingMode=ingress --set ingress.tls=true

for type in RegularExpression ImplementationSpecific Prefix; do
  toets_weigering "route-padtype-$type" "type \"$type\" is niet toegestaan" "${uitvraag[@]}" "${route[@]}" \
    --set cluster.gateway.name=gw --set-json "ingress.paths=[{\"type\":\"$type\",\"value\":\"/\"}]"
done

toets_weigering "ingress-zonder-tls" "ingress.tls is verplicht" "${uitvraag[@]}" "${route[@]}" \
  --set cluster.routingMode=ingress
for veld in namespaceMatchLabels podMatchLabels; do
  toets_weigering "gateway-egress-zonder-$veld" "networkPolicy.gatewayEgress vraagt namespaceMatchLabels en podMatchLabels" \
    "${uitvraag[@]}" --set "networkPolicy.gatewayEgress.$veld=null"
done
toets_weigering "dns-zonder-poorten" "networkPolicy.dnsPorts is leeg" "${uitvraag[@]}" --set-json 'networkPolicy.dnsPorts=[]'
toets_weigering "gateway-egress-zonder-poorten" "networkPolicy.gatewayEgress.ports is leeg" "${uitvraag[@]}" \
  --set-json 'networkPolicy.gatewayEgress.ports=[]'
# Bij routingMode=ingress wijst de standaard-podselector naar een Gateway die er niet is.
toets_weigering "ingress-met-gateway-selector" "networkPolicy.ingressNSPodMatchLabels: gateway.envoyproxy.io/owning-gateway-name is leeg" \
  -f "$CHART/diensten/stelselregister.yaml" -f "$CHART/ci/standaard-values.yaml" "${route[@]}" \
  --set cluster.routingMode=ingress --set ingress.tls=true
toets_weigering "onbekende-routering" 'cluster.routingMode "nodeport" is ongeldig' "${uitvraag[@]}" \
  --set cluster.routingMode=nodeport
toets_weigering "default-serviceaccount" "serviceAccount.name is verplicht" "${uitvraag[@]}" \
  --set serviceAccount.create=false
toets_weigering "naam-64-tekens" "is langer dan 63 tekens" "${uitvraag[@]}" \
  --set nameOverride="$(printf 'a%.0s' $(seq 1 60))"
toets_weigering "hpa-min-boven-max" "minReplicas (5) is groter dan maxReplicas (3)" "${uitvraag[@]}" \
  --set dienst.autoscaling.hpa.enabled=true --set dienst.autoscaling.hpa.minReplicas=5
toets_weigering "hpa-zonder-doel" "dienst.autoscaling.hpa vraagt targetCPU of targetMemory" "${uitvraag[@]}" \
  --set dienst.autoscaling.hpa.enabled=true --set dienst.autoscaling.hpa.targetCPU=null
toets_weigering "keystore-zonder-secret" "dienst.keystore vraagt secretName, key en mountPath" "${stelsel[@]}" \
  --set dienst.keystore.secretName=
toets_weigering "stelselregister-twee-replicas" "dienst.replicaCount is 2" "${stelsel[@]}" --set dienst.replicaCount=2
toets_weigering "stelselregister-nul-replicas" "dienst.replicaCount is 0" "${stelsel[@]}" --set dienst.replicaCount=0
toets_weigering "magazijnportaal-twee-replicas" "dienst.replicaCount is 2" "${portaal[@]}" --set dienst.replicaCount=2
toets_weigering "stelselregister-hpa" "dienst.autoscaling.hpa.enabled kan niet" "${stelsel[@]}" \
  --set dienst.autoscaling.hpa.enabled=true

echo "== de demo (fbs-demo) =="

# De demo als geheel: fbs-demo plus de vier releases van fbs-dienst met de values onder
# fbs-demo/stelsel/, onder de namen waarmee ze elkaar aanroepen.
DEMO="$CHARTS/fbs-demo"
DEMO_DOMEIN=fbs.192-0-2-10.sslip.io
demo=(-f "$DEMO/ci/standaard-values.yaml")
stelsel_demo=(--set "demo.basisdomein=$DEMO_DOMEIN" --set dienst.image.tag=main-0123abc --set dienst.tlsTermination=mesh
  --set cluster.gateway.name=web)
magazijn_demo=(-f "$CHART/diensten/berichtenmagazijn.yaml" -f "$CHARTS/voorbeelden/berichtenmagazijn-cnpg.yaml"
  -f "$DEMO/stelsel/berichtenmagazijn.yaml")

# Een env-variabele met zijn waarde. In een render staat de waarde op de regel na de naam, met of
# zonder aanhalingstekens; een grep op één regel ziet dus alleen de naam. De naam komt precies één
# keer voor: bij een tweede telt in Kubernetes de laatste, en dan zegt een kloppende eerste niets.
# $1 = label, $2 = beschrijving, $3 = naam, $4 = waarde (leeg = lege waarde).
toets_env() {
  local label=$1 wat=$2 naam=$3 waarde=$4

  if awk -v naam="$naam" -v waarde="$waarde" '
    { gsub(/"/, "") }
    vorige == 1 { if ($0 ~ /^ *value: */) { sub(/^ *value: */, ""); if ($0 == waarde) gevonden++ }; vorige = 0 }
    $0 ~ "^ *- name: " naam "$" { vorige = 1; namen++ }
    END { exit !(gevonden == 1 && namen == 1) }' "$WERK/$label.yaml"; then
    ok "$label: $wat"
  else
    fout "$label: $wat (verwacht $naam=$waarde)"
  fi
}

# Een regel binnen een blok van de nginx-config: van de regel met $3 tot de sluitende accolade op
# dezelfde inspringing. Een grep op de hele render zegt niet in welke location een regel staat.
# $1 = label, $2 = beschrijving, $3 = beginregel (vaste tekst), $4 = regel erin (vaste tekst). Via
# ENVIRON, niet -v: awk leest backslashes in -v als escapes, en de maps bevatten \| en \1.
toets_blok() {
  local label=$1 wat=$2

  if BEGIN_REGEL=$3 REGEL=$4 awk '
    BEGIN { begin = ENVIRON["BEGIN_REGEL"]; regel = ENVIRON["REGEL"] }
    !binnen && index($0, begin) { binnen = 1; match($0, /^ */); sluit = substr($0, 1, RLENGTH) "}"; next }
    binnen && $0 == sluit { binnen = 0 }
    binnen && index($0, regel) { gevonden = 1 }
    END { exit !gevonden }' "$WERK/$label.yaml"; then
    ok "$label: $wat"
  else
    fout "$label: $wat (verwacht '$4' in het blok '$3')"
  fi
}

TOETS_CHART=$DEMO TOETS_RELEASE=fbs-demo toets_render "demo" "${demo[@]}"
# De Berichtenbox op de versie uit compose.yaml, zoals de installatie hem leest.
TOETS_CHART=$DEMO TOETS_RELEASE=fbs-demo toets_render "demo-portaal-uit-compose" "${demo[@]}" \
  --set "images.portaal=$("$CHARTS/../.github/scripts/portaal-image.sh")"

soorten=$(sed -n 's/^kind: //p' "$WERK/demo.yaml" | sort -u | paste -sd, -)

if [ "$soorten" = "ConfigMap,Deployment,HTTPRoute,NetworkPolicy,PodDisruptionBudget,Service,ServiceAccount" ]; then
  ok "demo: soorten objecten"
else
  fout "demo: soorten objecten '$soorten'"
fi

toets_aantal "demo" "negen onderdelen" 'kind: Deployment' 9
toets_aantal "demo" "zes routes" 'kind: HTTPRoute' 6
toets_aantal "demo" "één replica per onderdeel" 'replicas: 1' 9
toets_aantal "demo" "nooit twee tegelijk tijdens een uitrol" 'type: Recreate' 9
toets_aantal "demo" "paneel en zijn gereedschap achter een wachtwoord" 'auth_basic_user_file /etc/nginx/bediening/htpasswd;' 2
# De CSRF-weigering: de maps zelf, en welke location welke map gebruikt.
toets_blok "demo" "paneel: een link van een andere site mag" 'map "$http_sec_fetch_site:$http_sec_fetch_mode:$request_method" $paneel_van_andere_site {' \
  '"~^(cross-site|same-site):navigate:GET$" 0;'
toets_blok "demo" "paneel: de rest van een andere site niet" 'map "$http_sec_fetch_site:$http_sec_fetch_mode:$request_method" $paneel_van_andere_site {' \
  '"~^(cross-site|same-site):" 1;'
toets_blok "demo" "gereedschap: cross-site niet" 'map "$http_sec_fetch_site" $gereedschap_van_andere_site {' 'cross-site 1;'
toets_blok "demo" "gereedschap: same-site niet" 'map "$http_sec_fetch_site" $gereedschap_van_andere_site {' 'same-site 1;'
toets_blok "demo" "origin: standaard vreemd" 'map "$http_origin|$http_host" $andere_origin {' 'default 1;'
toets_blok "demo" "origin: leeg mag" 'map "$http_origin|$http_host" $andere_origin {' '"~^\|" 0;'
toets_blok "demo" "origin: alleen https en precies de host" 'map "$http_origin|$http_host" $andere_origin {' \
  '"~^https://([^|]+)\|\1$" 0;'
for map in paneel_van_andere_site andere_origin; do
  toets_blok "demo" "/bediening/ weigert met \$$map" 'location /bediening/ {' "if (\$$map) {"
done
for map in gereedschap_van_andere_site andere_origin; do
  toets_blok "demo" "/api/demo/ weigert met \$$map" 'location /api/demo/ {' "if (\$$map) {"
done
toets_aantal "demo" "elke weigering is een 403" 'return 403;' 4
toets_bevat "demo" "HSTS van een bestemming niet dubbel" 'proxy_hide_header Strict-Transport-Security;'
toets_bevat "demo" "personalijst zonder wachtwoord, exact" 'location = /api/demo/personas {'
toets_bevat "demo" "alleen over https" 'add_header Strict-Transport-Security "max-age=31536000" always;'
toets_aantal "demo" "beheer-API van Toxiproxy alleen voor het paneel" 'client.fbs.minbzk.nl/fbs-demo-toxiproxy-beheer: "true"' 2
toets_bevat "demo" "simulator alleen met zijn magazijnen naar buiten" 'value: "/magazijn/"'
toets_bevat_niet "demo" "beheer van de simulator niet naar buiten" '/beheer'
toets_aantal "demo" "simulator: lezen, status en verwijderen" 'method: ' 3
toets_bevat_niet "demo" "simulator: geen aanleveren van buiten" 'method: POST'
toets_env "demo" "storingsknop magazijn A verborgen" TOXIPROXY_MAGAZIJN_A_URL ''
toets_env "demo" "storingsknop magazijn B verborgen" TOXIPROXY_MAGAZIJN_B_URL ''
for pad in /api/keten/berichten/_ophalen /api/keten/berichten/_volgen; do
  toets_bevat "demo" "stream $pad zonder request-timeout" "value: \"$pad\""
done
toets_aantal "demo" "één regel zonder request-timeout" 'request: 0s' 1
toets_bevat "demo" "uitzondering op /q alleen met reden" 'fbs.minbzk.nl/backend-zonder-q: "de demo-proxy'
# Zonder deze adressen praat het portaal met de testomgeving op ZAD.
toets_env "demo" "portaal naar de eigen uitvraag" KETEN_BACKEND_URL 'http://berichtenuitvraag.fbs.svc.cluster.local:80'
toets_env "demo" "portaal naar de eigen personadienst" KETEN_PERSONAS_URL 'http://fbs-demo-personas.fbs.svc.cluster.local:8098'
toets_env "demo" "portaal luistert niet op de podnaam" HOSTNAME '0.0.0.0'
toets_env "demo" "paneel opent de Berichtenbox van het portaal" BERICHTENBOX_URL "https://demo.$DEMO_DOMEIN/berichtenbox"
# Een lokaal cluster bereikt de Gateway op een andere poort; de browser moet die in het adres zien.
TOETS_CHART=$DEMO TOETS_RELEASE=fbs-demo toets_render "demo-poort" "${demo[@]}" --set httpsPoort=9443
toets_env "demo-poort" "paneel opent de Berichtenbox met de poort" BERICHTENBOX_URL "https://demo.$DEMO_DOMEIN:9443/berichtenbox"
toets_bevat "demo" "portaal tekent cookies met een eigen geheim" 'name: fbs-demo-portaal'
toets_blok "demo" "Server Actions: portaal krijgt de host van de browser" 'location / {' 'proxy_set_header X-Forwarded-Host $http_host;'
toets_blok "demo" "ketenstream zonder buffering" 'location /api/keten/ {' 'proxy_buffering off;'
toets_blok "demo" "ketenstream met X-Forwarded-Host" 'location /api/keten/ {' 'proxy_set_header X-Forwarded-Host $http_host;'
toets_blok "demo" "wachtwoord van het paneel niet naar het portaal" 'location / {' 'proxy_set_header Authorization "";'
# Geen route naar de uitvraag, in welke vorm ook: toets de bestemming in plaats van de location.
# Elke *_pass, ook midden op een regel, gaat naar een van de drie variabelen, en die drie wijzen naar
# portaal, console en personadienst. Commentaar eerst eraf: dat zegt niets over de route.
vreemd=$(sed 's/#.*//' "$WERK/demo.yaml" | grep -oE '[a-z_]+_pass[[:space:]]+[^;]*;' |
  grep -vxE 'proxy_pass \$(portaal|console|personas);' || true)
bestemmingen=$(sed 's/#.*//' "$WERK/demo.yaml" | grep -oE 'set \$(portaal|console|personas)[[:space:]][^;]*;' | sort | tr '\n' '|')
verwacht='set $console http://fbs-demo-console.fbs.svc.cluster.local:8095;|set $personas http://fbs-demo-personas.fbs.svc.cluster.local:8098;|set $portaal http://fbs-demo-portaal.fbs.svc.cluster.local:3000;|'

if [ -z "$vreemd" ] && [ "$bestemmingen" = "$verwacht" ]; then
  ok "demo: de proxy gaat alleen naar portaal, console en personadienst"
else
  fout "demo: de proxy gaat ook ergens anders heen (pass: '$vreemd'; bestemmingen: '$bestemmingen')"
fi

# Het wachtwoord van het paneel gaat nergens door. Op serverniveau precies één keer, en elk
# location-blok met een eigen proxy_set_header herhaalt hem: zo'n regel heft de erfenis op. Een
# location die deze awk niet kan lezen (op één regel, genest, niet gesloten) is zelf een fout: anders
# valt juist het afwijkende blok stil buiten de controle.
if awk '
  { sub(/[[:space:]]*#.*/, "") }
  /^ {8}proxy_set_header Authorization "";$/ { server++ }
  /(^|[[:space:]])location[[:space:]]/ && !/^ {8}location [^{}]*\{$/ { print "vorm: " $0; fout = 1; next }
  /^ {8}location / { if (in_blok) { print "niet gesloten: " naam; fout = 1 } in_blok = 1; eigen = 0; wist = 0; naam = $0; next }
  in_blok && /^ {8}}$/ { if (eigen && !wist) { print naam; fout = 1 } in_blok = 0; next }
  in_blok && /^ +proxy_set_header Authorization "";$/ { wist = 1 }
  in_blok && /^ +proxy_set_header / { eigen = 1 }
  END { if (in_blok) fout = 1; exit !(server == 1 && !fout) }' "$WERK/demo.yaml" >"$WERK/authorization.txt"; then
  ok "demo: wachtwoord van het paneel op serverniveau en per eigen proxy_set_header gewist"
else
  fout "demo: wachtwoord van het paneel gaat door ($(tr '\n' ' ' <"$WERK/authorization.txt"))"
fi
# Op serverniveau voor console en personalijst, plus de twee locations naar het portaal die hem
# zelf herhalen: een proxy_set_header in een location heft de erfenis op.
toets_blok "demo" "wachtwoord van het paneel niet naar de ketenstream" 'location /api/keten/ {' 'proxy_set_header Authorization "";'

TOETS_RELEASE=berichtenuitvraag toets_render "demo-uitvraag" -f "$CHART/diensten/berichtenuitvraag.yaml" \
  -f "$DEMO/stelsel/berichtenuitvraag.yaml" "${stelsel_demo[@]}"
toets_bevat "demo-uitvraag" "register als config-bestand in de werkmap" 'mountPath: /home/jboss/config'
toets_env "demo-uitvraag" "Redis via Toxiproxy" REDIS_HOSTS 'redis://fbs-demo-toxiproxy:16379'
toets_env "demo-uitvraag" "profiel via Toxiproxy" PROFIEL_SERVICE_URL "https://toxiproxy-profiel.$DEMO_DOMEIN"
toets_env "demo-uitvraag" "simulator over https" MAGAZIJN_SIMULATOR_URL "https://simulator.$DEMO_DOMEIN"
toets_bevat_niet "demo-uitvraag" "geen eigen route" 'kind: HTTPRoute'

for m in a b; do
  TOETS_RELEASE=berichtenmagazijn-$m toets_render "demo-magazijn-$m" "${magazijn_demo[@]}" \
    -f "$DEMO/stelsel/berichtenmagazijn-$m.yaml" "${stelsel_demo[@]}" --set "ingress.hostname=berichtenmagazijn-$m.$DEMO_DOMEIN"
  toets_env "demo-magazijn-$m" "eigen schema" DB_SCHEMA "magazijn_$m"
  toets_env "demo-magazijn-$m" "profiel rechtstreeks, niet via Toxiproxy" PROFIEL_SERVICE_URL "https://profiel.$DEMO_DOMEIN"
  toets_bevat "demo-magazijn-$m" "route alleen voor wat de uitvraag leest" 'value: "/api/v1/berichten"'
  toets_bevat_niet "demo-magazijn-$m" "aanleveren niet van buiten" 'value: "/api/v1"'
done

toets_env "demo-magazijn-a" "aanmelding naar de uitvraag via Toxiproxy" AANMELD_URL \
  "https://aanmelding.$DEMO_DOMEIN/api/v1/aanmeldingen"
toets_env "demo-magazijn-a" "OIN van RVO, zoals in het register van de uitvraag" MAGAZIJN_OIN '00000000000000100000'
toets_env "demo-magazijn-b" "OIN van de Belastingdienst, zoals in het register van de uitvraag" MAGAZIJN_OIN '00000001823288444000'

TOETS_RELEASE=stelselregister toets_render "demo-stelselregister" -f "$CHART/diensten/stelselregister.yaml" \
  -f "$DEMO/stelsel/stelselregister.yaml" "${stelsel_demo[@]}" --set "ingress.hostname=stelselregister.$DEMO_DOMEIN"
toets_bevat "demo-stelselregister" "keystore blijft gemount naast het register" 'mountPath: /etc/stelselregister'

# Wat per release klopt, kan samen nog mis zijn; de regels staan in policy/demo/.
conftest_met_regels "demo: samenhang van de vijf releases" --combine --namespace demo --policy "$POLICY" \
  "$WERK/demo.yaml" "$WERK/demo-uitvraag.yaml" "$WERK/demo-magazijn-a.yaml" "$WERK/demo-magazijn-b.yaml" \
  "$WERK/demo-stelselregister.yaml"

# De tag-vormen die de keten publiceert, in elk eigen image.
for t in pr-467-0123abc main-0123abc-r2-k1; do
  TOETS_CHART=$DEMO TOETS_RELEASE=fbs-demo toets_render "demo-tag-$t" "${demo[@]}" --set "images.tag=$t"
  toets_aantal "demo-tag-$t" "tag in de vijf eigen images" ":$t" 5
done

for dienst in berichtenuitvraag berichtenmagazijn stelselregister; do
  TOETS_RELEASE=$dienst toets_weigering "demo-$dienst-zonder-domein" "demo.basisdomein is verplicht" \
    -f "$CHART/diensten/$dienst.yaml" -f "$DEMO/stelsel/$dienst.yaml" --set dienst.image.tag=main-0123abc \
    --set dienst.tlsTermination=mesh --set cluster.gateway.name=web --set ingress.hostname=x.example.nl
done

demo_weigering() {
  TOETS_CHART=$DEMO TOETS_RELEASE=fbs-demo toets_weigering "$1" "$2" "${demo[@]}" "${@:3}"
}

demo_weigering "demo-zonder-domein" "basisdomein is verplicht" --set basisdomein=
for d in Fbs.Example.nl https://fbs.example.nl fbs.example.nl. localhost -fbs.example.nl; do
  demo_weigering "demo-domein-$d" "basisdomein \"$d\" is geen DNS-naam" --set "basisdomein=$d"
done
demo_weigering "demo-zonder-gateway" "cluster.gateway.name is verplicht" --set cluster.gateway.name=
demo_weigering "demo-zonder-listener" "cluster.gateway.sectionName is verplicht" --set cluster.gateway.sectionName=
demo_weigering "demo-zonder-tag" "images.tag is verplicht" --set images.tag=
for t in latest main main-0123ab main-0123ABC main-0123abcd pr--0123abc pr-12-0123abc-x1; do
  demo_weigering "demo-tag-$t" "images.tag \"$t\" is geen main-<sha7>" --set "images.tag=$t"
done
demo_weigering "demo-portaal-zonder-digest" 'images.portaal "ghcr.io/minbzk/moza-portaal:main" staat niet op digest' \
  --set images.portaal=ghcr.io/minbzk/moza-portaal:main
demo_weigering "demo-nginx-op-tag" 'images.nginx "nginx:1.31" staat niet op digest' --set images.nginx=nginx:1.31
demo_weigering "demo-toxiproxy-op-tag" 'images.toxiproxy "ghcr.io/shopify/toxiproxy:2.13.0" staat niet op digest' \
  --set images.toxiproxy=ghcr.io/shopify/toxiproxy:2.13.0
demo_weigering "demo-redis-op-tag" 'images.redis "redis:7" staat niet op digest' --set images.redis=redis:7
demo_weigering "demo-zonder-register" "magazijnenregister is leeg" --set magazijnenregister=
demo_weigering "demo-zonder-set" "simulatorSet is leeg" --set simulatorSet=
# De twee bestanden verwisseld: elk heeft een eigen voorvoegsel.
demo_weigering "demo-set-als-register" "magazijnenregister is leeg of bevat geen magazijnen" \
  --set-string 'magazijnenregister=magazijnsimulator.magazijnen."00000009000000000001".naam=x'
for p in servicePoort uitvraagPoort magazijnPoort; do
  demo_weigering "demo-$p-als-tekst" "stelsel.$p is geen poortnummer" --set-string "stelsel.$p=http"
done
for p in 0 65536 -1; do
  demo_weigering "demo-httpsPoort-$p" "httpsPoort $p is geen poortnummer van 1 tot 65535" --set "httpsPoort=$p"
done
demo_weigering "demo-httpsPoort-als-tekst" "httpsPoort https is geen poortnummer" --set-string httpsPoort=https
# Alle fouten in één keer, niet alleen de eerste.
demo_weigering "demo-twee-fouten" "basisdomein is verplicht" --set basisdomein= --set images.tag=
demo_weigering "demo-twee-fouten-tweede" "images.tag is verplicht" --set basisdomein= --set images.tag=

# Aangemelde magazijnen (demo-op-fundament.sh aanmelden): achter het gegenereerde register, en per
# ontvanger een mapping met voorrang in de profielstub. Alleen die stub start opnieuw.
cat >"$WERK/aanmeldingen.yaml" <<'EOF'
aanmeldingen:
  register: |
    magazijnen."00000009000000000777".url=https://berichtenmagazijn-c.voorbeeld.nl
    magazijnen."00000009000000000777".naam=Testmagazijn C
  optIns:
    - ontvanger: KVK:90000014
      oins: ["00000009000000000777"]
      basis:
        partijId: 902
        voorkeuren:
          - voorkeurType: OntvangViaBerichtenbox
            waarde: "true"
            scopes:
              - partij: {identificatieType: OIN, identificatieNummer: "00000000000000100000"}
              - partij: {identificatieType: OIN, identificatieNummer: "00000009000000000777"}
EOF
TOETS_CHART=$DEMO TOETS_RELEASE=fbs-demo toets_render "demo-aanmeldingen" "${demo[@]}" -f "$WERK/aanmeldingen.yaml"
toets_bevat "demo-aanmeldingen" "register: het aangemelde magazijn" 'magazijnen.\"00000009000000000777\".url=https://berichtenmagazijn-c.voorbeeld.nl'
toets_bevat "demo-aanmeldingen" "register: het gegenereerde blijft" 'magazijnen.\"00000009000000000001\".url='
toets_bevat "demo-aanmeldingen" "profielstub: mappings uit de ConfigMap" 'mountPath: /home/wiremock/mappings/aanmeldingen'
toets_bevat "demo-aanmeldingen" "opt-in: voorrang op de stubs uit het image" '\"priority\":0'
toets_bevat "demo-aanmeldingen" "opt-in: alleen voor die ontvanger" "@.identificatieNummer == '90000014'"
toets_aantal "demo-aanmeldingen" "opt-in: een OIN die er al in stond, niet twee keer" '00000009000000000777\"' 2
# De checksum per pod over wat hij mount: alleen de profielstub start opnieuw.
checksum_van() {
  awk -v n="$1" '/^---/ {kind = ""; naam = ""} /^kind: / {kind = $2} kind == "Deployment" && /^  name: / {naam = $2}
    naam == n && /checksum\/config:/ {print $2; exit}' "$2"
}
for d in demo-proxy profiel simulator; do
  if [ "$(checksum_van "fbs-demo-$d" "$WERK/demo.yaml")" = "$(checksum_van "fbs-demo-$d" "$WERK/demo-aanmeldingen.yaml")" ]; then
    [ "$d" != profiel ] && ok "demo-aanmeldingen: $d start niet opnieuw" || fout "demo-aanmeldingen: profiel start niet opnieuw"
  else
    [ "$d" = profiel ] && ok "demo-aanmeldingen: profiel start opnieuw" || fout "demo-aanmeldingen: $d start opnieuw"
  fi
done

aanmelding_weigering() {
  demo_weigering "$1" "$2" -f "$WERK/aanmeldingen.yaml" "${@:3}"
}

aanmelding_weigering "demo-aanmelding-andere-sleutel" '"quarkus.http.port=1" is geen regel magazijnen' \
  --set-string 'aanmeldingen.register=quarkus.http.port=1'
aanmelding_weigering "demo-aanmelding-http" 'is geen regel magazijnen' \
  --set-string 'aanmeldingen.register=magazijnen."00000009000000000777".url=http://c.voorbeeld.nl'
printf '%s\n' 'magazijnen."00000009000000000777".url=https://c.voorbeeld.nl' 'magazijnen."00000009000000000777".naam=C\' \
  'quarkus.http.port=1' >"$WERK/aanmelding-backslash.properties"
aanmelding_weigering "demo-aanmelding-backslash" 'naam=C\\" is geen regel magazijnen' \
  --set-file "aanmeldingen.register=$WERK/aanmelding-backslash.properties"
printf '%s\n%s\r%s\n' 'magazijnen."00000009000000000777".url=https://c.voorbeeld.nl' 'magazijnen."00000009000000000777".naam=C' \
  'quarkus.http.port=1' >"$WERK/aanmelding-cr.properties"
aanmelding_weigering "demo-aanmelding-cr-in-naam" 'is geen regel magazijnen' \
  --set-file "aanmeldingen.register=$WERK/aanmelding-cr.properties"
aanmelding_weigering "demo-aanmelding-zonder-naam" "00000009000000000777 heeft niet zowel url als naam" \
  --set-string 'aanmeldingen.register=magazijnen."00000009000000000777".url=https://c.voorbeeld.nl'
printf '%s\n' 'magazijnen."00000009000000000001".url=https://c.voorbeeld.nl' 'magazijnen."00000009000000000001".naam=C' \
  >"$WERK/aanmelding-dubbel.properties"
aanmelding_weigering "demo-aanmelding-al-in-register" "00000009000000000001 staat al in het gegenereerde magazijnenregister" \
  --set-file "aanmeldingen.register=$WERK/aanmelding-dubbel.properties"
aanmelding_weigering "demo-opt-in-zonder-aanmelding" "00000009000000000777 is geen aangemeld magazijn" \
  --set-string 'aanmeldingen.register='
aanmelding_weigering "demo-opt-in-ontvanger" '"KVK:1" is geen KVK:<nummer> of BSN:<nummer>' \
  --set-string 'aanmeldingen.optIns[0].ontvanger=KVK:1'
aanmelding_weigering "demo-opt-in-zonder-voorkeur" "basis heeft geen voorkeur OntvangViaBerichtenbox" \
  --set-string 'aanmeldingen.optIns[0].basis.voorkeuren[0].voorkeurType=Anders'

# De sandbox (fundament-testcluster.sh demo) geeft uitvraag en magazijnen de lokale CA als
# jssecacerts. Die values herhalen de lijsten uit stelsel/ en uit het voorbeeld met CloudNativePG,
# want Helm vervangt een lijst; het register en de CA's van de databases moeten blijven staan. In een
# subshell: lib.sh zet globale namen, en die horen niet in deze controle.
for release in berichtenuitvraag berichtenmagazijn-a; do
  # shellcheck source=charts/demo-op-fundament/lib.sh
  (source "$CHARTS/demo-op-fundament/lib.sh" && values_demo_jssecacerts "$release" /usr/lib/jvm/jre) \
    >"$WERK/jssecacerts-$release.yaml"
done

TOETS_RELEASE=berichtenuitvraag toets_render "demo-uitvraag-sandbox" -f "$CHART/diensten/berichtenuitvraag.yaml" \
  -f "$DEMO/stelsel/berichtenuitvraag.yaml" "${stelsel_demo[@]}" -f "$WERK/jssecacerts-berichtenuitvraag.yaml"
toets_bevat "demo-uitvraag-sandbox" "register blijft gemount" 'mountPath: /home/jboss/config'
toets_bevat "demo-uitvraag-sandbox" "register uit de ConfigMap van fbs-demo" 'name: fbs-demo-magazijnenregister'
toets_bevat "demo-uitvraag-sandbox" "CA van het logboek blijft gemount" 'mountPath: /etc/fbs/ldv-ca'
toets_bevat "demo-uitvraag-sandbox" "lokale CA als jssecacerts van de JVM" 'mountPath: /usr/lib/jvm/jre/lib/security/jssecacerts'
toets_bevat "demo-uitvraag-sandbox" "alleen dat bestand, niet de hele map" 'subPath: jssecacerts'

TOETS_RELEASE=berichtenmagazijn-a toets_render "demo-magazijn-sandbox" "${magazijn_demo[@]}" \
  -f "$DEMO/stelsel/berichtenmagazijn-a.yaml" "${stelsel_demo[@]}" --set "ingress.hostname=berichtenmagazijn-a.$DEMO_DOMEIN" \
  -f "$WERK/jssecacerts-berichtenmagazijn-a.yaml"
toets_bevat "demo-magazijn-sandbox" "CA van de database blijft gemount" 'mountPath: /etc/fbs/db-ca'
toets_aantal "demo-magazijn-sandbox" "datasource en logboek controleren de server nog" 'sslmode=verify-full&sslrootcert=/etc/fbs/db-ca/ca.crt' 2
toets_bevat "demo-magazijn-sandbox" "lokale CA als jssecacerts van de JVM" 'mountPath: /usr/lib/jvm/jre/lib/security/jssecacerts'

echo "== uitkomst =="

if [ "$geslaagd" -ne "$VERWACHTE_CONTROLES" ]; then
  fout "$geslaagd controles geslaagd, verwacht precies $VERWACHTE_CONTROLES; pas VERWACHTE_CONTROLES aan als de wijziging bedoeld is"
fi

echo "$geslaagd geslaagd, $fouten fout"

[ "$fouten" -eq 0 ]
