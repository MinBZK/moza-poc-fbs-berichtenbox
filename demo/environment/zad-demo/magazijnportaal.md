# Het magazijnportaal op ZAD

Naast elk demomagazijn draait zijn magazijnportaal: `magazijnportaala` naast `magazijna`,
`magazijnportaalb` naast `magazijnb`, in project `mpfm-w3h` ("magazijnen"). Het image is
`fbs-magazijnportaal`, gebouwd uit `services/beheerconsole` met `-Dbeheerconsole.portaal=magazijn`
(zie de README van de beheerconsole). Het stelselportaal blijft het component `beheerconsole` in
`fb-m6c` ([`beheerconsole.md`](beheerconsole.md)).

Naast het magazijn, in hetzelfde project en dezelfde deployment: in productie draait een organisatie
haar portaal naast haar eigen magazijn, en zo bereikt het portaal straks de beheerpoort van zijn
magazijn binnen de deployment (`test-magazijna:28090`), zonder netwerkregel tussen projecten
(`docs/beheerportaal-api.md`, als dat besluit er is).

Het portaal heeft nu alleen de gedeelde schil, een startpagina en de meldingen. Er stuurt nog geen
Alertmanager meldingen naartoe, dus die lijst blijft leeg.

Dit bestand is de eenmalige inrichting. **Doe hem vóór de merge van de PR die de componenten aan
`deploy.yml` toevoegt**: OM neemt bij een uitrol alleen componenten over die in het project bestaan,
dus zonder inrichting faalt `deploy-test-magazijnen` en elke nieuwe preview. **Niet terwijl er een
uitrol loopt** (`gh run list --workflow "Deploy ZAD"`): OM vergrendelt op project.

`zadctl project use` wist de API-key van het actieve project uit `.env.zadctl`; werk vanuit een eigen
map (zie [`beheerconsole.md`](beheerconsole.md)).

## 1. De componenten

Twee keer hetzelfde, voor `a` en `b`. De beheerpoort (28093) gaat er nu al bij, voor meldingen van
Alertmanager later, met hetzelfde commando als bij de beheerconsole. De app-poort eerst: alleen die
krijgt de publieke route.

```bash
for x in a b; do
  zadctl -p mpfm-w3h component add "magazijnportaal$x" --port 8093 --memory-limit 384Mi \
    -e HTTP_TLS_TERMINATION=mesh
  zadctl -p mpfm-w3h component update "magazijnportaal$x" --ports 8093 --ports 28093
done
```

Het magazijnportaal vraagt geen stelselregister, OIN, omgeving of root: die horen bij het
stelselportaal. Zonder `MELDINGEN_TOKEN` logt het bij de start `MELDINGEN_ZONDER_TOKEN` en weigert het
elke melding; dat is in orde zolang er niemand meldingen stuurt.

## 2. Health-check, publiek adres en inlogmuur

```bash
for x in a b; do
  zadctl -p mpfm-w3h service config set health-check -c "magazijnportaal$x" \
    --set scheme=http --set port=8093 \
    --set liveness-path=/q/health/live --set readiness-path=/q/health/ready
  zadctl -p mpfm-w3h service assign publish-on-web -c "magazijnportaal$x"
  zadctl -p mpfm-w3h service assign authorization-wall -c "magazijnportaal$x"
done
```

De probes staan ook in `gezondheidscontrole.sh` hiernaast. `keycloak` en het `restrict-access`-blok
staan al op het project, voor het demo-paneel, en bewust open voor iedereen met een rijksaccount
([`README.md`](README.md), "Wie er binnenkomt is een projectbrede keuze"). Een rol eisen kan daar dus
niet zonder ook de stakeholders van de demo buiten te sluiten.

## 3. Het ghcr-pakket

**Het pakket `fbs-magazijnportaal` moet publiek zijn.** Het ontstaat bij de eerste build en begint
mogelijk privé; dan kan ZAD het niet ophalen en schakelt OM het component uit. Zet het op publiek en
hef de uitschakeling op met `zadctl deployment update-image <deployment> -c magazijnportaal<x>
--image <dezelfde image>`.

## Controle

Na de eerste uitrol naar `test`:

```bash
Z=rig.prd1.gn2.quattro.rijksapps.nl
for x in a b; do
  curl -s -o /dev/null -w "magazijnportaal$x %{http_code}\n" "https://magazijnportaal$x-test-mpfm-w3h.$Z/"
done
# 403 met de inlogpagina: de muur staat. Na inloggen: "Beheer van het berichtenmagazijn".
```

Een preview kloont `test`: env, poorten en health-check staan op het component en gaan mee, het image
geeft de uitrol zelf mee.
