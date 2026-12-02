# FSC voor Burgers op ZAD

Rechtstreeks ophalen volgens FSC voor Burgers draait op ZAD met twee componenten in het
magazijnen-project `mpfm-w3h`: `appmanager` (de demo-App Manager, poort 8093) en `berichtenapp` (de
Berichten-app, poort 8099). De browser praat met beide, met het stelselregister in `mpfs-rab` en met
de magazijn-simulator. De simulator moet de sleutel van de App Manager vertrouwen, en het
stelseldocument moet hem noemen. Het bedieningspaneel krijgt een knop naar de app.

Wat de diensten doen, staat in `docs/plans/2026-10-27-rechtstreeks-ophalen-design.md`. Dit bestand
is de eenmalige inrichting, plus wat je na de eerste uitrol controleert.

**Doe dit niet terwijl er een uitrol loopt** (`gh run list --workflow "Deploy ZAD"`): Operations
Manager vergrendelt op project.

**Eén map per project.** `zadctl project use` wist de API-key van het vorige project uit
`.env.zadctl`. Werk daarom voor `mpfm-w3h` en voor `mpfs-rab` elk vanuit een eigen map, en verwijs
naar bestanden met een absoluut pad. De commando's hieronder noemen per blok in welke map ze horen.
Zet in elke map eerst `K="$HOME/fbs-zad-app-manager"`: de uitvoermap van hoofdstuk 1.

## Wat er staat

Op 2026-12-02 is hoofdstuk 1 tot en met 5 uitgevoerd, met een eigen sleutel voor ZAD. De tweede
locatie uit hoofdstuk 5 staat daarbij alleen op deployment `pr-410`, en hoort pas op het component
als ook de previews de code van #410 draaien (zie de volgorde hieronder); het attachment staat al
op het component. Op `pr-410` noemt het stelseldocument de sleutel, en neemt de simulator
een credential aan dat met die sleutel lokaal is ondertekend. Op `test` draait de simulator nog het
image van main, zonder de tweede ingang; hij leest de sleutel bij de eerste uitrol naar `test`.

Hoofdstuk 6 staat alleen op deployment `pr-410`, vooruitlopend op de uitrol van de componenten
daar: tot die uitrol leidt de knop naar een adres zonder dienst. Hoofdstuk 7 volgt bij de eerste
uitrol op een PR naar main die de componenten noemt.

## De volgorde die ertoe doet

1. **Eerst de componenten, dan pas `deploy.yml`.** De workflow noemt `appmanager` en
   `berichtenapp` bij naam, en een uitrol naar een component dat niet in de projectspec staat,
   faalt. Andersom is onschuldig: zonder `--deployment` is een component alleen gedefinieerd, en
   draait er niets tot de workflow er een image aan hangt.
2. **Eerst het attachment, dan `SMALLRYE_CONFIG_LOCATIONS`.** Wijst die variabele naar een bestand
   dat er niet is, dan start de dienst niet. Bij de simulator en het stelselregister ligt dan de
   rest van de demo mee plat.
3. **Bij het stelselregister eerst de code op main, dan de configuratie op het component.** Een
   stelselregister van vóór #410 kent `stelseldocument.app-managers` niet, en SmallRye weigert een
   onbekende sleutel onder die prefix: zo'n dienst start niet meer. Een waarde op het component
   geldt voor `test` en voor de preview van elke andere PR, ook een die vóór de merge van #410 is
   gebouwd. Zet de tweede locatie uit hoofdstuk 5 daarom per deployment, tot elke deployment in
   `mpfs-rab` de code van #410 draait. De simulator heeft dat probleem niet: zijn regels staan onder
   een prefix die de code van main niet leest.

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

ZAD krijgt een eigen sleutel, niet die van de demo op je eigen machine. Wie de sleutel heeft,
ondertekent credentials voor elke ontvanger, en elke simulator die hem vertrouwt, neemt ze aan. Maak
hem daarom in een map buiten de repository. Vanuit de root van de repository:

```bash
demo/environment/app-manager/pki/maak-sleutel.sh "$HOME/fbs-zad-app-manager"
```

Dat levert in die map:

- `app-manager/sleutel.pem`: de private key, als attachment naar `appmanager`;
- `stelselregister/app-managers.properties`: de publieke coördinaten, voor het stelselregister;
- `magazijn-simulator/app-managers.properties`: dezelfde coördinaten, voor de simulator.

Na het uploaden in hoofdstuk 2, 4 en 5 hoeft de map niet te blijven; gooi hem weg. Voor een nieuwe
sleutel gooi je `$K` weg als hij nog bestaat en draai je hoofdstuk 1 opnieuw: in een bestaande map
laat het script de oude sleutel staan. Werk daarna de drie attachments bij
(`zadctl attachment update <id> --from-file ...`). Werk alle drie in één keer bij: een App Manager
met een nieuwe sleutel tegenover een simulator met de oude levert bij elk ophalen een geweigerd
credential op.

De diensten lezen de sleutel alleen bij de start, en een update herstart niet elke deployment. Op
2026-12-02 herstartten de componenten van `pr-410` na elke update, die van `test` alleen bij de
eerste, die de mount toevoegde. Forceer daarom na een nieuwe sleutel per deployment een herstart van
alle drie: `zadctl deployment update-image` met een andere schrijfwijze van hetzelfde image,
bijvoorbeeld de digest in plaats van de tag; dezelfde referentie start geen nieuwe pod. Controleer
het daarna per dienst, want elk kan op de oude sleutel blijven staan. Vergelijk met de `x` die
`maak-sleutel.sh` op zijn laatste regel afdrukte:

- het stelselregister: de `x` onder `app_managers` in het stelseldocument (hoofdstuk 7);
- de App Manager: de `x` in zijn startregel;
- de simulator: die logt geen coördinaten, dus alleen een aangenomen credential bewijst het. Activeer
  daarvoor opnieuw, in een privévenster, en haal dan op. Een credential van vóór de wissel blijft een
  uur in de browser staan, en slaagt juist bij een simulator met de oude sleutel.

De attachments hangen aan de componenten, niet aan een deployment: de sleutel geldt dus voor `test`
en voor elke preview, ook voor die van een PR met andere code. Op ZAD levert hij alleen demodata op.

## 2. De App Manager

In de map van `mpfm-w3h`:

```bash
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
  --from-file "$K/app-manager/sleutel.pem" \
  --provide-as file --mount-path /etc/app-manager/sleutel.pem

zadctl env add -c appmanager \
  APP_MANAGER_SLEUTEL_PAD=/etc/app-manager/sleutel.pem \
  APP_MANAGER_SESSIES_PER_CLIENT=100 \
  APP_MANAGER_REGISTRATIE_GELDIG=PT1H
```

Beide adressen zijn aliassen: alleen een alias kent `$DEPLOYMENT_NAME`, en zo wijst elke preview naar
zijn eigen Berichten-app. Een uitgerolde build start niet zonder de sleutel en niet met een
`http`-adres.

**De App Manager telt per routeradres.** Achter de ingress van ZAD heeft iedereen het adres van de
router. Het adres uit `X-Forwarded-For` lezen (`APP_MANAGER_PROXY_FORWARDING`) gaat hier niet: de
router vult een meegestuurde header aan in plaats van hem te vervangen, en Quarkus neemt de linkse
waarde, die de client zelf kiest. Alle bezoekers delen dus twee grenzen:

- **Self-signed sessies**, tien minuten geldig: honderd tegelijk in plaats van de standaard twintig.
  Activeren en **Bewijs vernieuwen** kosten er elk één.
- **Registraties**: hooguit vijftig, vast in de code. Een registratie leeft hier een uur in plaats
  van een dag. Activeren meer dan vijftig mensen binnen het uur, dan krijgt de rest een 503 tot de
  oudste verlopen. Na dat uur werkt **Bewijs vernieuwen** niet meer; activeer dan opnieuw.

Een script haalt die grenzen sneller dan een zaal. Dat legt de demo plat, niet meer: er is niets
anders te halen dan demodata.

**Eén replica.** De App Manager houdt registraties in het geheugen. Na een herstart, en dus na elke
uitrol, werkt **Bewijs vernieuwen** niet meer en activeer je opnieuw.

## 3. De Berichten-app

In de map van `mpfm-w3h`:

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
hebben de tweede ingang niet; de app meldt ze als magazijnen die niet antwoordden.

Het stelselregister van dezelfde deployment staat in een ander project. Een preview heeft er wel
een, want `deploy.yml` maakt in alle vier projecten een `pr-<n>`.

## 4. De simulator vertrouwt de App Manager

In de map van `mpfm-w3h`:

```bash
zadctl attachment assign app-managers-simulator -c magazijnsimulator \
  --from-file "$K/magazijn-simulator/app-managers.properties" \
  --provide-as file --mount-path /config/app-managers.properties

zadctl env set -c magazijnsimulator \
  SMALLRYE_CONFIG_LOCATIONS=/config/magazijn-simulator.properties,/config/app-managers.properties

zadctl env add -c magazijnsimulator \
  SIMULATOR_VERTROUWDE_PROXIES=10.0.0.0/8,172.16.0.0/12,192.168.0.0/16
```

De eerste locatie is de set uit `magazijn-simulator.md` (hoofdstuk 2); `env set` vervangt de waarde,
dus die moet erin blijven staan. Zonder deze regels weigert elk gesimuleerd magazijn het credential.

**De simulator kan wel per bezoeker tellen.** Anders dan de App Manager leest hij `X-Forwarded-For`
van achteren, en alleen als het verzoek van een vertrouwd netwerk komt: de waarde die de router zelf
achteraan zet. Welk adres de router hier heeft, en welk bronadres hij zelf ziet, is niet gemeten.
Daarom vertrouwt de simulator de drie private netwerken, met twee gevallen waarin dat niet werkt:

- **De router valt erbuiten.** Dan telt de simulator per routeradres, zoals zonder de instelling.
- **Vóór de router vertaalt iets het bronadres naar een privéadres.** Dan slaat de simulator ook dat
  adres over, en telt hij per waarde die de client zelf meestuurt. Een script krijgt zo per verzoek
  een eigen quotum.

In beide gevallen is het niet slechter dan zonder de instelling: dan delen alle bezoekers samen één
quotum. Eerst raken ze dan de challenges, hooguit twintig tegelijk per magazijn en tweehonderd over
alle magazijnen samen, elk tot een minuut open: een ophaalronde voor een persona met honderd
organisaties vraagt er honderd. Daarna de sessies: 2000 van een kwartier.

## 5. Het stelseldocument noemt de App Manager

In de map van `mpfs-rab`. Het attachment kan op het component: zonder verwijzing in
`SMALLRYE_CONFIG_LOCATIONS` leest geen dienst het.

```bash
zadctl attachment assign app-managers -c stelselregister \
  --from-file "$K/stelselregister/app-managers.properties" \
  --provide-as file --mount-path /config/app-managers.properties
```

Zolang #410 niet op main staat, zet je de tweede locatie per deployment, alleen op een preview met
die code (de volgorde, punt 3):

```bash
zadctl env add -c stelselregister --deployment pr-<n> \
  SMALLRYE_CONFIG_LOCATIONS=/config/magazijnen-register.properties,/config/app-managers.properties
```

Staat #410 op main, is `test` daarmee uitgerold, en is elke andere deployment in `mpfs-rab` sindsdien
opnieuw uitgerold, zet hem dan op het component. Een preview die dat nog niet is, draait een
stelselregister van vóór #410: push er opnieuw naar, merge main erin, of ruim hem op. `gh run rerun`
helpt niet, want die bouwt dezelfde merge-commit. Welk image elke deployment draait:

```bash
zadctl deployment list
gh api repos/RijksICTGilde/rig-cluster-application-test/contents/odcn-production/mpfs-rab/<d>/stelselregister-deployment.yaml \
  --jq '.content' | base64 -d | grep 'image:'
```

Haal daarna de waarden per deployment weg
(`zadctl env unset -c stelselregister --deployment pr-<n> SMALLRYE_CONFIG_LOCATIONS`) en zet:

```bash
zadctl env set -c stelselregister \
  SMALLRYE_CONFIG_LOCATIONS=/config/magazijnen-register.properties,/config/app-managers.properties
```

Ook hier blijft het register uit `stelselregister.md` (hoofdstuk 4) de eerste locatie. De demo-App
Manager hoort alleen in een document met `STELSELDOCUMENT_OMGEVING=demo`, en dat is het
stelselregister op ZAD (`stelselregister.md`, hoofdstuk 3).

## 6. De knop in het bedieningspaneel

Met `BERICHTEN_APP_URL` krijgt het tabblad Demo de knop **Berichten-app openen**. Het paneel toetst
het adres niet vooraf, dus een knop naar een adres zonder dienst faalt gegarandeerd. Zet hem daarom
alleen op een deployment die een Berichten-app heeft, of krijgt.

Zolang alleen een preview de app heeft, zet je de knop op die deployment, met het adres voluit.
Een waarde per deployment kent `$DEPLOYMENT_NAME` niet. In de map van `mpfm-w3h`:

```bash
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

Een gestapelde of draft-PR rolt niet uit. De componenten draaien dus pas na de eerste run van
`deploy.yml` op een PR naar main die ze noemt. Loop dan na:

- **Het ghcr-pakket `fbs-demo-app-manager` moet publiek zijn**, net als de andere images. Een nieuw
  pakket kan privé beginnen, en dan kan ZAD het niet trekken; de publicatiecontrole in `deploy.yml`
  ziet dat niet, want die kijkt ingelogd. Operations Manager zet een component na een mislukte pull
  uit; dat heft `zadctl deployment update-image` met dezelfde tag op, zodra het pakket publiek is.
  `fbs-demo-berichten-app` bestaat al en is publiek: de build van de simulator neemt die module via
  `-am` mee.
- **`gezondheidscontrole.sh` hiernaast** noemt beide componenten op `test`. Zolang ze daar nog niet
  staan, stopt een run zonder filter, op `test` of op `mpfm-w3h` vóór hij iets wijzigt. Draai hem
  tot de eerste uitrol naar `test` (na de merge naar main) per ander project, bijvoorbeeld
  `apply mpfb-8wh`. De health-check van de twee componenten staat al (hoofdstuk 2 en 3).
- **Geheugen.** `appmanager` en `berichtenapp` krijgen de projectdefault. Laat de eerste uitrol een dag draaien en stel
  de limiet bij op gemeten gebruik (`zadctl resource tune --dry-run`), zoals bij de andere
  componenten.

Daarna, voor een deployment `<d>`:

```bash
Z=rig.prd1.gn2.quattro.rijksapps.nl
payload() { python3 -c 'import base64,sys; p=sys.stdin.read().split(".")[1]; sys.stdout.buffer.write(base64.urlsafe_b64decode(p+"="*(-len(p)%4)))'; }

curl -s "https://appmanager-<d>-mpfm-w3h.$Z/q/health/ready"
curl -s "https://berichtenapp-<d>-mpfm-w3h.$Z/config.json"
curl -s "https://stelselregister-<d>-mpfs-rab.$Z/api/v1/stelseldocument" | payload | jq '.app_managers'
```

Het document hoort de App Manager te noemen met OIN `00000000000000001100` en dezelfde `x` en `y`
als de startregel van de App Manager:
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
