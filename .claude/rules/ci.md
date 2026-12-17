---
paths:
  - ".github/**"
  - "demo/environment/zad-beheer/**"
---

# CI, gedeelde scripts en de deploy-keten

De subagent `ci-workflow-reviewer` toetst wijzigingen hier op de valkuilen die groen falen. Na een
edit onder `.github/scripts/` draait een hook de bijbehorende `test-*.sh`.

## Een ZAD-project-id wijzigen

De ids staan in CLAUDE.md onder "ZAD deploy & GitOps". Een id wijzigen moet in
`.github/workflows/deploy.yml`, in de matrix van `.github/workflows/cleanup-preview.yml`, in de
`zad`-matrix van `.github/workflows/preview-resten.yml` (`test-preview-resten.sh` eist dat die
laatste twee gelijk zijn), in de tabel van `.github/scripts/meetgegevens-scraper.sh`
(`test-meetgegevens-scraper.sh` legt hem naast `deploy.yml`), en voor de monitoring in
`demo/environment/zad-beheer/prometheus.yml` en `inrichten.sh`.

## Scripts en workflows

| Pad | Beschrijving |
|-----|--------------|
| `.github/scripts/wijzigingsfilter.sh`  | Bepaalt per PR wat er moet draaien (code-checks, deploy, test-scope, fuzz); deploy.yml, test.yml, detekt.yml en cflite_pr.yml delen dit script. Unittests ernaast in `test-wijzigingsfilter.sh`, gedraaid door `ci-scripts.yml` |
| `.github/scripts/uitrol-poort.sh`      | Oordeelt ná een deploy-run of er terecht wél of niet is uitgerold — een overgeslagen gate mag geen groene, lege run opleveren |
| `.github/scripts/opruim-oordeel.sh`    | Oordeelt ná een `cleanup-preview.yml`-run: precies één uitkomst per opruiming (gelukt, niets te doen, mislukt), zodat een opruiming die stilviel niet leest als een die klaar is |
| `.github/scripts/merge-guard.sh`       | Controleert één gerenderde compose-merge van een FSC-peer-harness op de eisen die in een gedeelde netns gelden |
| `.github/scripts/selinux-label-guard.sh` | Eist `:z` op elke bind-mount van een gerenderde podman-merge (bridge, hostnet, federatie; peers én demo-stack), zodat de opstellingen op een SELinux-enforcing-host starten |
| `.github/scripts/use-case-deelnemers.py` | Legt elk Mermaid-sequence diagram in `docs/architecture/workspace-docs/` tegen het C4-model, en eist er minstens één per use-case-pagina (`*-uc<n>-*.md`): elke deelnemer is een element uit `workspace.dsl`, elke pijl en notitie noemt alleen gedeclareerde deelnemers. Leest een strikte deelverzameling van Mermaid (één statement per regel; geen directives, frontmatter, boxen, `;` of `#`): wat erbuiten valt, faalt. Een label mag de naam zonder toevoeging tussen haakjes zijn ("Berichtenmagazijn" staat voor elk magazijn). Hernoem je een element, werk dan de diagrammen mee bij. Suite ernaast in `test-use-case-deelnemers.sh` |
| `.github/scripts/portaal-pin.sh`       | Vergelijkt de gepinde Berichtenbox-digest in `compose.yaml` met de laatste main-commit van `MinBZK/moza-portaal` (`main-<sha7>`; een `pr-*`-tag is een preview) en rapporteert een status; `pin-consistency.yml` en `portaal-pin.yml` delen hem |
| `.github/scripts/portaal-pin-pr.sh`    | Biedt een achterlopende Berichtenbox-pin als PR aan en sluit die PR zodra de pin bij is; vervangt Dependabot voor dít image (reden bij de `ignore`-regel in `.github/dependabot.yml`). Fixture-suite ernaast in `test-portaal-pin-pr.sh` |
| `.github/scripts/pin-pr-lib.sh`        | Gedeeld PR-onderhoud van de twee pin-scripts (`fuzz-basis-pin.sh` en `portaal-pin-pr.sh`): token eisen, de eigen PR vinden zonder fork-PR's te raken, de branch publiceren, de PR opruimen. Wordt gesourcet; het oordeel over "verouderd" blijft per pad |
| `.github/scripts/pin-pr-teststubs.sh`  | Gedeelde harness van de twee pin-suites (`gh`/`git`-stubs met faal-schakelaars, asserties, opzet per geval). Bewust niet `test-*.sh`: `ci-scripts.yml` draait elk `test-*.sh` als suite. Zelftest ernaast in `test-pin-pr-teststubs.sh` — zonder die suite zou één regel in de harness beide pin-suites betekenisloos maken zonder dat een telling daalt |
| `.github/scripts/zad-taak-lib.sh`      | Gedeeld wachten op een taak van Operations Manager (`cross-domain-preview.sh` en `preview-klaarzetten.sh`): een mislukte opvraging wordt herhaald, twintig op rij of een 401/403 breekt af, de grens van twee minuten per taak blijft. Wordt gesourcet; wat een eindtoestand betekent blijft per script |
| `.github/workflows/cleanup-preview.yml` | Opruimen van een preview (ZAD-deployments, GitHub-omgeving/-deployments, comment, ghcr-versies); `workflow_dispatch` op PR-nummer |
| `.github/workflows/preview-resten.yml` | Werkdagelijkse controle op preview-resten die niet bij een open PR horen: ruimt op via `cleanup-preview.yml`, verwijdert losse ongetagde ghcr-versies, en houdt wat blijft staan bij in één issue in deze repo ("Achtergebleven preview-resten") |
