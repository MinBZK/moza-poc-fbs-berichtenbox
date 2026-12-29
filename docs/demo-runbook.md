# Demo-runbook — PoC Federatief Berichtenstelsel

Zo zet je de demo-stack op en speel je elk scenario. De demo draait volledig lokaal via Docker
Compose. Alle demo-bediening zit in de **wegwerp `demo-console`** (poort 8095); de bestaande services
bevatten géén demo-logica.

Ontwerp en achtergrond: `docs/plans/2026-07-21-demo-platform-design.md` (overkoepelend) en de fase-
documenten `docs/plans/2026-07-2*-demo-platform-fase-*.md`. Wil je niet demonstreren maar
ontwikkelen — tests, gates, linting, de services in dev-mode — zie [`ontwikkelen.md`](ontwikkelen.md).
Dezelfde demo op een cluster van Fundament (Helm): zie [`charts/fbs-demo/README.md`](../charts/fbs-demo/README.md).

---

## 1. Vereisten

- **Een container-engine:** Docker, of podman (Linux, of podman machine op macOS/Windows). Daarbij
  `docker compose` v2.24.4 of nieuwer; tegen podman praat die met de podman-socket, die
  `demo/up.sh` zelf zoekt.
- **`curl`, `python3`, `openssl`** en `timeout` (macOS: `brew install coreutils`, dat levert
  `gtimeout`).
- **JDK 21** (de Maven-wrapper `./mvnw` regelt de rest). Geen lokale Maven nodig.
- **Apple Silicon (arm64):** jib bouwt standaard `amd64`, want de ZAD-cluster is amd64. Voeg aan
  élk image-build-commando `-Dquarkus.jib.platforms=linux/arm64` toe, anders start de container
  niet (of traag via emulatie). Zet die flag op de commandoregel en **niet** in de POM: vanuit de
  config maak je ook de CI- en ZAD-images arm64, en die draaien dan nergens.
- **Altijd `clean`** bij Maven-builds (we wisselen van branch op een bind-mount; stale `target/`
  geeft misleidende fouten).

---

## 2. Images bouwen (jib, geen Dockerfile)

De demo draait acht eigen images (`fbs-demo/…:demo`). Bouw ze met jib, in twee stappen:

```bash
./mvnw clean package -DskipTests \
  -pl services/berichtenmagazijn,services/berichtenuitvraag,services/stelselregister,services/beheerconsole,demo/demo-console,demo/demo-personas,demo/magazijn-simulator -am \
  -Dquarkus.container-image.build=true \
  -Dquarkus.container-image.group=fbs-demo -Dquarkus.container-image.tag=demo \
  -Dquarkus.jib.platforms=linux/arm64        # alleen op Apple Silicon

# Het magazijnportaal: dezelfde module, gebouwd als het andere portaal.
./mvnw clean package -DskipTests -pl services/beheerconsole -am -Dbeheerconsole.portaal=magazijn \
  -Dquarkus.container-image.build=true \
  -Dquarkus.container-image.group=fbs-demo -Dquarkus.container-image.tag=demo \
  -Dquarkus.jib.platforms=linux/arm64        # alleen op Apple Silicon
```

De beheerconsole levert zonder `-D` het stelselportaal (`fbs-beheerconsole`), met
`-Dbeheerconsole.portaal=magazijn` het magazijnportaal (`fbs-magazijnportaal`). Na een codewijziging
in één service volstaat dat ene `-pl services/<naam>` opnieuw te bouwen (zie §8 voor wat welke
wijziging vereist); bij de beheerconsole beide builds.

---

## 3. Stub-artefacten genereren (altijd, vóór de eerste start)

`demo/up.sh` doet deze stap zelf bij elke start; met het script hoef je hier niets te doen. Alleen
wie de stack met de hand via `docker compose` start, draait hem eerst zelf.

Eén getal `n` genereert het register, de profiel-stub en n WireMock-mappings in `demo/generated/`
(git-ignored). Dezelfde env-var voedt het script én de demo-console — dus altijd samen exporteren.
De gesimuleerde magazijnen dragen de breedte van de demo, maar de stap is onvoorwaardelijk: zonder
de gegenereerde bestanden start de uitvraag niet (zie de waarschuwing in §4):

```bash
export DEMO_MAGAZIJNEN=98
python3 demo/genereer-magazijnen.py
```

Wil je n wijzigen: start opnieuw met `DEMO_MAGAZIJNEN=<n> demo/up.sh` en hercreëer de uitvraag en
de simulator (§8). Draai het script dan niet los: het schrijft containernamen in het register, en
alleen `demo/up.sh` (via `demo/podman-prepare.sh <modus>`) zet die in `hostnet` om naar 127.0.0.1. Onder de 98 weigert het script: de grootste ondernemer heeft honderd aangesloten
organisaties, waarvan twee echt, en daar valt met minder niets van te bouwen.

---

## 4. Stack starten

Op elke engine — Docker of podman — met hetzelfde script. Het kiest zelf de modus, wacht tot elke
service gezond is en onthoudt de keuze voor de vervolgcommando's:

```bash
demo/up.sh                        # starten
DEMO_HOST=10.0.0.5 demo/up.sh     # ander adres voor de magazijnen in het stelseldocument
demo/up.sh ps                     # status
demo/up.sh compose logs -f berichtenuitvraag
demo/up.sh down                   # afbreken (voeg -v toe om de volumes te wissen)
```

Dezelfde werkwijze geldt voor de FSC-peer-harnessen (`demo/environment/<peer>/deploy/local/up.sh`);
beide scripts delen de modus-keuze in `demo/lib/podman-modus.sh`. Het overzicht van alle lokale
opstellingen staat in [`ontwikkelen.md`](ontwikkelen.md#lokale-opstellingen-starten).

Alleen de infra, zonder de services — om die zelf in dev-mode te draaien met `./mvnw quarkus:dev`
(hot reload) — start je wél rechtstreeks: `docker compose up -d`. Dat is ontwikkelen, geen demo; zie
[`ontwikkelen.md`](ontwikkelen.md).

> **Start je de demo toch met de hand** (`docker compose --profile demo up -d`), draai dan eerst §3. `demo/generated/` is
> git-ignored, dus na een verse checkout bestaat het niet. Compose maakt een ontbrekend mount-pad
> zelf aan — als **directory**. `magazijnen-stubs.properties` wordt dan een map,
> `SMALLRYE_CONFIG_LOCATIONS` wijst naar een map, de uitvraag start niet, en het generatiescript
> kan dat bestand daarna ook niet meer schrijven (eerst `rm -rf demo/generated/`). Het is één
> idempotent commando; sla het niet over. Ook `demo/generated/beheerconsole.env` met de root voor het
> stelselportaal schrijft alleen `demo/up.sh`; zonder dat bestand toont het portaal het
> stelseldocument als niet getoetst.

Controleer de keten met een rookproef: aanleveren bij beide magazijnen, ophalen via de uitvraag, en een
bijlage ophalen via de demo-proxy zoals de browser dat doet:

```bash
./demo/smoke.sh
```

Meten hoe lang een ondernemer op zijn berichten wacht, per aantal aangesloten organisaties:

```bash
demo/meet-fanout.sh 3        # drie ronden per ondernemer; de tabel komt in de map die het script noemt
```

Het script leest de SSE-stroom van de uitvraag mee en zet er een tijdstempel per regel op. Het geeft
twee getallen per ondernemer: tijd tot het eerste bericht en tijd tot de lijst compleet is. De
sessiecache wordt vóór elke ronde geleegd, zodat elke ronde vanuit dezelfde toestand begint; het
script controleert bij de uitvraag dat er daarna geen sessie meer is. De uitkomsten
van de eerste meting staan in `docs/plans/2026-08-21-magazijn-simulator-design.md` onder
"Meting (stap 6)"; die zijn met een volgende meting te vergelijken.

Openen na start: <http://127.0.0.1:8097/bediening/> — de berichtenbox met het bedieningspaneel
ernaast (§5b). Het kale paneel op `:8095` is een debugadres.

Afsluiten: `demo/up.sh down` (voeg `-v` toe om de volumes te wissen: Postgres en de meetgegevens van Prometheus).

> **Geen CORS in de lokale demo.** Het portaal praat server-side met de uitvraag en stuurt geen
> `Origin` mee, en het paneel roept de uitvraag niet vanuit de browser aan. Op ZAD staat CORS als env
> op de uitvraag, voor de berichtenbox die daar nog vanuit de browser schrijft
> (`demo/environment/zad-demo/README.md` §4).

### Modi, poorten en wat het script controleert

De stack luistert standaard **alleen op `127.0.0.1`**: zonder die grens staan Redis (zonder
wachtwoord), drie PostgreSQL-instanties met demo-credentials en de WireMock-admin-API's op elke
interface van de machine — op een kantoor- of thuisnetwerk dus voor het hele subnet.

Wil je de demo aan iemand anders tonen, gebruik dan een tunnel naar de demo-proxy, bijvoorbeeld
`ssh -L 8097:127.0.0.1:8097 <host>`. Het portaal zet zijn persona-cookie met `Secure`, en een
browser bewaart dat over gewone HTTP alleen voor `localhost` en `127.0.0.1`. Op een ander adres
onthoudt de Berichtenbox dus geen persona. Wil je de diensten zelf op het netwerk zetten, gebruik dan
`DEMO_BIND=0.0.0.0`, en zet `DEMO_HOST` erbij als het stelseldocument de magazijnen op dat adres moet
noemen. De demo op `:8097` volgt daarbij niet: die luistert op `DEMO_BEDIENING_BIND` (§5b).

```bash
DEMO_BIND=0.0.0.0 DEMO_HOST=10.0.0.5 demo/up.sh
```

`DEMO_BIND` kent maar twee waarden: `127.0.0.1` (default) en `0.0.0.0`. Een specifiek adres wordt
geweigerd, omdat elke controle in `demo/up.sh` over 127.0.0.1 loopt en anders afloopt op een
timeout terwijl de stack gezond draait.

Twee beperkingen daarbij:

- **`DEMO_BIND` geldt alleen in `docker` en `bridge`.** In `hostnet` publiceert compose geen poorten en
  binden de containers zelf; die staan vast op loopback, want in een gedeelde netns is een
  wildcard-bind de hele machine — en botst hij bovendien met elke specifieke bind van een
  FSC-federatie in dezelfde netns.
- **Het bedieningspaneel (`demo-console`, poort 8095) en de demo-proxy (8097) volgen `DEMO_BIND`
  niet**, maar `DEMO_BEDIENING_BIND` (§5b), standaard loopback: het paneel heeft geen authenticatie
  en zijn `POST /api/demo/legen` doet een TRUNCATE op beide magazijn-databases.

Het script kiest de engine (onder podman zoekt het de API-socket en start het die zo nodig), kiest een compose-implementatie en
controleert dat die de gestapelde bestanden aankan, controleert dat de demo-images gebouwd
zijn, genereert de stub-artefacten en de sleutelketen van het stelselregister, en controleert na elke start dat elke container draait. Redis,
de vier Postgres-instanties, de profiel-stub, de magazijn-simulator, Toxiproxy en de services
worden daarnaast functioneel gepolld; de overige WireMock-stubs alleen op "draait".

Drie modi. Zonder podman op PATH (en zonder `DOCKER_HOST` naar een podman-socket) wordt het
`docker`. Onder podman beslissen probes op het bridge-netwerk, de naamresolutie en of podman
healthchecks vanzelf uitvoert (zonder systemd gebeurt dat niet, en blijft elke start op een
`service_healthy`-afhankelijkheid hangen):

| Modus | Wanneer | Compose-bestanden |
|---|---|---|
| `docker` | Docker-engine | `compose.yaml` |
| `bridge` | podman met een werkend bridge-netwerk: Linux rootless, of podman machine op macOS/Windows | + `compose.podman.yaml` |
| `hostnet` | podman zonder bruikbaar bridge-netwerk, bv. podman-in-een-container | + `compose.podman.yaml` + `compose.podman-hostnet.yaml` |

Heb je beide engines en wil je Docker, wijs er dan met `DOCKER_HOST` naar
(`unix:///var/run/docker.sock`). Forceren kan met `MODUS=docker`, `MODUS=bridge` of `MODUS=hostnet`. Buiten Linux wordt `hostnet` nooit
automatisch gekozen en ook geforceerd geweigerd: podman draait daar in een VM, dus de gedeelde
namespace is die van de VM en zonder gepubliceerde poorten komt er niets door naar je werkplek.
Kan een gevraagde modus hier niet werken, dan stopt het script met de oorzaak in plaats van terug
te vallen.

De modus van de laatste start staat in `demo/generated/.modus`. `down`, `ps`, `compose …` en een
tweede `up` lezen hem terug en geven dezelfde compose-bestanden mee; een opgegeven `MODUS` die
afwijkt van de vastgelegde wordt geweigerd, want die zou de draaiende stack half omzetten. Ook
`PORTAAL_IMAGE` wordt daar vastgelegd: een vervolgcommando in een nieuwe shell houdt de
Berichtenbox op die versie, een opnieuw gezette variabele wordt het nieuwe vastgelegde punt, en
`down` wist hem.

Op Fedora/RHEL met SELinux enforcing heeft elke bind-mount het label `:z` nodig; dat staat in
`compose.podman.yaml`, en een CI-job eist het voor elke mount in de gerenderde merges.

In `hostnet` delen alle containers één netwerknamespace: de zeven Toxiproxy-proxy-listeners, die in
`bridge` alleen intern bestonden, zijn dan ook op de machine zelf zichtbaar. Ze binden — net als
alle andere services in deze modus — op `127.0.0.1`, dus ze zijn niet van buiten de machine
bereikbaar. Een CI-job (`demo-stack-op-loopback`) bewaakt dat: elke listener in de gerenderde merge
moet op loopback staan, anders faalt de build.

Dat is geen detail van deze modus maar de eis die hem werkbaar maakt. In een gedeelde namespace is
een wildcard-bind (`0.0.0.0`) de hele machine — Redis zonder wachtwoord, drie PostgreSQL-instanties
met demo-credentials — en botst hij bovendien met elke specifieke bind op dezelfde poort, zoals die
van een FSC-federatie die in dezelfde namespace draait.

Botst een van die poorten met iets dat al draait, dan hangt het van de poort af hoe dat zich
uit. Een service die zelf niet kan binden stopt, en het script meldt welke container dat is mét
het log waarin de bezette poort staat — voor de vier JVM-services duurt dat wel tot de wachttijd
verstreken is, omdat ze pas tijdens het opstarten struikelen. Botst een Toxiproxy-listener, dan
stopt die container níet: Toxiproxy laadt tot de mislukte proxy en draait door. Het script
vergelijkt daarom de geladen proxies met `proxies.json` en noemt de ontbrekende bij naam. De
overlay haalt de
gepubliceerde poorten en de healthchecks met `!reset` weg; dat vereist compose v2.24.4 of nieuwer
en werkt niet met `podman-compose`. Het script rendert daarom eerst de samengestelde configuratie
en controleert dat er geen gepubliceerde poort meer in staat — een implementatie die de tag
negeert in plaats van toepast, valt daar door de mand.

Afsluiten via het script, dat dezelfde socket en dezelfde overlays gebruikt als bij de start:

```bash
demo/up.sh down
```

---

## 5. Onderdelen en poorten

| Component | Poort | Rol |
|---|---|---|
| demo-console | 8095 | Bedieningspaneel |
| berichtenuitvraag | 8086 | Ophalen/tonen/beheren van berichten |
| berichtenmagazijn-a / -b | 8090 / 8091 | Twee echte magazijnen (RVO / Belastingdienst) |
| stelselregister | 8094 | Het magazijnregister als ondertekend stelseldocument (`/api/v1/stelseldocument`); de root om het te verifiëren staat in `demo/environment/stelselregister/pki/out/root.pem` |
| magazijn-simulator | 8092 | Eén service die n gesimuleerde magazijnen bedient, elk op `/magazijn/<OIN>`; slaat echt op en kan per magazijn traag, haperend of onbereikbaar zijn |
| magazijn-a / -b (WireMock) | 8081 / 8082 | Overblijfsel-stubs; starten óók zonder `--profile demo`, maar niets bevraagt ze |
| toxiproxy | 8474 (admin) | Netwerkstoringen tussen uitvraag/magazijn en afhankelijkheden |
| profiel-service | 8089 | Profiel-stub (welke magazijnen per persona) |
| redis | 6379 | Sessiecache + ontdubbel-markers |
| aanmeld-stub / notificatie-stub | 8083 / 8084 | Downstreams van de publicatiestroom |
| postgres-a / -b | 5432 / 5433 | Databases van de echte magazijnen, inclusief hun eigen logboek |
| postgres-uitvraag | 5434 | Logboek Dataverwerkingen (LDV) van de uitvraag |
| prometheus | 9095 | Leest de beheerpoorten van uitvraag, magazijnen en stelselregister, en evalueert de alertregels uit `beheer/meldingen/` plus de hartslag `Watchdog`, die altijd afgaat |
| alertmanager | 9096 | Bundelt de meldingen die Prometheus afgeeft en stuurt ze naar het stelselportaal, zoals op ZAD. Altijd op loopback, ook met `DEMO_BIND`: de API is zonder inloggen schrijfbaar |
| grafana | 3095 | De dashboards uit `beheer/dashboards/`, zonder inloggen te bekijken (§9b) |
| beheerconsole | 8093 | Het stelselportaal, zoals op ZAD (§5c): het stelseldocument, getoetst tegen de root, en de meldingen. Beheerpoort 28093, altijd op loopback |
| magazijnportaal-a / -b | 8190 / 8191 | Het magazijnportaal naast magazijn A en B, zoals op ZAD (§5c). Beheerpoort 28190 / 28191, altijd op loopback |
| keycloak | 8180 | Waar de drie beheerportalen inloggen (§5c), realm `fbs-demo` uit `demo/keycloak/`. Beheer op <http://localhost:8180/admin/> met `admin`/`admin`. Altijd op loopback, ook met `DEMO_BIND` |

De uitvraag loopt in de demo door Toxiproxy voor redis, profiel, de twee echte magazijnen en zijn
logboek (`logboek`, :15434 naar postgres-uitvraag); de magazijn-downstreams (aanmeld, notificatie)
lopen óók door Toxiproxy zodat ze per knop uit kunnen.

---

## 5b. Berichtenbox van het portaal

**Eén adres voor de hele demo: <http://127.0.0.1:8097/bediening/>.** Daar staat de Berichtenbox van
het MOZa-portaal met de bediening ernaast; "Bediening verbergen" geeft de Berichtenbox de volle
breedte voor het moment waarop je laat zien wat de ondernemer ziet. Kies in het portaal een persona
die op de keten is aangesloten: een "Aangesloten onderneming" (kolom *In het portaal* in §6).

Dat adres is een kleine nginx (`demo-proxy`) die alles achter één origin zet: `/` naar het portaal,
`/bediening/` en `/api/demo/` naar de demo-console, `/api/demo/personas` naar de personadienst
(die lijst hoort bij een eigen component, zodat een berichtenbox hem kan lezen zonder bij de
knoppen van het paneel te kunnen). Zonder die gedeelde origin kan het paneel de Berichtenbox niet
laten verversen. Naar de uitvraag gaat geen route: het portaal praat er zelf mee, via zijn eigen
`/api/keten`.

Geen Node of npm nodig. Het image staat op digest gepind in `compose.yaml`; een andere versie (een
bevroren versie voor een gebruikersonderzoek, of nog niet gemergd werk van moza-portaal) zet je met
`PORTAAL_IMAGE`:

```bash
# Via demo/up.sh: die neemt de overlay vanzelf mee zodra de variabele staat.
PORTAAL_IMAGE=ghcr.io/minbzk/moza-portaal:pr-302-5830f5e demo/up.sh

# Alleen het portaal wisselen terwijl de stack al draait. In docker en bridge zoekt de demo-proxy
# de containernaam van het portaal één keer op; na een nieuwe container moet hij opnieuw starten.
PORTAAL_IMAGE=ghcr.io/minbzk/moza-portaal:pr-302-5830f5e demo/up.sh compose up -d portaal
demo/up.sh compose restart demo-proxy
```

Elke PR op moza-portaal heeft een image `ghcr.io/minbzk/moza-portaal:pr-<n>-<sha>`. De nieuwste tag
van een PR vind je met:

```bash
gh api /orgs/MinBZK/packages/container/moza-portaal/versions \
  --jq '[.[] | select((.metadata.container.tags // []) | any(startswith("pr-302-")))]
        | sort_by(.updated_at) | reverse | .[0].metadata.container.tags[]'
```

### Op ZAD een andere Berichtenbox draaien

Op ZAD draait het portaal als component `portaal` in het project van de magazijnen, met dezelfde
pin uit `compose.yaml`. `PORTAAL_IMAGE` bestaat daar als **repo-variabele**. Zetten, de deploy
opnieuw draaien, en de demo hangt aan die versie — zonder de pin te wijzigen en zonder commit:

```bash
gh variable set PORTAAL_IMAGE --body ghcr.io/minbzk/moza-portaal:pr-302-5830f5e
gh workflow run deploy.yml --ref main     # of: gh run rerun <id> op de PR-run van een preview
gh variable delete PORTAAL_IMAGE          # terug naar de pin
```

De variabele geldt voor **`test` én elke preview**: hij zit in de `meta`-job die alle drie de
projecten voedt. Een uitrol die hem gebruikt, zet er een `notice` over bovenaan de run, zodat een
demo die zich anders gedraagt dan de repo pint terug te vinden is. `.github/scripts/portaal-image.sh`
weigert een waarde zonder digest, tenzij de tag een commit-tag is (`main-<sha7>`, `pr-<n>-<sha7>`):
een tag als `main` of `pr-302` verschuift met elke bouw, en dan rolt er op ZAD niets uit. Een
typfout in een digest hangt zo evenmin een component in ImagePullBackOff.

**Alleen voor één preview.** Om een PR van het portaal aan een PR van ons te koppelen, zet je
dezelfde variabele op de GitHub-environment van die preview. Die wint daar van de repo-variabele en
de pin, en `test` en de andere previews merken er niets van:

```bash
gh variable set PORTAAL_IMAGE --env pr-336 --body ghcr.io/minbzk/moza-portaal:pr-303-0d147c4
gh run rerun <run-id> --job <job-id>    # alleen `deploy-preview-magazijnen` van de laatste run
gh variable delete PORTAAL_IMAGE --env pr-336
```

Alleen die ene job opnieuw draaien volstaat: hij leest de variabele opnieuw en hergebruikt de rest
van de run, terwijl een volledige rerun alle images opnieuw bouwt en alle drie de projecten
uitrolt. De job-id vind je met `gh run view <run-id> --json jobs`.

De environment `pr-<n>` bestaat vanaf de eerste uitrol van de PR en verdwijnt bij het opruimen van
de preview, en de variabele met hem. Een nieuwe push aan de kant van het portaal levert een nieuwe
tag op; die zet je opnieuw, want de variabele volgt hun PR niet vanzelf. Hun `pr-*`-images
verdwijnen bovendien uit ghcr zodra hun PR sluit.

Wil je een draaiend component *nu* verzetten zonder een deploy af te wachten, dan kan dat met
`zadctl deployment update-image` — maar de eerstvolgende uitrol zet het terug naar wat de variabele
of de pin zegt. Voor iets dat langer dan een demonstratie moet blijven staan, is de variabele de
route.

**Van buiten de machine of van buiten een dev-container.** Standaard bindt alles op loopback, want
via dit adres is `/api/demo/legen` een TRUNCATE op beide magazijn-databases. Wil je erbij vanaf een
ander adres, zet dat dan bewust:

```bash
DEMO_BEDIENING_BIND=0.0.0.0 demo/up.sh
```

Daarmee is het paneel bereikbaar, maar de Berichtenbox niet bruikbaar: het portaal zet zijn
persona-cookie met `Secure`, en een browser bewaart zo'n cookie over gewone HTTP alleen voor
`localhost` en `127.0.0.1`. Op een ander adres onthoudt het portaal de gekozen persona dus niet.
Gebruik daarom een tunnel naar `127.0.0.1:8097`, zoals `ssh -L 8097:127.0.0.1:8097 <host>`. Draait
de demo in een dev-container met een eigen netwerk-namespace, dan forward je de poort vanuit die
container; een loopback-alias als `127.0.0.2` helpt niet, want loopback bestaat per namespace.

De losse adressen blijven bestaan om te debuggen: het portaal zelf op `:8096` en het kale paneel op
`:8095`. Open je het paneel daar, dan blijft het frame leeg met een verwijzing naar de proxy — het
portaal staat dan op een andere origin.

**Op ZAD is er geen proxy.** Daar draait het portaal als eigen component met een eigen hostnaam,
en wijst `BERICHTENBOX_URL` op de demo-console het frame naar zijn `/berichtenbox`. Op Fundament
zet de chart wél een demo-proxy voor portaal en paneel (`charts/fbs-demo/README.md`). Het paneel toetst
zo'n adres niet vooraf: een HEAD naar een ander component strandt op CORS, en dat is niet van
onbereikbaar te onderscheiden. Blijft het frame daar leeg, kijk dan eerst of die variabele gezet is
en of het adres los in de browser opent. Verversen blijft werken — de browser weigert de gerichte
herlaad over een origin-grens, waarna het paneel het frame opnieuw laadt.

---

## 5c. De beheerportalen

Dezelfde beheerportalen als op ZAD. Ze loggen zelf in, net als daar, bij de Keycloak op 8180:

| Portaal | Adres | Op ZAD |
|---|---|---|
| Stelselportaal | <http://localhost:8093/> | `beheerconsole` in `fb-m6c` ([`beheerconsole.md`](../demo/environment/zad-demo/beheerconsole.md)) |
| Magazijnportaal naast magazijn A | <http://localhost:8190/> | `magazijnportaala` in `mpfm-w3h` ([`magazijnportaal.md`](../demo/environment/zad-demo/magazijnportaal.md)) |
| Magazijnportaal naast magazijn B | <http://localhost:8191/> | `magazijnportaalb` in `mpfm-w3h` |

**Inloggen** gaat met `alice` (alle rollen, in alle drie de portalen) of `bob` (meekijker, in het
stelselportaal en bij magazijn A); het wachtwoord is gelijk aan de naam. De rollen heten zoals op ZAD
(`stelsel-<rol>`, `magazijn-<OIN>-<rol>`), in de realm `fbs-demo` uit
`demo/keycloak/fbs-demo-realm.json`. Een gebruiker of rol erbij: blijvend in dat bestand, en dan
`demo/up.sh` opnieuw (die maakt Keycloak opnieuw aan zodra het bestand veranderde), of voor even in de
admin-console van Keycloak (<http://localhost:8180/admin/>), maar dat is weg zodra de container
opnieuw gemaakt wordt. Gebruik `localhost` of `127.0.0.1`: Keycloak stuurt de browser naar
`localhost:8180`, en het sessiecookie van het portaal is `Secure`, wat een browser alleen op die
adressen over http aanneemt. Vanaf een andere machine (`DEMO_BIND=0.0.0.0`) lukt inloggen dus niet;
gebruik dan een tunnel naar 8093, 8190, 8191 en 8180. Elk portaal heeft een eigen sessie: inloggen op
het ene geldt niet voor het andere. `quarkus:dev` van de beheerconsole draait niet naast de stack:
die bezet 8093 en 8180 al.

**Het stelselportaal** leest het stelseldocument bij het stelselregister op 8094 en toetst het tegen
de root uit `demo/environment/stelselregister/pki/out/root.pem`; `demo/up.sh` geeft die mee via
`demo/generated/beheerconsole.env`. Onder *Magazijnen* (`/stelsel`) hoort het document als geldig te
staan, met de twee echte magazijnen en de gesimuleerde; `demo/up.sh` wacht daarop. Onder *Meldingen* staan de meldingen van de Alertmanager
op 9096, met dezelfde bundels en herhalingen als op ZAD (`demo/beheer/alertmanager.yml`). Prometheus
laadt daarvoor ook de hartslag van ZAD (`demo/environment/zad-beheer/hartslag.yml`): die komt elke
minuut binnen, en blijft hij tien minuten uit, dan meldt het portaal dat de monitoring zwijgt;
`demo/up.sh` wacht tot de eerste er is. Een storing uit het bedieningspaneel komt hier dus als
melding binnen (§9b). Na een herstart van het portaal zijn de meldingen weg tot Alertmanager ze bij
zijn volgende herhaling opnieuw stuurt (elke 5 minuten).

**De magazijnportalen** hebben de startpagina ("Beheer van het berichtenmagazijn", met van elk onderdeel de stand van nu), de wachtrij, de
aansluiting, de afhankelijkheden, het wissen, de meldingen en de handelingen. *Wachtrij* leest de publicatie-wachtrij van het eigen magazijn: zet in het bedieningspaneel
de notificatiedienst of de aanmelding uit, lever een bericht aan, en de aanmelding staat er binnen een
halve minuut bij, met de oorzaak; zet hem weer aan en hij verdwijnt. Dat werkt hier wel en op ZAD nog
niet, want daar is de verbinding met het magazijn nog niet ingericht. *Aansluiting* leest hetzelfde
stelseldocument als het stelselportaal, en toont alleen de inschrijving van het eigen magazijn;
`demo/up.sh` wacht tot beide portalen die vinden. Eronder staan de instellingen van het magazijn: hier
altijd de melding dat het met ontwikkelinstellingen draait. De demo gebruikt geen FSC en geen https, dus
*Contracten* en *Certificaten* zeggen dat er niets te lezen is. *Afhankelijkheden* leest
de Prometheus van de stack: zet in het bedieningspaneel de notificatiedienst uit en lever een bericht aan.
Binnen ongeveer een minuut staat hij er als storing, met erbij dat het eerder dit kwartier nog lukte. Zet hem
weer aan, en na de eerste geslaagde aanroep heet hij tot het kwartier om is *Wisselend bereikbaar*. Lever af en toe een nieuw bericht aan: zonder aanroepen in het laatste kwartier staat er *Niet
bekend*. *Controle op wissen* zegt in een verse stack dat er nog geen ronde was: die draait 's nachts. *Bericht aanleveren* en *Handelingen* staan
er alleen voor `alice` (beheerder en logboekinzage). Lever er een bericht aan voor de persona die in de
Berichtenbox openstaat: het verschijnt daar zoals elk ander bericht, en onder *Handelingen* staat wie het deed.

Er stuurt geen Alertmanager meldingen naartoe, net als op ZAD. Er komt dus ook
geen hartslag: na ongeveer een kwartier toont *Meldingen* daar in rood dat de monitoring zwijgt. Dat
is verwacht, ook op ZAD, en zegt niets over de meldketen van het stelselportaal. Een melding
plaats je zelf op de beheerpoort, in het webhook-formaat van Alertmanager; onder het profiel `dev`
vraagt die geen token:

```bash
curl -sS -X POST http://127.0.0.1:28190/q/meldingen -H 'Content-Type: application/json' -d '{
  "version": "4", "status": "firing", "receiver": "lokaal",
  "alerts": [{"status": "firing", "labels": {"alertname": "Proef", "severity": "warning", "omgeving": "lokaal"},
    "annotations": {"summary": "Proefmelding"}, "startsAt": "2026-12-17T10:00:00Z",
    "endsAt": "0001-01-01T00:00:00Z", "fingerprint": "0123456789abcdef"}]
}'
```

De Bruno-collectie doet hetzelfde met de omgeving `magazijnportaal-a` (`bruno/beheerconsole/`); de
omgeving `stelselportaal-demo` wijst naar het stelselportaal in de stack (8093), `lokaal` naar
`quarkus:dev` met zijn eigen Keycloak. De requests op de applicatiepoort (`ik/`, `stelsel/`,
`meldingen/1-meldingen`) vragen een token: draai eerst `ik/0-inloggen`. De webhook op de beheerpoort
vraagt onder dev geen token. Een magazijnportaal bewaart meldingen in het
geheugen: na een herstart van de container is de lijst leeg.

---

## 6. Persona's (berichtenbox → testaccount kiezen)

Bron: `demo.personas.*` in `demo/demo-personas/src/main/resources/META-INF/microprofile-config.properties`.
Het portaal kiest de ondernemer uit zijn eigen lijst, onder een eigen naam. Het vraagt de
personadienst (`GET /api/demo/personas`) alleen welke daarvan op de keten zijn aangesloten, op
KVK-nummer. De kolom *In het portaal* geeft de id in het portaal en de naam in de persona-keuze. De
tabel werk je met de hand bij; `PortaalPersonaTest` in de personadienst bewaakt dat naam en nummer
met die van het portaal overeenkomen.

| Persona | In het portaal | Identificatie | Bevraagt |
|---|---|---|---|
| Demo-onderneming 1 | `proeftuin-een`: Aangesloten onderneming 1 | KVK `90000011` | RVO |
| Demo-onderneming 2 | `proeftuin-twee`: Aangesloten onderneming 2 | KVK `90000012` | Belastingdienst |
| Demo-onderneming 3 | `proeftuin-drie`: Aangesloten onderneming 3 | KVK `90000013` | RVO en Belastingdienst |
| Garage Van Dijk B.V. | `proeftuin-garage`: Aangesloten onderneming 4 (met bijlagen) | KVK `90000014` | 15 organisaties: A, B en 13 gesimuleerde |
| Grootbedrijf B.V. | `proeftuin-veel`: Aangesloten onderneming, veel organisaties | KVK `90000001` | 45 organisaties: A, B en 43 gesimuleerde |
| Landelijk Concern N.V. | `proeftuin-concern`: Aangesloten onderneming, landelijk concern | KVK `90000003` | 100 organisaties: A, B en 98 gesimuleerde — bewust extreem |
| Demo-onderneming 4 | `proeftuin-vier`: Aangesloten onderneming, berichten in mappen | KVK `90000015` | Dezelfde 100 organisaties; de persona van de mappen-demo (zie §9) |
| J. Pietersen | — | BSN `999993653` | 3 organisaties: A, B en 1 gesimuleerde |
| Bakkerij De Vroege Vogel | — | BSN `999996666` | RVO |

De twee BSN-persona's staan wel in de personadienst, maar het portaal toont ze niet:
MOZa is de zakelijke kant en schrijft ondernemingen aan op KVK-nummer. Ze blijven bruikbaar voor wie de keten
rechtstreeks aanroept, en in het paneel (*Bericht plaatsen*, *Ontdubbeling*).

Welke magazijnen een persona bevraagt, bepaalt de profiel-stub (opt-in per afzender-OIN). Kies een
testaccount en open de Berichtenbox: het portaal start een sessie bij de uitvraag (het sessie-id
staat in een httpOnly-cookie, niet in de pagina), en omdat er voor die ontvanger nog niets in de
cache staat, volgt de ophaalronde vanzelf. Tijdens de ronde staat er "Wij halen uw berichten op bij
de organisaties." met de teller "*x* van *y* organisaties, *z* berichten gevonden". Daarna leest de
Berichtenbox alleen nog de cache, en verschijnt een nieuw bericht vanzelf via `_volgen`. De sessie
verlengt het portaal alleen bij activiteit van de gebruiker.

### Een nieuwe ophaalronde

Zolang de sessie leeft, levert verversen geen nieuwe ronde op: het portaal hergebruikt de sessie
uit zijn cookie, en de cache van die persona staat er nog. Drie wegen naar een nieuwe ronde:

- **De knop *Berichten opnieuw ophalen*.** Die staat bij een melding over de volledigheid
  ("… was niet bereikbaar toen wij uw berichten ophaalden") en bij een verlopen sessie, en doet een
  nieuwe ronde binnen dezelfde sessie. Voor de storingsscenario's is dat de snelste weg: de melding
  staat er toch.
- **Vanuit het paneel** (de Berichtenbox blijft in beeld): Info → klap de persona open →
  *Alle sessies van deze persona beëindigen*, of Scenario's → *Cache verlopen* voor alle persona's
  tegelijk. De open Berichtenbox merkt dat bij zijn volgende hartslag (binnen 20 s). Deed je de
  laatste minuut iets, dan start hij meteen een nieuwe sessie met een ronde; anders verschijnt de
  melding over een verlopen sessie, en volgt de ronde bij de volgende klik, toets of scroll.
- **Uitloggen of een andere persona kiezen.** Allebei beëindigen de sessie; bij terugkeer start het
  portaal een nieuwe, met een ronde als de cache weg is. Heeft een ander tabblad dezelfde persona
  open, dan houdt dat de cache in leven; gebruik dan de weg via het paneel.

Staat de Berichtenbox op te veel plekken tegelijk open (de uitvraag staat vijf sessies per
ontvanger toe), dan meldt hij "De berichtenbox van uw bedrijf is op te veel plekken tegelijk open." met
de raad om elders uit te loggen of een kwartier te wachten. Beëindig dan de sessies van de persona
via het paneel.

De scenario's in §9 zeggen "nieuwe ronde" waar dit nodig is.

De twee persona's met 45 en 100 organisaties laten ook zien wat er nog niet af is: een deel van die
organisaties telt als niet geleverd, terwijl er niets stuk is. Weet dat vóór je die
persona's kiest — zie
[Een beperking die tijdens een demonstratie opvalt](ontwikkelen.md#een-beperking-die-tijdens-een-demonstratie-opvalt).

---

## 7. Bedieningspaneel

Bovenaan staat een **toestandsbalk** die zichzelf elke vijf seconden bijwerkt en na elke actie:
berichten per magazijn, of de stroom loopt, welke storingen aanstaan en hoeveel stub-magazijnen
actief zijn. Het tabblad waar iets aanstaat krijgt een stip. Zo hoef je er niet naar te vragen —
en zie je meteen wanneer je na een scenario nog moet resetten.

Daaronder verschijnt de uitkomst van je laatste actie, samengevat in één regel, met de volledige
JSON uitklapbaar eronder. De knop die je indrukte houdt zelf een ✓ of ✗ vast. Destructieve knoppen
vragen om bevestiging in het paneel; de vraag noemt wat er precies gebeurt.

**Tabblad Info** — staat voorop en toont de toestand zonder dat je erom vraagt: de berichten in de
echte magazijnen, daaronder de gesimuleerde magazijnen (berichten in totaal, telling per gedrag, de
volledige lijst met berichten per magazijn uitklapbaar), de persona's met per persona of er een echt magazijn voor is (alleen die staan
in *Bericht plaatsen*), de stroom, de storingen en of elk component zelf antwoordt. Elk blok zegt wanneer het bijgewerkt is en heeft
een ↻ om het meteen te verversen; een mislukte uitlezing laat de laatste stand staan en zegt dat.
Na een refresh staat die stand er direct weer.

De persona-tabel heeft, als deze omgeving bij de sessiecache kan, een kolom *Sessies*: het aantal
lopende inlogsessies van die persona, bijgewerkt met de toestandsbalk. Het pijltje achter het
aantal klapt de sessies van die persona open: per sessie wanneer ze zonder activiteit verloopt en
wanneer uiterlijk, met de knop *Beëindigen*, en daaronder *Alle sessies van deze persona
beëindigen*. Een opengeklapte persona blijft open als de tabel ververst. Beëindigen laat de sessie
in Redis verlopen, net alsof de inactiviteit verstreken was: de berichtenbox van die sessie krijgt
bij zijn volgende verzoek 401 (een open `_volgen`-stream bij de volgende hartslag
`sessie-verlopen`) en start een nieuwe sessie — meteen als de bezoeker de afgelopen minuut iets
deed, anders na de melding dat de sessie verlopen is bij de eerstvolgende klik of toets. Was het de laatste sessie van de persona, dan ruimt
de uitvraag de gegevens op en legt dat vast in het logboek. Meestal doet de veegtaak dat binnen een
veegronde (aanleiding `verlopen`); start de berichtenbox vóór die ronde al een nieuwe sessie, dan
neemt die start het over (aanleiding `nieuwe-start`). Dat de console het einde veroorzaakte, staat
niet in het logboek. Een sessie-id of -hash staat nergens in het paneel; de knop wijst de
sessie aan met een verwijzing die de console zelf uitdeelt en die na een herstart van de console
niets meer aanwijst. Een tweede klik meldt dat er niets meer te beëindigen was.

**Tabblad Demo**
- *Herstel demo* — stopt een lopende stroom, zet alle storingen uit, legt de magazijnen leeg,
  laadt de basisvulling opnieuw en wist als laatste de sessies; in één klik terug naar de
  begintoestand. Een open berichtenbox krijgt bij zijn volgende hartslag `sessie-verlopen`, meldt
  dat, en start bij de volgende actie een nieuwe sessie en ophaalronde.
- *Berichtenbox verversen* — herlaadt het frame. Bewust een knop: verversen zet de berichtenbox
  terug op zijn beginstand, en midden in een demo bepaal je zelf wanneer dat mag.
- *Basisvulling laden* — vaste dataset via de echte aanlever-API (validatie + publicatieketen lopen mee).
  Een verse stack heeft die al: de console zet hem na het opstarten zelf in elk echt magazijn zonder
  berichten. In een gevulde omgeving zet deze knop alles dubbel.
- *Magazijnen legen* — TRUNCATE op beide echte magazijn-databases, en daarna de sessies wissen,
  anders tonen open berichtenboxen nog de oude berichten. Twee keer vullen zonder legen geeft
  dubbele berichten.
- *Random berichten opvoeren* — N random berichten; tegelijk scenario 5.
- *Bericht plaatsen* — N berichten voor de persona die je in de keuzelijst aanwijst, zodat je
  niet hoeft af te wachten of de willekeur ze bij de ondernemer op het scherm legt. Welk van
  de magazijnen waar die persona berichten van ontvangt het wordt, blijft toeval. De lijst
  toont alleen persona's mét magazijn: voor de andere weigert het magazijn de aanlevering.
- *Stroom* — levert elke *n* seconden (1–3600) automatisch één gegenereerd bericht aan, tot een
  handmatige stop of tot de ingebouwde grens (500 berichten of 60 minuten, wat het eerst komt). Een
  tweede start vervangt de lopende stroom in plaats van te stapelen.

**Tabblad Storingen** — *Alles normaal* bovenaan, daaronder de twee echte magazijnen (traag ~6 s of
uit) en de omliggende diensten (Redis, profielservice, notificatie, uitvraag/aanmeld, en lokaal het logboek van de uitvraag). Knoppen voor
een proxy die deze omgeving niet heeft, staan er niet: op ZAD krijgen de magazijnen hun gedrag uit
de simulator.

**Tabblad Scenario's** — *Cache verlopen* (wist de hele sessiecache: de inlogsessies, de berichtgegevens en de berichthashes, zonder regel in het logboek. De melding noemt hoeveel lopende sessies en hoeveel keys er gewist zijn; dat laatste getal hangt niet aan het aantal sessies, want alle sessies van een ontvanger staan in één sleutel. Selectief beëindigen, mét logboek, gaat via Info. Een open `_volgen`-stream krijgt
bij de eerstvolgende hartslag `sessie-verlopen`; elk gewoon verzoek krijgt 401. De berichtenbox start bij de volgende actie een nieuwe sessie en haalt opnieuw op; een losse `GET /berichten` geeft 401 tot je een nieuwe sessie start), *Ongeldig bericht aanbieden* (scenario 8), *Ontdubbeling* (kies de
persona die in de berichtenbox open staat; zonder lopende sessie verschijnt er niets) en *Veel magazijnen* (zet magazijnen
`k+1..n` op 503; *Alle magazijnen aan* zet alles terug).

### Hetzelfde paneel op ZAD

De console draait ook als component `democonsole` in de deployment `test` van het magazijnen-project
`mpfm-w3h`, en in elke preview daarvan. Adres:
`https://democonsole-test-mpfm-w3h.rig.prd1.gn2.quattro.rijksapps.nl`, inloggen met je rijksaccount.
Een aanvraag zonder sessie krijgt HTTP 403 met de inlogpagina terug; dat is de authorization-wall,
niet een kapot component.

Elke uitrol van die deployment logt je daar uit: het geheim waarmee de muur zijn sessies ondertekent
wordt bij iedere rendering opnieuw gegenereerd, dus alle lopende sessies vervallen zodra de pod
herstart (upstream bekend als [RIG-Cluster#153](https://github.com/RijksICTGilde/RIG-Cluster/issues/153),
punt B). Het paneel merkt dat zelf en stuurt je langs de aanmelding terug naar de pagina waar je was;
ben je bij de SSO nog ingelogd — het gewone geval — dan zie je hooguit een korte onderbreking. Blijft
het paneel wél melden dat je uitgelogd bent, ververs dan zelf: dat is de demping die voorkomt dat een
weigerende muur je heen en weer stuurt.

De magazijnen hoef je daar niet als eerste handeling te vullen, ook niet op een verse preview. De
console zet na het opstarten de basisvulling in elk van de twee echte magazijnen waar nog geen bericht
staat, en wacht daarvoor tot het magazijn en de profielservice antwoorden; wat hij deed staat in zijn
log onder `Opstartvulling`, en `demo/demo-console/README.md` legt de regels uit. Een magazijn dat hij
eenmaal beoordeeld heeft, bekijkt hij tot de volgende herstart niet opnieuw.

Voor de gesimuleerde magazijnen doet de simulator hetzelfde: hij zet bij het
opstarten zelf post klaar in elk magazijn dat er geen heeft, voor de ondernemers uit zijn
gegenereerde configuratie. Dat geldt ook voor een verse preview en voor een deployment waarvan de
database opnieuw is aangemaakt. Magazijnen die al post hebben blijven ongemoeid — ook wat je zelf met
de vul-knop neerzette. Wie tijdens een demo bewust leegt en daarna een herstart krijgt, ziet de post
dus terug.

Dat werkt alleen als het geüploade configuratiebestand de `magazijnsimulator.opstartvulling.*`-regels
draagt; §2 van `demo/environment/zad-demo/magazijn-simulator.md` zegt hoe je dat controleert en
bijwerkt. Ontbreken ze, dan blijven de gesimuleerde magazijnen leeg en zegt de simulator dat bij elke
start met een `WARN` — het beeld is dan hetzelfde als vroeger, dus vullen met de knop.

Eén knopgroep ontbreekt daar, en het paneel laat hem zelf weg op grond van
`GET /api/demo/omgeving`: de magazijn-storingen. Het storingsgedrag van een gesimuleerd magazijn
komt uit de simulator zelf, per magazijn verschillend; `demo/environment/zad-demo/README.md` legt
uit wat er voor de simulator op ZAD nodig is.

De cache-verval-knop en de vier storingsknoppen (profiel, notificatie, aanmeld, redis) werken wél, op
`test` en op een preview. Ze praten cluster-intern met een ander project, en zo'n netwerkregel noemt
op ZAD altijd één vaste deployment — daarom schrijven `deploy.yml` en `cleanup-preview.yml` ze per
preview bij en weer weg.

De Redis-knop op `test` legt de uitvraag echt plat, en het statusdashboard meldt dat in het
gezamenlijke Mattermost-kanaal. Het paneel kondigt dat daar vooraf aan als **FBS Demo**, en ook het
opheffen; je hoeft collega's dus niet zelf te waarschuwen. Een vergeten reset blijft wel elk kwartier
een herinnering opleveren. Zie `docs/operations/statusdashboard.md`.

Eén verschil met lokaal: op ZAD staat elke stroom achter zijn eigen Toxiproxy, dus "alles uit" vraagt
vier knoppen in plaats van één instantie. "Alles normaal (reset)" gaat ze wél alle vier langs.

Twee dingen om te weten vóór je op ZAD demonstreert: de omgeving rolt opnieuw uit bij elke merge
naar main, en de legen-knop op de console ín `test` wist de database van `test`, waar nieuwe previews
van klonen. Op een preview raakt legen alleen die preview.

---

## 8. Herbouwen na een wijziging

| Wat je wijzigde | Wat nodig is |
|---|---|
| Kotlin/resources in een service | jib-rebuild van dat image (§2, `-pl services/<naam>`) → `demo/up.sh compose up -d <service>` |
| `demo/genereer-magazijnen.py` of `DEMO_MAGAZIJNEN` | `DEMO_MAGAZIJNEN=<n> demo/up.sh` (genereert voor de vastgelegde modus, §3) → `demo/up.sh compose up -d --force-recreate magazijn-simulator berichtenuitvraag` |
| `services/beheerconsole` | beide jib-builds van de beheerconsole (§2) → `demo/up.sh compose up -d beheerconsole magazijnportaal-a magazijnportaal-b` |
| `compose.yaml` (env/mount) | `demo/up.sh compose up -d --force-recreate <service>` (geen rebuild) |
| `toxiproxy/proxies.json` | `demo/up.sh compose up -d --force-recreate toxiproxy` |
| `beheer/meldingen/`, `demo/beheer/prometheus*.yml` of `demo/environment/zad-beheer/hartslag.yml` | `demo/up.sh compose restart prometheus` (Prometheus laadt regels en scrape-configuratie niet vanzelf opnieuw) |
| `demo/beheer/alertmanager*.yml` | `demo/up.sh compose restart alertmanager` |
| `beheer/dashboards/` | niets: Grafana leest de dashboards elke tien seconden opnieuw |
| WireMock-mappings onder `wiremock/magazijn-a/` of `-b/` | `demo/up.sh compose restart magazijn-a` (of `-b`) — raakt de demo niet; die containers worden door niets bevraagd |

De uitvraag leest het stub-register uit een gemount bestand (`SMALLRYE_CONFIG_LOCATIONS`) bij boot —
regenereren vraagt dus een uitvraag-herstart. WireMock laadt mappings alleen bij startup, dus
de simulator herstarten na regenereren.

---

## 9. De scenario's spelen

De demo dekt de 14 scenario's uit de eisen, plus #15 (niet alles opgehaald) en #16 (logboek weg). 15 zijn nu speelbaar; #14 (load/stress) en de rode vlag
volgen in fase 7.

**Elk scenario speel je in de Berichtenbox van het portaal**, lokaal via §5b of op ZAD, met het
paneel ernaast. De Berichtenbox toont wat de ondernemer ziet. Wat hij niet toont, de uitkomst per
organisatie en het technische foutdetail, laat je zien in de log van de uitvraag
(`demo/up.sh compose logs -f berichtenuitvraag`) of in de netwerk-tab van de browser: de
Berichtenbox praat met `/api/keten/…`, en het portaal geeft de antwoorden van de uitvraag door.

*Nieuwe ronde* betekent: *Berichten opnieuw ophalen* bij de melding, of de sessies van de persona
beëindigen en in de Berichtenbox klikken (§6). De persona's heten hier zoals in de personadienst; in
de persona-keuze van het portaal staat de naam uit §6.

| # | Scenario | Zo speel je het |
|---|---|---|
| 1 | Berichten succesvol opgehaald | Kies Demo-onderneming 3: de berichten van RVO en de Belastingdienst verschijnen. De basisvulling staat er sinds het opstarten (na legen: *Herstel demo*) |
| 2 | Trager dan normaal (>5 s) | Storingen → *Magazijn A* of *B* → *Traag* → nieuwe ronde met Demo-onderneming 3; de teller "1 van 2 organisaties" blijft ~10 s staan. Daarna meldt de Berichtenbox "… was niet bereikbaar toen wij uw berichten ophaalden": *Traag* vertraagt elk verzoek 6 s, en de uitvraag geeft een organisatie 10 s (`berichtensessiecache.magazijn-query-timeout-seconds`) |
| 3 | Magazijnen onbereikbaar (weinig/veel) | Echte: Storingen → *Magazijn A* of *B* → *Uit* → nieuwe ronde; boven de lijst staat "… was niet bereikbaar toen wij uw berichten ophaalden", met *Berichten opnieuw ophalen*. Veel: Grootbedrijf → Scenario's → *Actief aantal* op bv. 2 → *Zet actief* → nieuwe ronde → één melding die de organisaties opsomt die niet bereikbaar waren, plus de berichten van de rest |
| 4 | Enkele magazijnen antwoorden laat | *Magazijn A* → *Traag* terwijl B normaal → nieuwe ronde; de teller staat meteen op "1 van 2 organisaties" met de berichten van de Belastingdienst, en wacht ~10 s op RVO. Daarna meldt hij RVO als niet bereikbaar (zie 2) |
| 5 | Nieuwe berichten tijdens de sessie | Berichtenbox open op Postvak IN → *Bericht plaatsen* voor dezelfde persona (of *Random berichten opvoeren*) → na een paar seconden (het magazijn werkt zijn publicatie-wachtrij af) staat het bericht bovenaan, zonder nieuwe ronde: de aanmelding van het magazijn zet het rechtstreeks in de sessiecache, en `_volgen` brengt het naar de berichtenbox |
| 6 | Cache-tijd verloopt | Scenario's → *Cache verlopen* → binnen 20 s merkt de open Berichtenbox het. Deed je de laatste minuut iets, dan haalt hij meteen opnieuw op; anders meldt hij "U was een tijd niet actief op deze pagina. Daarom staan hier misschien niet uw nieuwste berichten." en haalt hij bij de volgende actie (of met *Berichten opnieuw ophalen*) opnieuw op. De oude lijst blijft staan, met de voortgang erboven en "Wij halen uw berichten opnieuw op…" in de melding; op een berichtpagina staat "Zodra u verdergaat, halen wij dit bericht opnieuw op." Wachten werkt ook: na de demo-inactiviteit (`PT2M`) zonder klik of toets verloopt de sessie, want de hartslag van `_volgen` verlengt haar niet |
| 7 | Bijlage wordt niet opgehaald | *Magazijn A* → *Uit* → open in de Berichtenbox een RVO-bericht met een bijlage (uit de cache) → de bijlage opent in een nieuw tabblad met "Bijlage niet beschikbaar — Wij kunnen deze bijlage nu niet ophalen. Probeer het later opnieuw." (HTTP 502) |
| 8 | Foutieve aanlevering | Scenario's → *Ongeldig bericht aanbieden* → 400 RFC 9457 problem+json in de melding van het paneel |
| 9 | Profielservice weg | *Profielservice uit* → wacht een halve minuut → nieuwe ronde → "Wij kunnen uw berichten nu niet ophalen. Ververs de pagina over een minuut om het opnieuw te proberen.": de uitvraag kan niet bepalen welke organisaties hij moet bevragen (`Profiel-service onbereikbaar` in de log). Zonder wachten slaagt de ronde nog, want de uitvraag onthoudt die organisaties per ontvanger 30 seconden (`profiel.resolver.cache.ttl-seconds`). Het problem+json-detail staat in de netwerk-tab |
| 10 | Notificatieservice weg | *Notificatie uit* → *Bericht plaatsen* → het bericht verschijnt tóch vanzelf (aanmelden slaagt; de notificatie probeert opnieuw) |
| 11 | Uitvraagsysteem eruit | *Uitvraag/aanmeld uit* → *Bericht plaatsen* → het bericht verschijnt níet; *Alles normaal* → de outbox levert alsnog af en het bericht verschijnt alsnog vanzelf |
| 12 | Redis weg | *Redis uit* → de Berichtenbox kan zijn lijst niet meer lezen en meldt "Wij kunnen uw berichten nu niet ophalen. Ververs de pagina over een minuut om het opnieuw te proberen."; de uitvraag antwoordt met problem+json (geen kale 500), te zien in de netwerk-tab. *Cache verlopen* blijft werken |
| 13 | Ontdubbeling | Berichtenbox open → Scenario's → kies dezelfde persona → *Tweemaal hetzelfde event sturen* → precies één nieuw bericht verschijnt |
| 14 | Load/stress | **Fase 7** — k6-script, nog te bouwen |
| 15 | Niet alles opgehaald | Kies Grootbedrijf. De Autoriteit Persoonsgegevens noemt meer berichten dan ze levert (simulator-modus `ONVOLLEDIG`); de uitvraag geeft dat door als `afgekapt` (27 van 507). Het portaal toont alle meldingen tegelijk in één waarschuwing, met een alinea per soort: welke organisaties niet bereikbaar waren, en "Hier staan 27 van uw 507 berichten van Autoriteit Persoonsgegevens." (of, bij meer organisaties, "Hier staan niet al uw berichten van deze organisaties: …"), met daaronder *Berichten opnieuw ophalen*. In de log van de uitvraag: `leverde minder dan er beschikbaar` |
| 16 | Logboek weg | *Logboek uitvraag uit* → nieuwe ronde: de uitvraag geeft een 500, want het logboek is fail-closed. Een sessie starten is een wijziging die al is doorgevoerd als het logboek faalt, net als een aanmelding van een magazijn: dat telt als `LDV_ZONDER_LOGREGEL`. In Grafana (§9b) lopen *Waarschuwingen per code* en *Foutpercentage (5xx)* op; `UitvraagLogboekWaarschuwing` gaat meteen af, `UitvraagFoutpercentageHoog` na vijf minuten. *Geweigerd door het logboek* telt alleen lezende verzoeken (de lijst of een bericht opvragen in een sessie die al liep). *Alles normaal* → de volgende ronde slaagt weer |

**Rode vlag (markeren als belangrijk):** nog te bouwen (fase 7 — productiecode door de hele keten).

### 9b. Meekijken in Grafana

Grafana draait mee op <http://localhost:3095>, zonder inloggen, met de dashboards "Berichtenuitvraag",
"Berichtenmagazijn" en "Stelselregister" uit `beheer/dashboards/`. Prometheus op
<http://localhost:9095> laadt de alertregels uit `beheer/meldingen/`; onder *Alerts* zie je welke
afgaan. Het zijn dezelfde bestanden die het product meelevert: wat hier op het scherm komt, komt bij
een organisatie met een eigen magazijn ook op het scherm.

| Knop in het paneel | Wat je ziet | Melding |
|---|---|---|
| *Magazijn A* → *Uit*, nieuwe ronde | Dashboard Berichtenuitvraag: *Aandeel mislukt per magazijn* stijgt voor magazijn A naar 100% (*Aanroepen per uitkomst* laat weinig zien: na drie storingen slaat de circuit breaker het magazijn een halve minuut over); Berichtenmagazijn: A verdwijnt niet, want alleen de verbinding ernaartoe is dicht | `UitvraagMagazijnFaalt` na vijf minuten aanhoudende fouten |
| *Uitvraag/aanmeld uit*, *Bericht plaatsen* | Dashboard Berichtenmagazijn: *Oudste wachtende aanmelding* loopt op, *Afleverpogingen per uitkomst* toont `netwerkfout` | `MagazijnPublicatieStaatStil` als het langer dan een kwartier duurt |
| *Logboek uitvraag uit*, nieuwe ronde | Dashboard Berichtenuitvraag: *Waarschuwingen per code* (`LDV_ZONDER_LOGREGEL`) en *Foutpercentage (5xx)* lopen op; *Geweigerd door het logboek* alleen bij een lezend verzoek in een sessie die al liep | `UitvraagLogboekWaarschuwing` meteen, `UitvraagFoutpercentageHoog` na vijf minuten; `UitvraagLogboekWeigert` alleen bij dat lezende verzoek |

Een melding staat in de demo onder *Alerts* van Prometheus, gebundeld in Alertmanager op
<http://localhost:9096>, en onder *Meldingen* in het stelselportaal op <http://localhost:8093/>
(§5c), zoals op ZAD. In Prometheus en Alertmanager staat `Watchdog` er altijd tussen: dat is de
hartslag van de meldketen; het portaal toont hem niet als melding, alleen wanneer hij het laatst
kwam. De `omgeving` is hier `lokaal`, dus de regels sluiten niets uit.

Na een storingsscenario altijd *Alles normaal* (tabblad Storingen) en voor de gesimuleerde
magazijnen *Legen en gedrag terugzetten* (tabblad Scenario's). De toestandsbalk bovenaan het paneel zegt of dat gelukt is:
zolang er iets aanstaat, blijft de storings-chip rood en houdt het tabblad een stip.

### Mappen horen bij het bericht

Een map is een eigenschap van een bericht en staat bij de organisatie die het verstuurde; er is
geen centrale mappenlijst. Deze drie scenario's maken de gevolgen zichtbaar. Waarom het zo werkt
en wat het alternatief kost, staat in [Mappen horen bij het bericht](mappen-bij-het-bericht.md).

Ze draaien op een eigen persona, **Demo-onderneming 4** (KVK `90000015`): of vrije mappen er komen
is nog niet besloten, dus de andere persona's hebben geen mappen. Hij bevraagt dezelfde honderd
organisaties als Landelijk Concern, waarvan er vijftien traag zijn en een paar niet leveren. Een
ophaalronde duurt daardoor lang genoeg om het overzicht te zien aangroeien — zonder storingsknop, dus
ook op ZAD. Een KVK-persona en geen BSN: het portaal is de zakelijke kant en toont geen
BSN-identiteiten.

Zijn berichten komen van de simulator, die ze bij het vullen in een map zet naar het gedrag van de
organisatie:

| Map | Waar | Berichten | Wat je ziet |
|---|---|---|---|
| Vergunningen | elke organisatie die haar lijst levert: gewoon, traag of onvolledig | 87 | groeit mee terwijl de organisaties leveren |
| Subsidies | alleen de vijftien trage organisaties | 15 | verschijnt pas na een paar seconden |
| Handhaving | alleen organisaties die niet leveren (o.a. Gemeente Almere en Gemeente Arnhem) | 5 | verschijnt nooit — twee andere niet-leverende organisaties hebben hem niet |
| Te bespreken met adviseur | Centraal Justitieel Incassobureau | 1 | verdwijnt met zijn enige bericht |

| # | Scenario | Zo speel je het |
|---|---|---|
| M1 | Het mappenoverzicht groeit mee | Kies Demo-onderneming 4 (nieuwe ronde als hij al open stond). Het groeien zit in de eerste drie à vier seconden: *Vergunningen* telt op van ~12 naar 87, *Subsidies* komt pas na de trage organisaties op 15. De ronde loopt daarna nog tot ~12 s door op organisaties die niet leveren (gemeten op ZAD) |
| M2 | Een map verdwijnt met zijn laatste bericht | Open het bericht in *Te bespreken met adviseur* → haal het uit de map; het portaal meldt "U heeft het bericht uit de map Te bespreken met adviseur gehaald." De map is weg — er bestaat geen lege map |
| M3 | Een organisatie levert niet | Na de ronde staat *Handhaving* er niet, en meldt de Berichtenbox welke organisaties niet leverden — ook na verversen of doorbladeren |

Staan de mappen er niet, dan heeft de simulator nog geen post voor deze persona: hij vult zichzelf
alleen bij het opstarten en alleen in lege magazijnen. Tabblad Scenario's → **Berichten klaarzetten**
vult hem bij, zonder bestaande post te raken. Is M2 al gespeeld, dan zet *Legen en gedrag
terugzetten* gevolgd door **Berichten klaarzetten** de uitgangssituatie terug.

De Berichtenbox leest daarvoor de mappen per organisatie uit de voortgangsmeldingen (`mappen`),
uit de lijst hoeveel en welke organisaties niet leverden (`aantalNietGeleverd`, `nietGeleverd`) en
welke niet alles leverden (`afgekapt`), en haalt een bericht uit zijn map met `"map": ""`.

---

## 10. Valkuilen

- **Genereer vóór `up`** voor de gesimuleerde magazijnen; anders is het register leeg.
- **`export DEMO_MAGAZIJNEN=N`** voedt het script; de console vraagt het aantal aan de simulator zelf (anders klopt
  de k-schuif niet met het aantal magazijnen).
- **De gelijktijdigheidsgrens hoeft niet meer opgerekt te worden.** De uitvraag bevraagt per ronde
  vijftig organisaties tegelijk en zet de rest in de wachtrij, dus ook de persona met honderd
  organisaties krijgt ze allemaal — in twee golven. In de log van de uitvraag staat dat per ronde:
  `Ophaalronde: 100 bevragingen, 50 tegelijk, 50 in de wachtrij` en daarna
  `Ophaalronde afgerond in … ms: 100 van 100 organisaties bevraagd`. Zie je toch de status
  `NIET_OPGEHAALD` bij gezonde magazijnen, dan is het wachtbudget te krap voor wat er tegelijk loopt
  (`MAGAZIJN_WACHTBUDGET_MS`).
- **Paginagrootte staat in de demo op 5** (`BERICHTENSESSIECACHE_MAGAZIJN_PAGE_SIZE`), waar productie
  er honderd vraagt. De demo-dataset zet zes tot tien berichten per organisatie per ondernemer; met
  de productiewaarde komt dat in één call binnen en is er niets van het doorpagineren te zien. Wil je
  laten zien dat de uitvraag ook afkápt als een organisatie meer heeft dan wij ophalen, dan volstaat
  scenario 15. Wil je de eigen bovengrens van de uitvraag zien werken, zet dan daarnaast
  `BERICHTENSESSIECACHE_MAX_BERICHTEN_PER_MAGAZIJN` laag (bijvoorbeeld 5): de uitvraag meldt dan
  bij élke organisatie `afgekapt`. Standaard staat die grens op de productiewaarde, want
  verlagen betekent berichten weglaten.
- **Het doorpagineren meelezen** kan met `demo/up.sh compose logs -f berichtenuitvraag | grep pagina`:
  de uitvraag logt per organisatie elke opgehaalde pagina en sluit af met hoeveel pagina's het waren
  en waarom hij stopte (einde van de lijst, de cap, of een magazijn dat dezelfde pagina herhaalt).
  Dat staat op DEBUG en de demo draait onder het dev-profiel, dus het staat al aan.
- **Demo-inactiviteitstermijn is 2 minuten** (`BERICHTENSESSIECACHE_SESSIE_INACTIVITEIT`). Klik of
  typ je langer niets in de berichtenbox, dan is de sessie verlopen, ook als hij openstaat: een open
  `_volgen`-verbinding houdt de sessie niet in leven. De berichtenbox meldt dat en start bij de
  volgende klik een nieuwe sessie en ronde. Realistisch (flow 6), maar hou er rekening mee tijdens
  het presenteren.
- **Ontdubbeling en de live-push** vereisen een berichtenbox met een lopende sessie voor die
  persona: open hem eerst. Een nieuw bericht verschijnt als binnenkomer alleen op de eerste pagina
  van Postvak IN.
- **Na uitloggen blijft een nieuwe ronde uit** zolang een ander tabblad dezelfde persona open
  heeft; zie §6.
- **Twee keer vullen zonder legen** geeft dubbele berichten (het magazijn kent eigen ID's toe) —
  daarom eerst *Magazijnen legen*.
- **Na een reset loopt de Berichtenbox een halve minuut achter.** Zet je een organisatie terug op
  normaal — met *Alles normaal (reset)* of *Legen en gedrag terugzetten* — dan staat het magazijn
  meteen goed (controleer met *Toon magazijnen en hun gedrag*), maar meldt de Berichtenbox hem nog
  even als niet geleverd (in de log van de uitvraag: *tijdelijk niet beschikbaar*). De uitvraag houdt per organisatie bij hoe vaak die achter
  elkaar stukging en slaat hem na drie storingen 30 seconden over
  (`berichtensessiecache.magazijn-circuit.open-seconds`), zodat één kapotte leverancier niet elke
  ophaalronde ophoudt. Die teller zit in de uitvraag en niet in het magazijn, dus geen enkele knop
  bereikt hem: wachten is de enige weg, en het paneel zegt dat ook bij de uitkomst van de knop. Wil
  je in een demo sneller herstellen, zet die instelling dan lager in `compose.yaml` — met als prijs
  dat een echt kapotte organisatie ook eerder opnieuw wordt bevraagd.
