#!/usr/bin/env bash
# Oordeelt of de tree van een push naar main al groen door de merge queue kwam. Uitvoer op stdout:
# precies één regel `getest=true` of `getest=false`; uitleg op stderr.
#
# Met `getest=true` slaat deploy.yml de tests van zijn push-run over, zodat de uitrol naar `test`
# niet nogmaals op dezelfde tests wacht. De merge queue squasht, dus de commit op main is nieuw maar
# zijn tree is precies wat de queue getest heeft; op de tree vergelijken en niet op de sha. De
# tests draaien op main daarnaast nog in een eigen push-run van test.yml, waar niets op wacht.
#
# Alleen een aantoonbare overeenkomst levert `true`. Elke twijfel — geen push naar main, een tree
# die geen tree-id is, een mislukte opvraging — levert `false`, en dan test de push zoals altijd.
#
# Invoer via de omgeving: EVENT, REF, REPO, TREE (de tree-id van de gepushte commit) en WORKFLOW
# (het bestand van de workflow waarvan de merge-queue-runs tellen).

set -uo pipefail

# Zoveel recente geslaagde merge-queue-runs zijn genoeg: de push volgt direct op de queue-run van
# zijn eigen commit, en `max_entries_to_build` van de queue is klein.
readonly AANTAL_RUNS=30

oordeel() {
  echo "getest=$1"
  echo "$2" >&2
}

main() {
  if [ "${EVENT:-}" != "push" ] || [ "${REF:-}" != "refs/heads/main" ]; then
    oordeel false "Geen push naar main — de tests draaien zoals altijd."

    return 0
  fi

  if ! [[ "${TREE:-}" =~ ^[0-9a-f]{40}([0-9a-f]{24})?$ ]]; then
    oordeel false "::warning::Geen geldige tree-id voor deze push ('${TREE:-}') — de tests draaien zoals altijd."

    return 0
  fi

  if ! [[ "${REPO:-}" =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$ ]] || ! [[ "${WORKFLOW:-}" =~ ^[A-Za-z0-9_.-]+\.ya?ml$ ]]; then
    oordeel false "::warning::REPO of WORKFLOW ontbreekt of is ongeldig — de tests draaien zoals altijd."

    return 0
  fi

  local antwoord bomen

  if ! antwoord=$(gh api "repos/$REPO/actions/workflows/$WORKFLOW/runs?event=merge_group&status=success&per_page=$AANTAL_RUNS"); then
    oordeel false "::warning::Merge-queue-runs niet op te vragen — de tests draaien zoals altijd."

    return 0
  fi

  if ! bomen=$(jq -er '.workflow_runs | map(.head_commit.tree_id // empty) | .[]' <<<"$antwoord"); then
    oordeel false "::warning::Antwoord met merge-queue-runs niet te lezen of leeg — de tests draaien zoals altijd."

    return 0
  fi

  if grep -qxF "$TREE" <<<"$bomen"; then
    oordeel true "::notice::Tree $TREE kwam groen door de merge queue — de tests van deze push-run vallen af; test.yml toetst main daarnaast in een eigen run."
  else
    oordeel false "::notice::Tree $TREE staat niet bij de laatste $AANTAL_RUNS geslaagde merge-queue-runs — de tests draaien zoals altijd."
  fi
}

if [ "${BASH_SOURCE[0]}" = "$0" ]; then
  main "$@"
fi
