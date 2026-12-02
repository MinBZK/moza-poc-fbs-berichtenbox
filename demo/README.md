# Demonstratiecode

Alles onder `demo/` bestaat om het Federatief Berichtenstelsel te kúnnen tonen. **Het draait nooit
in productie.** Het stelsel zelf staat onder `services/` (deployables) en `libraries/` (gedeelde
bibliotheken); wie wil weten wat het stelsel is, hoeft deze map niet te lezen.

Andersom geldt het niet: niet alle demo-hulpmiddelen staan hier. De stub-mappings (`../wiremock/`),
de storingsinjectie (`../toxiproxy/`), de Bruno-collecties (`../bruno/`) en de compose-stacks in de
repository-root horen er functioneel bij, maar staan op de plek die hun eigen gereedschap
verwacht.

| Pad | Wat |
|---|---|
| `demo-console/` | Maven-module: bedieningspaneel voor demo's — magazijnen legen, vullen, storingen aanzetten. Heeft een eigen image en draait als ZAD-component `democonsole` in de deployment `test` van `mpfm-w3h`, previews inbegrepen — zie `demo-console/README.md` |
| `demo-personas/` | Maven-module: de demo-identiteiten, als eigen dienst met één endpoint (`GET /api/demo/personas`). **Wie deze module als afhankelijkheid opneemt, zet `personadienst.endpoint=false` in zijn eigen `application.properties`** — anders beantwoordt hij dat adres óók, en dan is een verkeerd gerichte proxy niet te zien omdat beide antwoorden gelijk zijn. Bestaat apart zodat een berichtenbox de lijst kan lezen zonder bij de knoppen van het bedieningspaneel te kunnen: dat paneel staat op ZAD achter een authenticatiemuur, en die is niet per pad open te zetten. Draait als ZAD-component `demopersonas`; de demo-console leest dezelfde lijst uit deze module — zie `../docs/plans/2026-09-01-demo-personas-eigen-dienst.md` |
| `app-manager/` | Maven-module: de demo-App Manager voor rechtstreeks ophalen. Een app activeert hier volgens FSC voor Burgers 4.4.1; de persona-keuze vervangt DigiD, en het credential is gebonden aan de sleutel van de app. Draait op poort 8093; zie `../docs/plans/2026-10-27-rechtstreeks-ophalen-design.md` |
| `berichten-app/` | Maven-module: de Berichten-app in de browser. Maakt een niet-exporteerbare sleutel (WebCrypto, in IndexedDB) activeert zich bij de App Manager, en haalt parallel op bij de magazijnen uit het stelseldocument (hooguit zes tegelijk); `jose` komt in de build als vaste versie uit npm (geserveerd onder `/vendor/jose`), niet van een CDN. Draait op poort 8099, met een strikte CSP. De tests van de browsercode draaien onder Node mee met Maven |
| `magazijn-simulator/` | Maven-module: één service die zich als veel berichtenmagazijnen tegelijk voordoet, elk op pad-prefix `/magazijn/<OIN>`. Genereert uit dezelfde OpenAPI-spec als het echte magazijn — zie `../docs/plans/2026-08-21-magazijn-simulator-design.md`. Heeft ook de tweede ingang voor rechtstreeks ophalen (`/rechtstreeks/challenges`, `sessies` en de berichten van de ontvanger uit de sessie, uit `rechtstreeks-ophalen-api.yaml`): elk magazijn ondertekent met een eigen sleutel van die start, en neemt credentials aan van de App Managers onder `simulator.rechtstreeks.app-managers."<OIN>".sleutels."<kid>".{x,y,geldig-tot}` |
| `environment/` | FSC-federatieharness (peers, PKI, contract-bootstrap) én de ZAD-runbooks; `zad-demo/` bevat de eenmalige OM-stappen voor de demo-console en de verificatie erna, plus het voorbereide runbook voor de magazijn-simulator |
| `generated/` | Gegenereerde artefacten (git-ignored): het magazijnregister voor de uitvraag, de set voor de simulator en de profiel-stubs van de vier ondernemers; komt uit `genereer-magazijnen.py`. Lokaal bind-mount compose ze; voor ZAD bakt `deploy.yml` de ondernemer-stubs in het `fbs-demo-profiel`-image |
| `genereer-magazijnen.py` | Genereert uit één getal n: het register, de set van de simulator en de vier ondernemers (3, 15, 45 en 100 aangesloten organisaties) |
| `smoke.sh` | Rookproef over de demo-stack |
| `meet-fanout.sh` | Meet per ondernemer de tijd tot het eerste bericht en tot de complete lijst, uit de SSE-stroom van de uitvraag |
| `grote-bijlage.sh` | Levert een bericht met een bijlage van opgegeven grootte (tot 25 MiB) aan bij het magazijn en haalt de bijlage via de uitvraag terug, byte voor byte vergeleken. Standaard tegen de dev-modes van magazijn en uitvraag |
| `up.sh` | Demo-stack draaien op Docker of podman (`up`, `down`, `ps`, `compose …`); kiest zelf de modus. `podman-up.sh` is de vorige naam en verwijst ernaar; `podman-prepare.sh` maakt de stub-artefacten per modus en wordt door `up.sh` aangeroepen |
| `lib/podman-modus.sh` | De modus-keuze (docker, bridge, hostnet) die `up.sh` en de FSC-peer-harnessen (`environment/<peer>/deploy/local/up.sh`) delen, met zijn tests |

De demo-runbook staat in [`../docs/demo-runbook.md`](../docs/demo-runbook.md).

## De grens

Een module onder `demo/` mag afhangen van het stelsel en van elkaar; andersom niet. De
wegwerp-modules erven de productie-stack (LDV-wrapper, JAX-RS-filters, opstartcontroles) bewust
niet, en hangen dus niet aan `libraries/fbs-common`. De regels die ze met het stelsel delen —
identificatienummers, de weergave van bijlagen en foutregels zonder invoer (`Foutspoor`, `Veldpad`) —
komen uit `libraries/fbs-kern`: die module
bevat geen beans, filters of opstartcontroles, dus er valt niets ongewenst mee te erven. Zo weigert
de demo precies de nummers die het echte magazijn weigert, zonder een kopie die uit de pas kan
lopen.

`.github/scripts/demo-grens.sh` bewaakt de richting: het faalt zodra een pom van het stelsel — de
modules onder `services/` en `libraries/`, én de root-pom waar ze allemaal van erven — de naam van
een demo-module noemt: als dependency, als parent, als plugin of in een profiel. De pom's worden
daarvoor als XML gelezen en niet met een regex doorzocht, zodat een gespreid element of een
CDATA-sectie de controle niet omzeilt. Kies een demo-module dus een naam die niet met een bestaande
dependency botst. Zonder die controle is de scheiding een afspraak die alleen in review houdt, en
dan is één `<dependency>` erbij genoeg om demo-code naar productie te laten meeliften.

## Wat dit betekent voor de CI

Demo ≠ "wordt niet uitgerold". De FSC-harness levert het contract-bootstrap-image en een demo-module
kan een eigen ZAD-component hebben. `.github/scripts/wijzigingsfilter.sh` sluit daarom niet `demo/`
als geheel van bouwen en uitrollen uit, maar de delen die buiten de uitrolpoort vallen
(`DEMO_BUITEN_UITROLPOORT`) — het contract-bootstrap-image uit `environment/` en het
de demo-images (`build-demo-images`) hangen allebei aan `run` en niet aan `deploy`, dus die
worden daar niet door geraakt. Een nieuwe demo-module valt buiten de uitsluiting
en houdt zijn build: vergeten kost een overbodige build, niet een overgeslagen build.

Voor de test-scope geldt `demo/` wél als geheel: raakt een PR niets buiten deze map, dan test de
`demo`-shard alleen de modules hieronder. Behalve wanneer diezelfde PR de uitrol raakt — dan valt de
test-scope terug op alles, want een preview hoort niet uit te rollen wat in die run niet getest is.

Een PR die alleen `demo/` raakt koopt geen fuzz-ronde meer: de fuzz-doelen staan uitsluitend in
`libraries/` en `services/` (`.clusterfuzzlite/build.sh`), dus zo'n ronde kon per definitie niets
nieuws raken. Om dezelfde reden heeft `demo-console` geen JaCoCo-gate: de demo hoeft niet
productiewaardig te zijn.

`magazijn-simulator` heeft die gate wél, op dezelfde 90 % als het stelsel. Hij draagt straks het
gedrag van honderd magazijnen, en een fout erin lijkt in een demo op een fout in de keten — dan is
de demo juist misleidend in plaats van onaf.
