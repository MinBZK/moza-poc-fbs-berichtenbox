#!/usr/bin/env bash
# Unittests voor merge-queue-getest.sh, en voor de aansluiting op deploy.yml en test.yml. Geen
# netwerk: een gh-stub op het pad geeft een geregisseerd antwoord.
#
# `getest=true` laat de push-run van deploy.yml zijn tests overslaan. Alleen een aantoonbare
# overeenkomst mag dat opleveren; elke twijfel hoort op `getest=false` uit te komen.

set -euo pipefail

REPO_ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
readonly REPO_ROOT
readonly SCRIPT="$REPO_ROOT/.github/scripts/merge-queue-getest.sh"
readonly DEPLOY_YML="$REPO_ROOT/.github/workflows/deploy.yml"
readonly TEST_YML="$REPO_ROOT/.github/workflows/test.yml"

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

werkmap=$(mktemp -d)
trap 'rm -rf "$werkmap"' EXIT

readonly BOOM=1111111111111111111111111111111111111111
readonly ANDERE_BOOM=2222222222222222222222222222222222222222

maak_stub() {
  local antwoord=$1 rc=${2:-0}

  printf '%s' "$antwoord" >"$werkmap/antwoord"
  rm -f "$werkmap/aanroepen"

  cat >"$werkmap/gh" <<STUB
#!/usr/bin/env bash
printf '%s\n' "\$*" >>"$werkmap/aanroepen"
cat "$werkmap/antwoord"
exit $rc
STUB
  chmod +x "$werkmap/gh"
}

# Standaard een push naar main; per geval overschrijfbaar via de omgeving van de aanroep.
draai() {
  STDOUT=$(PATH="$werkmap:$PATH" EVENT="${EVENT-push}" REF="${REF-refs/heads/main}" REPO="${REPO-MinBZK/repo}" \
    TREE="${TREE-$BOOM}" WORKFLOW="${WORKFLOW-deploy.yml}" bash "$SCRIPT" 2>"$werkmap/stderr")
  STDERR=$(cat "$werkmap/stderr")
  AANROEPEN=$(cat "$werkmap/aanroepen" 2>/dev/null || true)
}

runs() {
  local bomen=("$@") json='{"workflow_runs":[' eerste=1

  for boom in "${bomen[@]}"; do
    [ "$eerste" -eq 1 ] || json+=','
    eerste=0

    if [ "$boom" = null ]; then
      json+='{"head_commit":null}'
    else
      json+="{\"head_commit\":{\"tree_id\":\"$boom\"}}"
    fi
  done

  printf '%s' "$json]}"
}

# --- aantoonbaar getest ------------------------------------------------------------------------
for aantal in 1 3; do
  case "$aantal" in
    1) maak_stub "$(runs "$BOOM")" ;;
    3) maak_stub "$(runs "$ANDERE_BOOM" null "$BOOM")" ;;
  esac

  draai
  gelijk "tree onder $aantal geslaagde run(s), ook naast een run zonder head_commit: getest" "getest=true" "$STDOUT"
done

bevat "alleen geslaagde merge-queue-runs van de opgegeven workflow" \
  'repos/MinBZK/repo/actions/workflows/deploy.yml/runs?event=merge_group&status=success' "$AANROEPEN"
bevat "de overslag is zichtbaar in de run" '::notice::' "$STDERR"

# --- geen overeenkomst -------------------------------------------------------------------------
maak_stub "$(runs "$ANDERE_BOOM")"
draai
gelijk "andere tree in de queue: niet getest" "getest=false" "$STDOUT"
bevat "het wachten op de tests is zichtbaar in de run" '::notice::' "$STDERR"

maak_stub "$(runs)"
draai
gelijk "geen enkele geslaagde merge-queue-run: niet getest" "getest=false" "$STDOUT"

maak_stub "$(runs null)"
draai
gelijk "alleen runs zonder head_commit: niet getest" "getest=false" "$STDOUT"

# Een prefix van een geteste tree is geen overeenkomst.
maak_stub "$(runs "${BOOM}0")"
draai
gelijk "een langere tree die met deze begint: niet getest" "getest=false" "$STDOUT"

# --- twijfel valt op testen --------------------------------------------------------------------
maak_stub "$(runs "$BOOM")" 1
draai
gelijk "gh faalt: niet getest" "getest=false" "$STDOUT"

maak_stub 'geen json'
draai
gelijk "onleesbaar antwoord: niet getest" "getest=false" "$STDOUT"

maak_stub "$(runs "$BOOM")"

for geval in "EVENT=merge_group" "EVENT=pull_request" "EVENT=" "REF=refs/heads/feature" "REF=" \
  "TREE=" "TREE=abc" "TREE=${BOOM}x" "REPO=" "REPO=a/b/c" "WORKFLOW=" "WORKFLOW=../deploy.yml"; do
  rm -f "$werkmap/aanroepen"
  STDOUT=$(env "$geval" bash -c '
    : "${EVENT=push}" "${REF=refs/heads/main}" "${REPO=MinBZK/repo}" "${TREE='"$BOOM"'}" "${WORKFLOW=deploy.yml}"
    export EVENT REF REPO TREE WORKFLOW
    PATH="'"$werkmap"':$PATH" bash "'"$SCRIPT"'" 2>/dev/null')
  gelijk "$geval: niet getest" "getest=false" "$STDOUT"
done

gelijk "zonder geldige invoer wordt gh niet aangeroepen" "" "$(cat "$werkmap/aanroepen" 2>/dev/null || true)"

# --- uitvoer is één outputregel ----------------------------------------------------------------
maak_stub "$(runs "$BOOM")"
draai
gelijk "stdout is precies één regel" 1 "$(grep -c . <<<"$STDOUT")"

# --- aansluiting op de workflows ----------------------------------------------------------------
# De uitkomst moet bij test.yml aankomen, en test.yml moet er alleen de shards mee overslaan.
changes=$(python3 - "$DEPLOY_YML" <<'PY'
import sys
import yaml

jobs = yaml.safe_load(open(sys.argv[1], encoding="utf-8"))["jobs"]
changes = jobs["changes"]
stap = next((s for s in changes["steps"] if s.get("id") == "getest"), {})
print("output=" + str(changes.get("outputs", {}).get("getest", "")))
print("script=" + str(".github/scripts/merge-queue-getest.sh" in str(stap.get("run", ""))))
print("tree=" + str(stap.get("env", {}).get("TREE", "")))
print("workflow=" + str(stap.get("env", {}).get("WORKFLOW", "")))
print("actions=" + str(changes.get("permissions", {}).get("actions", "")))
print("doorgifte=" + str(jobs["checks-test"].get("with", {}).get("al-getest", "")))
PY
)
waarde() { sed -n "s/^$1=//p" <<<"$changes"; }

gelijk "changes publiceert de uitkomst" '${{ steps.getest.outputs.getest }}' "$(waarde output)"
gelijk "de stap roept het script aan" True "$(waarde script)"
gelijk "de tree komt uit de push zelf" '${{ github.event.head_commit.tree_id }}' "$(waarde tree)"
gelijk "het script kijkt naar de merge-queue-runs van deploy.yml" deploy.yml "$(waarde workflow)"
gelijk "changes mag workflow-runs lezen" read "$(waarde actions)"
gelijk "checks-test krijgt de uitkomst" '${{ needs.changes.outputs.getest }}' "$(waarde doorgifte)"

test_yml=$(python3 - "$TEST_YML" <<'PY'
import sys
import yaml

data = yaml.safe_load(open(sys.argv[1], encoding="utf-8"))
aan = data.get(True, data.get("on", {}))
print("push=" + ",".join((aan.get("push") or {}).get("branches", [])))
print("shard-if=" + str(data["jobs"]["shard"].get("if", "")))
print("groep=" + str(data.get("concurrency", {}).get("group", "")))
PY
)
test_waarde() { sed -n "s/^$1=//p" <<<"$test_yml"; }

gelijk "test.yml toetst main in een eigen push-run" main "$(test_waarde push)"
bevat "de shards slaan alleen op een push over op al-getest" "!(inputs.al-getest == 'true' && github.event_name == 'push')" "$(test_waarde shard-if)"
bevat "de concurrency-groep scheidt de eigen push-run van de aangeroepen" 'github.workflow' "$(test_waarde groep)"

if [ "$mislukt" -ne 0 ]; then
  echo "Niet alle tests geslaagd." >&2
  exit 1
fi

echo "Alle tests geslaagd."
echo "ASSERTIES=$asserties"
