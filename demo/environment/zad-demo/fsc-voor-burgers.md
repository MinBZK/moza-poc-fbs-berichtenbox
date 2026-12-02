# FSC voor Burgers op ZAD

Rechtstreeks ophalen volgens FSC voor Burgers draait op ZAD met twee componenten in het
magazijnen-project `mpfm-w3h`: `appmanager` (de demo-App Manager, poort 8093) en `berichtenapp` (de
Berichten-app, poort 8099). De browser praat met beide, met het stelselregister in `mpfs-rab` en met
de magazijn-simulator. De simulator moet de sleutel van de App Manager vertrouwen, en het
stelseldocument moet hem noemen. Het bedieningspaneel krijgt een knop naar de app.

Wat de diensten doen, staat in `docs/plans/2026-10-27-rechtstreeks-ophalen-design.md`. Dit bestand
is de eenmalige inrichting, plus wat je na de eerste uitrol controleert.

**Doe dit niet terwijl er een uitrol loopt** (`gh run list --workflow "Deploy ZAD"`): Operations
Manager vergrendelt op project. Werk per project vanuit een eigen map met een eigen `.env.zadctl`;
`zadctl project use` wist de sleutel van het vorige project.

## Wat er staat

Op 2026-12-02 is hoofdstuk 1 tot en met 5 uitgevoerd. Hoofdstuk 6 staat alleen op `pr-410`:
`test` krijgt de knop pas als hij een Berichten-app heeft. Hoofdstuk 7 volgt bij de eerste uitrol.

## De volgorde die ertoe doet

1. **Eerst de componenten, dan pas `deploy.yml`.** De workflow noemt `appmanager` en
   `berichtenapp` bij naam, en een uitrol naar een component dat niet in de projectspec staat,
   faalt. Andersom is onschuldig: zonder `--deployment` is een component alleen gedefinieerd, en
   draait er niets tot de workflow er een image aan hangt.
2. **Eerst het attachment, dan `SMALLRYE_CONFIG_LOCATIONS`.** Wijst die variabele naar een bestand
   dat er niet is, dan start de dienst niet. Bij de simulator en het stelselregister ligt dan de
   rest van de demo mee plat.

## Waarom geen muur

Geen van beide componenten krijgt een `authorization-wall`. De Berichten-app roept de App Manager
aan vanaf een andere origin, zonder cookies, en een muur antwoordt daarop met een inlogpagina in
plaats van een antwoord. De Berichten-app zelf zou achter een muur kunnen, maar de App Manager
stuurt de browser terug naar haar adres. Na een verlopen muursessie komt het `registration_token`
dan op de inlogpagina van Keycloak terecht.

Dat is te verdedigen omdat er alleen demodata achter zit. De App Manager authenticeert niemand: wie
het adres kent, kiest een persona en haalt de berichten van die persona op uit de simulator. Dat is
dezelfde grens als bij de simulator zelf (`magazijn-simulator.md`, "Wat er anders is"). Zet er dus
nooit echte persoonsgegevens achter.

## 1. De sleutel

Eén keer, op de machine van wie de inrichting doet:

```bash
demo/environment/app-manager/pki/maak-sleutel.sh
```

Dat levert onder `demo/environment/app-manager/pki/out/`:

- `app-manager/sleutel.pem`: de private key van de App Manager, als attachment naar `appmanager`;
- `stelselregister/app-managers.properties`: de publieke coördinaten, voor het stelselregister;
- `magazijn-simulator/app-managers.properties`: dezelfde coördinaten, voor de simulator.

De sleutel hoeft na het uploaden nergens anders te blijven. Raakt hij kwijt of moet hij vervangen
worden, gooi dan `out/` weg, draai het script opnieuw en werk alle drie attachments bij
(`zadctl attachment update <id> --from-file ...`). Herstart daarna `appmanager`, `magazijnsimulator`
en `stelselregister`: alle drie lezen de sleutel alleen bij de start. Een App Manager met een
nieuwe sleutel tegenover een simulator met de oude, levert bij elk ophalen een geweigerd credential op.

## 2. De App Manager

```bash
zadctl project use mpfm-w3h

zadctl component add appmanager \
  --port 8093 \
  --service publish-on-web \
  --service health-check \
  --aliases '
APP_MANAGER_ISSUER_URL: https://appmanager-$DEPLOYMENT_NAME-mpfm-w3h.rig.prd1.gn2.quattro.rijksapps.nl/
APP_MANAGER_TERUG_URL: https://berichtenapp-$DEPLOYMENT_NAME-mpfm-w3h.rig.prd1.gn2.quattro.rijksapps.nl/
'

zadctl service config set health-check -c appmanager \
  --set scheme=http --set port=8093 \
  --set liveness-path=/q/health/live --set readiness-path=/q/health/ready

zadctl attachment assign app-manager-sleutel -c appmanager \
  --from-file demo/environment/app-manager/pki/out/app-manager/sleutel.pem \
  --provide-as file --mount-path /etc/app-manager/sleutel.pem

zadctl env add -c appmanager \
  APP_MANAGER_SLEUTEL_PAD=/etc/app-manager/sleutel.pem \
  APP_MANAGER_SESSIES_PER_CLIENT=100
```

Beide adressen zijn aliassen: alleen een alias kent `$DEPLOYMENT_NAME`, en zo wijst elke preview naar
zijn eigen Berichten-app. Een uitgerolde build start niet zonder de sleutel en niet met een
`http`-adres.

**Het quotum telt per routeradres.** De App Manager telt self-signed sessies per client-adres (standaard
twintig). Achter de ingress van ZAD is dat het adres van de router, voor iedereen hetzelfde. Het
adres uit `X-Forwarded-For` lezen (`APP_MANAGER_PROXY_FORWARDING`) gaat hier niet: de router vult een
meegestuurde header aan in plaats van hem te vervangen, en Quarkus neemt de linkse waarde, die de
client zelf kiest. Daarom honderd in plaats van twintig: genoeg voor een zaal, en één adres vult er
de opslag nog niet mee. Voor de simulator geldt hetzelfde; zijn `SIMULATOR_VERTROUWDE_PROXIES`
blijft leeg.

**Eén replica.** De App Manager houdt registraties in het geheugen. Na een herstart, en dus na elke
uitrol, werkt **Bewijs vernieuwen** niet meer en activeer je opnieuw.

## 3. De Berichten-app

```bash
zadctl component add berichtenapp \
  --port 8099 \
  --service publish-on-web \
  --service health-check \
  --aliases '
BERICHTEN_APP_APP_MANAGER_URL: https://appmanager-$DEPLOYMENT_NAME-mpfm-w3h.rig.prd1.gn2.quattro.rijksapps.nl/
BERICHTEN_APP_STELSELREGISTER_URL: https://stelselregister-$DEPLOYMENT_NAME-mpfs-rab.rig.prd1.gn2.quattro.rijksapps.nl/
BERICHTEN_APP_MAGAZIJNEN: https://magazijnsimulator-$DEPLOYMENT_NAME-mpfm-w3h.rig.prd1.gn2.quattro.rijksapps.nl https://magazijna-$DEPLOYMENT_NAME-mpfm-w3h.rig.prd1.gn2.quattro.rijksapps.nl https://magazijnb-$DEPLOYMENT_NAME-mpfm-w3h.rig.prd1.gn2.quattro.rijksapps.nl
'

zadctl service config set health-check -c berichtenapp \
  --set scheme=http --set port=8099 \
  --set liveness-path=/q/health/live --set readiness-path=/q/health/ready
```

`BERICHTEN_APP_MAGAZIJNEN` gaat letterlijk in de `connect-src` van de CSP. Er staan dezelfde drie
origins in als in het stelseldocument (`stelselregister.md`, hoofdstuk 4): wat het document noemt en
hier ontbreekt, blokkeert de browser zonder dat de app weet waarom. `magazijna` en `magazijnb`
hebben de tweede ingang nog niet; de app meldt ze als magazijnen die niet antwoordden. Dat hoort zo,
en het laat zien hoe de app een magazijn zonder antwoord toont.

Het stelselregister van dezelfde deployment staat in een ander project. Een preview heeft er wel
een, want `deploy.yml` maakt in alle vier projecten een `pr-<n>`.

## 4. De simulator vertrouwt de App Manager

```bash
zadctl attachment assign app-managers-simulator -c magazijnsimulator \
  --from-file demo/environment/app-manager/pki/out/magazijn-simulator/app-managers.properties \
  --provide-as file --mount-path /config/app-managers.properties

zadctl env set -c magazijnsimulator \
  SMALLRYE_CONFIG_LOCATIONS=/config/magazijn-simulator.properties,/config/app-managers.properties
```

De eerste locatie is de set uit `magazijn-simulator.md` (hoofdstuk 2); `env set` vervangt de waarde,
dus die moet erin blijven staan. Zonder deze regels weigert elk gesimuleerd magazijn het credential.
Op `test` doet het niets zolang daar geen App Manager draait.

## 5. Het stelseldocument noemt de App Manager

```bash
zadctl project use mpfs-rab

zadctl attachment assign app-managers -c stelselregister \
  --from-file demo/environment/app-manager/pki/out/stelselregister/app-managers.properties \
  --provide-as file --mount-path /config/app-managers.properties

zadctl env set -c stelselregister \
  SMALLRYE_CONFIG_LOCATIONS=/config/magazijnen-register.properties,/config/app-managers.properties
```

Ook hier blijft het register uit `stelselregister.md` (hoofdstuk 4) de eerste locatie. De demo-App
Manager hoort alleen in een document met `STELSELDOCUMENT_OMGEVING=demo`, en dat is het
stelselregister op ZAD (`stelselregister.md`, hoofdstuk 3).

## 6. De knop in het bedieningspaneel

Met `BERICHTEN_APP_URL` krijgt het tabblad Demo de knop **Berichten-app openen**. Zet hem pas op een
deployment die een Berichten-app heeft. Een knop naar een adres zonder dienst faalt gegarandeerd,
en het paneel toetst het adres niet vooraf.

Zolang alleen een preview de app heeft, zet je de knop op die deployment, met het adres voluit.
Een waarde per deployment kent `$DEPLOYMENT_NAME` niet:

```bash
zadctl project use mpfm-w3h
zadctl env add -c democonsole --deployment pr-<n> \
  BERICHTEN_APP_URL=https://berichtenapp-pr-<n>-mpfm-w3h.rig.prd1.gn2.quattro.rijksapps.nl/
```

Staan de componenten na de merge naar main op `test`, zet hem dan als alias op het component. Dan
krijgt elke deployment zijn eigen adres:

```bash
zadctl alias add -c democonsole \
  'BERICHTEN_APP_URL=https://berichtenapp-$DEPLOYMENT_NAME-mpfm-w3h.rig.prd1.gn2.quattro.rijksapps.nl/'
```

## 7. De eerste uitrol

Een gestapelde of draft-PR rolt niet uit. De images `fbs-demo-app-manager` en
`fbs-demo-berichten-app` bestaan dus pas na de eerste run van `deploy.yml` op een PR naar main die
ze noemt. Loop dan na:

- **De twee ghcr-pakketten moeten publiek zijn**, net als de andere images. Een nieuw pakket kan
  privé beginnen, en dan kan ZAD het niet trekken. Operations Manager zet een component na een
  mislukte pull uit; dat heft `zadctl deployment update-image` met dezelfde tag op, zodra het pakket
  publiek is.
- **Krijgt een `pr-<n>` de aliassen, env en attachments van het component?** Bij de simulator en het
  stelselregister wel.

Daarna, voor een deployment `<d>`:

```bash
Z=rig.prd1.gn2.quattro.rijksapps.nl
curl -s "https://appmanager-<d>-mpfm-w3h.$Z/q/health/ready"
curl -s "https://berichtenapp-<d>-mpfm-w3h.$Z/config.json"
curl -s "https://stelselregister-<d>-mpfs-rab.$Z/api/v1/stelseldocument" \
  | cut -d. -f2 | base64 -d 2>/dev/null | jq '.app_managers'
```

Het document hoort de App Manager te noemen met OIN `00000000000000001100` en de `x` en `y` die
`maak-sleutel.sh` afdrukte. Dezelfde coördinaten logt de App Manager bij de start:
`App Manager 00000000000000001100 ondertekent met kid=app-manager-1 x=... y=...`.

Dan in de browser, vanuit het bedieningspaneel of rechtstreeks op `https://berichtenapp-<d>-mpfm-w3h.$Z/`:

1. **Activeren**, persona kiezen. Terug in de app staat het credential van die ondernemer.
2. **Berichten ophalen**. De gesimuleerde magazijnen van die persona antwoorden, en `magazijna` en
   `magazijnb` staan bij de magazijnen die niet antwoordden.

Een preview heeft een eigen, lege simulator. Druk eerst op **Herstel demo** in het paneel van die
preview, anders is de lijst leeg terwijl de keten werkt (`magazijn-simulator.md`, hoofdstuk 4).

## 8. Opruimen

`cleanup-preview.yml` ruimt een preview met deze componenten op, inclusief de ghcr-versies van de twee
images. De componenten zelf en hun attachments staan op projectniveau en blijven staan.
