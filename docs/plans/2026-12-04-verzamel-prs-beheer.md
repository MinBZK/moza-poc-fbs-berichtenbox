# Stappenplan: de beheer-PR's samenvoegen tot drie verzamel-PR's

**Status:** Uitgevoerd

Opgesteld op 2026-12-04, op verzoek van de reviewer. Uit te voeren door de auteur van de PR's,
met Claude Code.

## Waarom

De beheerreeks bestaat uit 19 draft-PR's (#494 t/m #515) in twee stapels. Voor review en testen
worden ze samengevoegd tot drie verzamel-PR's, één per testopstelling. Het aantal open PR's gaat
daarmee van 19 naar 6.

De auteur voert dit uit, niet de reviewer. `main` eist dat de laatste push door iemand anders
wordt goedgekeurd dan wie hem deed (`require_last_push_approval`). Pusht de reviewer, dan kan hij
daarna niet meer goedkeuren.

## Voor Claude: zo voer je dit uit

Werk de stappen af in de volgorde 0, A, B, C, D, E. Meld na elke stap kort wat er gebeurd is.

**Stop en vraag de gebruiker** als:

- een tip niet overeenkomt met de tabel hieronder;
- git een push weigert omdat hij geen fast-forward is;
- een conflict niet in dit plan staat, of de bedoeling van een van beide kanten onduidelijk is;
- een test faalt en dat niet door de samenvoeging te verklaren is.

**Nooit:**

- pushen naar `main`;
- force-pushen;
- een branch hernoemen (dat sluit de PR);
- een branch verwijderen;
- een PR uit draft halen;
- een reviewer toevoegen;
- een sluitwoord in een PR-body zetten (`Closes`, `Fixes`, `Resolves`). Verwijs met
  `Refs MinBZK/MijnOverheidZakelijk#<n>`, zoals in de bestaande PR's.

**Altijd:**

- `git fetch origin` aan het begin van elke stap;
- `main` inmergen met `git merge`, niet met rebase, want de branches zijn gedeeld;
- `./mvnw clean ...`, nooit zonder `clean`;
- werken in een eigen worktree, niet in een checkout met lopend werk.

**Titel en body van een PR bijwerken.** `gh pr edit` faalt in deze repo (Projects classic). Gebruik
daarom:

```bash
gh api -X PATCH repos/MinBZK/moza-poc-fbs-berichtenbox/pulls/<n> -f title='<titel>' -F body=@<bestand>
```

Lees de body daarna terug en controleer dat hij echt gewijzigd is.

**De basis van een PR wijzigen:**

```bash
gh api -X PATCH repos/MinBZK/moza-poc-fbs-berichtenbox/pulls/<n> -f base=<branch>
```

## Uitgangssituatie (2026-12-04)

`main` stond op `07c968a08a0a`.

| PR | Branch | Basis | Tip | Gaat naar |
|---|---|---|---|---|
| #494 | `feature/1474-basismeetgegevens` | `main` | `b08905a6a417` | **verzamel-PR A** |
| #498 | `feature/1483-stelseldocument-meetbaar` | `feature/1474-basismeetgegevens` | `628db9bf6439` | A |
| #499 | `feature/1488-publicatie-meetbaar` | `feature/1474-basismeetgegevens` | `cce5190b9ea8` | A |
| #500 | `feature/1489-wissen-meetbaar` | `feature/1474-basismeetgegevens` | `67d71f91d5e8` | A |
| #501 | `feature/1492-logboek-meetbaar` | `feature/1474-basismeetgegevens` | `04438148ac22` | A |
| geen PR | `feature/meetgegevens-integratie` | | `f4e3fba0945f` | A |
| #510 | `feature/1477-dashboards-meldingen` | `feature/meetgegevens-integratie` | `833d20790535` | A |
| #511 | `feature/1477-beheer-in-demo` | `feature/1477-dashboards-meldingen` | `2c0ee387b826` | A |
| #509 | `feature/1473-beheerpoort-scrape` | `feature/meetgegevens-integratie` | `fdf778063aaf` | **verzamel-PR C** |
| #513 | `feature/1473-extra-token` | `feature/1473-beheerpoort-scrape` | `29e8537487ca` | C |
| #514 | `feature/1477-beheer-op-zad` | `feature/1477-beheer-in-demo` | `7cad4735a6eb` | C |
| #495 | `feature/1483-beheerconsole` | `main` | `ba46e1d879d6` | **verzamel-PR B** |
| #496 | `feature/1483-stelseloverzicht` | `feature/1483-beheerconsole` | `5c81a2c2039b` | B |
| #497 | `feature/1483-beheerconsole-zad` | `feature/1483-stelseloverzicht` | `af7ec6879bba` | B |
| #502 | `chore/beheerconsole-node-pin` | `feature/1483-beheerconsole-zad` | `6c9242893159` | B |
| #506 | `feature/beheerconsole-openapi-basisadres` | `feature/1483-stelseloverzicht` | `7cafcf6a18ef` | B |
| #515 | `feature/1477-meldingen-console` | `feature/1483-beheerconsole-zad` | `d2d64dedc474` | B |
| #503 | `feature/stelselregister-openapi-basisadres` | `main` | `0fbbe13c9ea0` | blijft los, `main` inmergen |
| #504 | `chore/ci-suites-demo-environment` | `main` | `4b0d990e222d` | blijft los, niets te doen |
| #505 | `chore/ghcr-anoniem-ophalen` | `main` | `29638b2bbbce` | blijft los, `main` inmergen |

Op 2026-12-04 is gecontroleerd dat de bovenste branch van elke stapel de tips van alle PR's eronder
bevat. Het opnemen is daardoor op de meeste plekken een fast-forward.

### Het doel

| Verzamel-PR | Is | Branch | Basis | Testopstelling | Issues (`Refs`) |
|---|---|---|---|---|---|
| **A** | #494 | `feature/1474-basismeetgegevens` | `main` | de demo-stack met Prometheus en Grafana | #1474, #1483 (meetwaarden van het stelseldocument), #1488, #1489, #1492, #1477, #1478 |
| **B** | #495 | `feature/1483-beheerconsole` | `main` | de beheerconsole naast de demo | #1483, #1478, #1469 |
| **C** | #509 | `feature/1473-beheerpoort-scrape` | `feature/1474-basismeetgegevens` (A) | het token op de beheerpoort; de rest alleen op ZAD | #1473, #1477, #1478 |

## Hoe een PR opgaat in een andere

Push de tip van de bovenliggende branch naar de basisbranch van de PR:

```bash
git push origin <sha>:refs/heads/<basisbranch>
```

Zonder `--force`. Bevat de basisbranch daarna de head-commit van een PR, dan markeert GitHub die PR
als gemerged ("merged via push"). Review en discussie blijven bij die PR staan.

- **Blijft een PR na de push toch open?** Sluit hem dan zelf:
  `gh pr close <n> --comment "Opgenomen in #<verzamel-PR> (verzamel-PR <letter>)."`
- **GitHub kan bij een gemergde PR de head-branch zelf verwijderen** (`delete_branch_on_merge`).
  Een PR die die branch als basis had, zet hij dan op de basis eronder. Lees daarom de basis altijd
  opnieuw voordat je met een PR verdergaat: `gh pr view <n> --json baseRefName`.

## Stap 0: voorbereiden

```bash
git fetch origin
git worktree add --detach ../verzamel-wt origin/main
cd ../verzamel-wt
```

Controleer elke tip tegen de tabel:

```bash
while read -r branch sha; do
  echo "$branch $( [ "$(git rev-parse --short=12 "origin/$branch")" = "$sha" ] && echo ok || echo AFWIJKEND )"
done <<'EOF'
feature/1474-basismeetgegevens b08905a6a417
feature/1483-stelseldocument-meetbaar 628db9bf6439
feature/1488-publicatie-meetbaar cce5190b9ea8
feature/1489-wissen-meetbaar 67d71f91d5e8
feature/1492-logboek-meetbaar 04438148ac22
feature/meetgegevens-integratie f4e3fba0945f
feature/1477-dashboards-meldingen 833d20790535
feature/1477-beheer-in-demo 2c0ee387b826
feature/1473-beheerpoort-scrape fdf778063aaf
feature/1473-extra-token 29e8537487ca
feature/1477-beheer-op-zad 7cad4735a6eb
feature/1483-beheerconsole ba46e1d879d6
feature/1483-stelseloverzicht 5c81a2c2039b
feature/1483-beheerconsole-zad af7ec6879bba
chore/beheerconsole-node-pin 6c9242893159
feature/beheerconsole-openapi-basisadres 7cafcf6a18ef
feature/1477-meldingen-console d2d64dedc474
feature/stelselregister-openapi-basisadres 0fbbe13c9ea0
chore/ci-suites-demo-environment 4b0d990e222d
chore/ghcr-anoniem-ophalen 29638b2bbbce
EOF
```

**Wijkt een tip af?** Controleer met `git merge-base --is-ancestor origin/<branch> origin/<top>` of
de bovenste branch van die stapel de nieuwe tip nog bevat. Meld het hoe dan ook aan de gebruiker
voordat je verdergaat.

Controleer ook dat alle 19 PR's nog open en draft zijn.

## Stap A: verzamel-PR A (#494)

### A1. Opnemen

Alle drie zijn fast-forwards:

```bash
TOP=$(git rev-parse origin/feature/1477-beheer-in-demo)                 # tip van #511
git push origin "$TOP:refs/heads/feature/1477-dashboards-meldingen"     # #511 gaat op in #510
git push origin "$TOP:refs/heads/feature/meetgegevens-integratie"       # #510 gaat op in de integratiebranch
git push origin "$TOP:refs/heads/feature/1474-basismeetgegevens"        # #498, #499, #500 en #501 gaan op in #494
git fetch origin
```

Controleer dat #511, #510, #498, #499, #500 en #501 op merged staan. Staat er een niet op merged,
sluit die dan met een verwijzing.

### A2. `main` inmergen

```bash
git switch -c verzamel-a origin/feature/1474-basismeetgegevens
git merge origin/main
```

Bij de proef van 2026-12-04 gaven deze bestanden een conflict. Neem steeds beide kanten mee:

| Bestand | Deze branch | `main` | Oplossing |
|---|---|---|---|
| `demo/up.sh` | `prometheus grafana` in `SERVICES` | `proeftuin` werd `portaal` (#492) | `… stelselregister portaal demo-proxy prometheus grafana)` |
| `services/berichtenmagazijn/src/main/resources/application.properties` | `quarkus.datasource.metrics.enabled=true` | `…additional-jdbc-properties.logServerErrorDetail=false` (#465) | allebei, elk met zijn eigen commentaar |
| `.github/scripts/wijzigingsfilter.sh` | `^demo/beheer/` in `DEMO_BUITEN_UITROLPOORT` | dubbele quotes en `$LOKALE_OVERLAYS` | de vorm van `main`, met `^demo/beheer/` erbij |
| `.github/scripts/test-wijzigingsfilter.sh` | toetsen voor `beheer/` en `demo/beheer/` | nieuwe toetsen | beide sets |
| `.github/workflows/ci-scripts.yml` | `VERWACHTE_ASSERTIES` | `VERWACHTE_ASSERTIES` | geen van beide getallen klopt: draai de suite en zet het aantal dat hij meldt |
| `CLAUDE.md`, `docs/demo-runbook.md`, `docs/operator-handleiding-uitvraag.md` | toevoegingen over beheer | toevoegingen van `main` | beide |

Let ook op deze wijzigingen in `main`. Ze geven geen tekstconflict, maar moeten na de merge kloppen:

- **#492:** de demo toont de Berichtenbox van het MOZa-portaal (`portaal`) in plaats van de
  proeftuin. `up.sh` herstart alleen nog de demo-proxy. Controleer dat wat deze branch toevoegt in
  `compose.yaml`, `compose.podman*.yaml`, `demo/up.sh` en runbook §9b niet meer naar `proeftuin`
  verwijst.
- **#508:** magazijn, uitvraag en stelselregister leveren hun spec als statisch document. De scan
  staat uit, en `info-title` en `info-version` zijn vervallen. Zet die niet terug.
- **#507:** elke dienst noemt zijn spec in `fbs.openapi.spec`. Laat dat staan.

### A3. Toetsen

Hiervoor is Docker of podman nodig:

```bash
./mvnw clean verify -pl libraries/fbs-common,services/berichtenmagazijn,services/berichtenuitvraag,services/stelselregister,demo/demo-console -am
```

Draai alle scriptsuites die `ci-scripts.yml` draait, en zet `VERWACHTE_ASSERTIES` op de gemeten
aantallen. Gebruik de `find` uit de `ci-scripts.yml` van deze branch. Voor de huidige vorm:

```bash
{ find .github/scripts demo/lib charts -name 'test-*.sh'; find demo -maxdepth 1 -name 'test-*.sh'; } | sort | while read -r t; do
  printf '%-55s %s\n' "$t" "$(bash "$t" 2>&1 | sed -n 's/^ASSERTIES=//p' | tail -1)"
done
```

`test-beheer-meldingen.sh` draait promtool in een container: podman als `CONTAINER_HOST` gezet is,
anders docker. Kan een suite lokaal niet draaien, meld dat dan in plaats van hem over te slaan.

Draai shellcheck op de geraakte scripts: `shellcheck -x -S warning demo/up.sh demo/podman-prepare.sh`.

Haal daarna de demo-stack er één keer overheen:

- Bouw de zes images volgens §2 van `docs/demo-runbook.md`. Op Apple Silicon met
  `-Dquarkus.jib.platforms=linux/arm64`.
- Start met `demo/up.sh` en draai `demo/smoke.sh`.
- Controleer `curl -sf http://127.0.0.1:3095/api/health` en `curl -sf http://127.0.0.1:9095/-/ready`.
- Breek de stack af met `demo/up.sh down`.

### A4. Pushen

```bash
git push origin HEAD:feature/1474-basismeetgegevens
```

Dit is een gewone push en een fast-forward.

### A5. Titel en body van #494

Titel: `feat(beheer): meetgegevens, dashboards en meldingsregels, met Prometheus en Grafana in de demo`

Body: zie "Opbouw van de body van een verzamel-PR" onderaan.

### A6. Dit plan vastleggen

Zet dit bestand als `docs/plans/2026-12-04-verzamel-prs-beheer.md` op `feature/1474-basismeetgegevens`,
met `**Status:** Uitgevoerd` en een korte paragraaf "Afwijkingen" als je ergens van het plan bent
afgeweken.

## Stap B: verzamel-PR B (#495)

Deze stap staat los van A en C.

### B1. Opnemen

```bash
git fetch origin
# #515 gaat op in #497 (fast-forward)
git push origin "$(git rev-parse origin/feature/1477-meldingen-console):refs/heads/feature/1483-beheerconsole-zad"
git fetch origin

git switch -c verzamel-b origin/feature/1483-beheerconsole-zad
git merge --no-edit origin/chore/beheerconsole-node-pin      # #502; de proef gaf geen conflict
./mvnw clean verify -pl services/beheerconsole -am
git push origin HEAD:feature/1483-beheerconsole-zad           # #502 gaat op in #497
git push origin HEAD:feature/1483-stelseloverzicht            # #497 gaat op in #496 (fast-forward)

git merge origin/feature/beheerconsole-openapi-basisadres    # #506
```

Het conflict van #506 zit in `services/beheerconsole/src/main/resources/openapi/beheerconsole-api.yaml`.
#515 voegt de meldingen toe, #506 het pad `/openapi.json`. Neem beide paden mee, met hun tags en
componenten. Controleer daarna:

- dat `/api/v1/openapi.json` naast de SPA-routing van Quinoa blijft werken
  (`quarkus.quinoa.ignored-path-prefixes` dekt `/api`);
- dat `API_PADEN` in `SecurityHeadersRegistratie` van de console klopt;
- dat de Bruno-collectie `bruno/beheerconsole/` beide onderdelen heeft.

```bash
./mvnw clean verify -pl services/beheerconsole -am
npm ci --prefix tools/adr-lint && npm run lint:beheerconsole --prefix tools/adr-lint
git push origin HEAD:feature/1483-stelseloverzicht            # #506 gaat op in #496
git push origin HEAD:feature/1483-beheerconsole               # #496 gaat op in #495 (fast-forward)
```

Controleer dat #515, #502, #497, #506 en #496 op merged staan.

### B2. `main` inmergen

```bash
git merge origin/main
```

Conflicten bij de proef:

| Bestand | Deze branch | `main` | Oplossing |
|---|---|---|---|
| `.github/workflows/cleanup-preview.yml` | `fbs-beheerconsole` in de lijst met eigen images | commentaar over `portaal` (MinBZK/moza-portaal) in plaats van `proeftuin` | het commentaar van `main`, met `fbs-beheerconsole` in de lijst |
| `.github/scripts/test-preview-comment.sh` | `deploy-preview-beheerconsole` in de lus over jobs | de lus loopt over `job:stap`-paren; de uitvraag gebruikt stap `oordeel` (#493) | de vorm van `main`, plus `deploy-preview-beheerconsole:deploy`. Die job heeft in `deploy.yml` een stap `id: deploy` |
| `.github/workflows/ci-scripts.yml` | `VERWACHTE_ASSERTIES` | idem | meten, zoals in A3 |
| `CLAUDE.md`, `docs/operations/zad-gitops.md` | console op ZAD (`fb-m6c`, `MELDINGEN_TOKEN`) | toevoegingen van `main` | beide |

Na de merge, zonder tekstconflict:

- Controleer of de jobs van de beheerconsole in `deploy.yml` (uit #497) passen bij hoe `main` de
  preview-comment en de uitrol-poort nu opbouwt (#493).
- De matrix van `cleanup-preview.yml` en de `zad`-matrix van `preview-resten.yml` moeten gelijk
  blijven; `test-preview-resten.sh` eist dat.
- `main` heeft Quarkus 3.40.2 (#525); de console bouwt daar nu ook tegen.

### B3. Toetsen

```bash
./mvnw clean verify -pl services/beheerconsole -am    # geen Docker nodig; Quinoa installeert Node
npm run lint --prefix tools/adr-lint
```

Draai daarnaast de scriptsuites, zoals in A3, en in elk geval `test-preview-comment.sh`,
`test-uitrol-poort.sh`, `test-preview-resten.sh`, `test-preview-klaarzetten.sh`,
`test-node-klaarzetten.sh`, `test-wijzigingsfilter.sh` en `demo/environment/lib/test-gezondheidscontrole.sh`.
Heb je `actionlint`, draai die dan op de gewijzigde workflows.

### B4. Pushen, titel en body

```bash
git push origin HEAD:feature/1483-beheerconsole
```

Titel: `feat(beheerconsole): beheerconsole met stelseloverzicht en meldingen, ook op ZAD`

## Stap C: verzamel-PR C (#509), op A

Doe deze stap pas na stap A.

```bash
git fetch origin
gh api -X PATCH repos/MinBZK/moza-poc-fbs-berichtenbox/pulls/509 -f base=feature/1474-basismeetgegevens

# #513 gaat op in #509 (fast-forward)
git push origin "$(git rev-parse origin/feature/1473-extra-token):refs/heads/feature/1473-beheerpoort-scrape"

# #514 op #509 zetten en inmergen
gh api -X PATCH repos/MinBZK/moza-poc-fbs-berichtenbox/pulls/514 -f base=feature/1473-beheerpoort-scrape
git fetch origin
git switch -c verzamel-c origin/feature/1473-beheerpoort-scrape
git merge origin/feature/1477-beheer-op-zad
```

Conflicten bij de proef: `.github/workflows/ci-scripts.yml` (meten), `CLAUDE.md` en
`docs/operator-handleiding.md`. #513 beschrijft daar het tweede token, #514 de inrichting van
`fb-bva`. Neem beide mee.

Merge daarna A, die nu ook `main` bevat:

```bash
git merge origin/feature/1474-basismeetgegevens
```

Verwachte conflicten zitten in de bestanden die C zelf raakt: `CLAUDE.md`,
`docs/operator-handleiding-uitvraag.md`, `application.properties` van het magazijn en `ci-scripts.yml`.
Neem alles mee: de tokenconfiguratie van C en wat A en `main` toevoegden.

Toetsen:

```bash
./mvnw clean verify -pl libraries/fbs-common,services/berichtenmagazijn,services/berichtenuitvraag,services/stelselregister -am
bash .github/scripts/test-meetgegevens-scraper.sh
bash .github/scripts/test-beheer-meldingen.sh
bash .github/scripts/test-uitrol-poort.sh
shellcheck -x -S warning demo/environment/zad-beheer/inrichten.sh .github/scripts/meetgegevens-scraper.sh
```

CI lint `demo/environment/**` niet, daarom draai je shellcheck daar zelf. Draai verder de overige
suites, zoals in A3.

```bash
git push origin HEAD:feature/1473-beheerpoort-scrape
```

Controleer dat #513 en #514 op merged staan. `gh pr diff 509 --name-only` hoort nu alleen de bestanden
van #509, #513 en #514 te tonen.

Titel: `feat(beheer): beheer op ZAD, met het token op de beheerpoort en een eigen Prometheus, Grafana en Alertmanager`

## Stap D: de losse PR's

- **#504:** niets te doen; geen conflict met `main`.
- **#505:** merge `main` in `chore/ghcr-anoniem-ophalen`. Er zijn conflicten in
  `images-gepubliceerd.sh`, `test-images-gepubliceerd.sh` en `ci-scripts.yml`. Sinds #478 controleert
  `main` met dat script ook de vorm van een image: een index zonder `linux/arm64` wordt geweigerd,
  voor de demo op een Mac. Houd beide controles werkend, de anonieme van #505 en de vormcontrole van
  `main`, en draai `bash .github/scripts/test-images-gepubliceerd.sh`.
- **#503:** merge `main` in `feature/stelselregister-openapi-basisadres`. Er zijn conflicten in
  `CLAUDE.md` en `application.properties` van het stelselregister. Sinds #508 levert het
  stelselregister de geschreven spec als statisch document, en sinds #507 noemt het
  `fbs.openapi.spec`. Laat `/api/v1/openapi.json` hetzelfde document leveren als `/openapi.json`,
  zoals magazijn en uitvraag dat op `main` doen. Draai daarna
  `./mvnw clean verify -pl services/stelselregister -am`, met `GepubliceerdeSpecTest`.

Push beide gewoon naar hun eigen branch.

## Stap E: controleren en melden

- Van de beheerreeks staan alleen #494, #495, #509, #503, #504 en #505 nog open, allemaal op draft
  en zonder reviewers (`gh pr view <n> --json isDraft,reviewRequests`).
- Geen open PR heeft een opgenomen branch als basis:
  `gh pr list --state open --json number,baseRefName`. De bases zijn `main`, of voor #509
  `feature/1474-basismeetgegevens`.
- Controleer de CI van #494, #495 en #509 met `gh pr checks <n>`. Draft-PR's krijgen geen
  ZAD-preview; dat hoort zo.
- Verwijder geen branches. Ze zitten volledig in de verzamel-PR's; de reviewer beslist later.
- Meld aan de gebruiker:
  - welke PR's gemerged of gesloten zijn;
  - de drie verzamel-PR's;
  - hoe je elk conflict hebt opgelost;
  - de testuitkomsten;
  - wat open blijft.

## Later: na de merge van A naar `main`

A wordt via de merge queue gesquasht, en GitHub zet C dan op `main`. Omdat C de losse commits van A
bevat, krijgt C conflicten op plekken waar `main` gelijk is aan de oude tip van A. Werk C dan zo bij:

1. Merge `origin/main` in C.
2. Bij conflicten waar `main` alleen de oude stand van A bevat, neem je de versie van C.
3. Controleer met `gh pr diff 509 --name-only` dat alleen de bestanden van C overblijven.

Mist C de laatste tip van A, merge die dan eerst.

## Opbouw van de body van een verzamel-PR

Gebruik de bodies van de opgenomen PR's als bron (`gh pr view <n> --json body -q .body`), maar
controleer ze tegen de code. Ze zijn niet allemaal meer actueel. Zo noemt #515 nog
`POST /api/v1/meldingen`, terwijl de webhook nu `POST /q/meldingen` op beheerpoort 28093 is.

```markdown
## Wat erin zit

| PR | Wat |
|---|---|
| #… | één regel per opgenomen PR, met link |

## Zo test je het

Per issue: wat je opstart, wat je doet, wat je hoort te zien.

## Getoetst

Wat je in stap A3/B3/C hebt gedraaid, met uitkomst.

## Afhankelijkheden en volgorde

## Open punten

Refs MinBZK/MijnOverheidZakelijk#…
```

Wat er per verzamel-PR onder "Zo test je het" hoort:

- **A:**
  - Bouw de images en start `demo/up.sh`.
  - Open Grafana op <http://localhost:3095> en Prometheus op <http://localhost:9095/alerts>.
    `/targets` laat zien dat de beheerpoorten gelezen worden; ze zijn niet naar de host
    gepubliceerd.
  - Speel de storingsknoppen uit runbook §9b, met per knop het paneel en de melding.
  - Laat per issue zien welk paneel of welke regel het aantoont: #1474, #1483 (stelseldocument),
    #1488, #1489, #1492, #1477, #1478.
- **B:**
  - Start de console naast de demo:
    `STELSELDOCUMENT_OMGEVING=demo STELSELDOCUMENT_ROOT_PEM="$(cat demo/environment/stelselregister/pki/out/root.pem)" ./mvnw compile quarkus:dev -pl services/beheerconsole -am`.
  - `/stelsel` hoort "geldig" te tonen.
  - `/meldingen` vul je met `bruno/beheerconsole/meldingen/`. Lokaal is er geen Alertmanager.
  - Wat alleen op ZAD te zien is (`fb-m6c`), toets je na de merge.
- **C:**
  - Lokaal: start `METRICS_AUTH_TOKEN=a BEHEERPOORT_EXTRA_TOKEN=b ./mvnw compile quarkus:dev -pl services/stelselregister -am`.
  - `curl -i localhost:28094/q/metrics` geeft 401.
  - Met `-H 'Authorization: Bearer a'` of `Bearer b` volgt een 200.
  - De scraper en `fb-bva` zijn pas na de merge op ZAD te zien. De controles staan in
    `demo/environment/zad-beheer/README.md`.

## Open punten voor de reviewer

- **De beheerconsole volgt het patroon van #507 en #508 nog niet.** Hij noemt geen
  `fbs.openapi.spec` (een 405 zonder `Allow`) en laat SmallRye de spec scannen in plaats van het
  geschreven document te leveren. Dat valt buiten dit plan. Neem het in B mee of in een
  vervolg-PR; dat beslist de reviewer.
- **#514 werkt op ZAD pas met data** als A en C op `main` staan: de beheerpoort en het extra token.
  Meldingen in de console komen pas binnen als ook B op `main` staat.

## Afwijkingen

Bij de uitvoering op 2026-12-04:

- **Worktrees** onder `.claude/worktrees/` (`verzamel`, `verzamel-b`) in plaats van `../verzamel-wt`:
  de sessie mag alleen daar schrijven.
- **`delete_branch_on_merge` staat aan.** GitHub verwijderde de head-branches van elke PR die door
  een push op merged kwam (#511, #510, #498–#501 en #515, #502, #497, #506, #496). #514 stond daarna
  op `feature/meetgegevens-integratie`; stap C zet zijn basis toch opnieuw.
- **Maven met `-Dquarkus.http.test-port=0`**, zodat een draaiende stack van een andere sessie de
  testpoort niet bezet. Verder zoals beschreven, met `clean`.
- **Gemeten `VERWACHTE_ASSERTIES`:** in A `test-wijzigingsfilter.sh` 124; in B
  `test-preview-comment.sh` 137 en `test-uitrol-poort.sh` 106.
- **B, #506 tegen #515:** de responses `406` en `500` stonden in het conflictblok na het
  gedeelde stuk; `/meldingen` kreeg ze weer, zodat beide paden hun volledige responses houden.
- **C:** het eerste conflict in `docs/operator-handleiding.md` was geen keuze tussen twee teksten:
  #509 vulde de sectie "Meetgegevens" aan en #514 zette er "Meldingen" achter. Beide staan er, in die
  volgorde.
- **D, #505:** `manifest()` van `main` geeft het manifest op stdout en draait dus in een subshell;
  de foutmelding van de laatste poging, waarop de anonieme controle "privé" van "niet bereikt"
  onderscheidt, gaat daarom naar een bestand in een werkmap die ook de lege docker-configuratie
  bevat. Een anoniem opgehaald image krijgt ook de vormcontrole. `test-images-gepubliceerd.sh`
  meet 70; drie mutaties (melding niet bewaard, privé niet herkend, vorm niet getoetst) vallen op.
- **D, #503:** naast de merge één testcorrectie. `SpecificatieResourceTest` verwachtte paden met
  `/api/v1` erin, zoals het gescande skelet ze gaf; de geschreven spec noemt ze zonder, met
  `/api/v1` in `servers`. De test toetst dat nu zoals die van het magazijn.
