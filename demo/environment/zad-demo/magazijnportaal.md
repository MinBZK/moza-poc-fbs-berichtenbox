# Het magazijnportaal op ZAD

Naast elk demomagazijn draait zijn magazijnportaal: `magazijnportaala` naast `magazijna`,
`magazijnportaalb` naast `magazijnb`, in project `mpfm-w3h` ("magazijnen"). Het image is
`fbs-magazijnportaal`, gebouwd uit `services/beheerconsole` met `-Dbeheerconsole.portaal=magazijn`
(zie de README van de beheerconsole). Het stelselportaal blijft het component `beheerconsole` in
`fb-m6c` ([`beheerconsole.md`](beheerconsole.md)).

Naast het magazijn, in hetzelfde project en dezelfde deployment: in productie draait een organisatie
haar portaal naast haar eigen magazijn, en zo kan het portaal de beheerpoort van zijn magazijn binnen
de deployment bereiken (`test-magazijna:28090`), zonder netwerkregel tussen projecten. Hoe een portaal
een dienst aanroept, beslist MinBZK/MijnOverheidZakelijk#1800.

Twee portalen en niet één: elk demomagazijn krijgt het zijne, zoals elke organisatie in productie.
Nu zijn ze nog gelijk, want ze weten niet bij welk magazijn ze horen; dat verschil komt met het
eerste magazijnscherm (#1802). Ze kosten elk 384 Mi en een oauth2-proxy, in `test` en in elke
preview.

Het portaal heeft nu alleen de gedeelde schil, een startpagina en de meldingen. Er stuurt nog geen
Alertmanager meldingen naartoe, dus die lijst blijft leeg.

Dit bestand is de eenmalige inrichting. **Doe hem voordat de PR die de componenten aan `deploy.yml`
toevoegt uit draft gaat**: een draft- of gestapelde PR rolt niet uit, dus de eerste run die de
componenten noemt, is de preview van die PR zodra hij ready for review naar `main` wijst. OM neemt
bij een uitrol alleen componenten over die in het project bestaan; zonder inrichting faalt dan
`deploy-preview-magazijnen`, en na de merge `deploy-test-magazijnen`. **Niet terwijl er een uitrol
loopt** (`gh run list --workflow "Deploy ZAD"`): OM vergrendelt op project.

`-p mpfm-w3h` vraagt een persoonlijk projecttoken van een lid van het project (sinds 2026-11 geeft OM
geen projectsleutels meer), aangemaakt met een step-up met 2FA en bewaard in de `.env.zadctl` van een
eigen map; `zadctl project use` wist de sleutel van het actieve project uit dat bestand. Zie
[`beheerconsole.md`](beheerconsole.md).

Alle commando's hieronder draaien met `--no-rollout`: de componenten staan nog in geen deployment,
dus een uitrol per commando levert niets op en vergrendelt telkens het hele project, met `test`,
`fsc-magazijna` en elke preview. Aan het eind één `project refresh`.

## 1. De componenten

Twee keer hetzelfde, voor `a` en `b`. De beheerpoort (28093) gaat er nu al bij, voor meldingen van
Alertmanager later. De app-poort eerst: alleen die krijgt de publieke route.

```bash
for x in a b; do
  zadctl -p mpfm-w3h --no-rollout component add "magazijnportaal$x" --ports 8093 --ports 28093 \
    --memory-limit 384Mi -e HTTP_TLS_TERMINATION=mesh
done
```

Het magazijnportaal vraagt geen stelselregister, OIN, omgeving of root: die horen bij het
stelselportaal. Zonder `MELDINGEN_TOKEN` logt het bij de start `MELDINGEN_ZONDER_TOKEN` en weigert het
elke melding; dat is in orde zolang er niemand meldingen stuurt.

## 2. Health-check, publiek adres en inlogmuur

```bash
for x in a b; do
  zadctl -p mpfm-w3h --no-rollout service config set health-check -c "magazijnportaal$x" \
    --set scheme=http --set port=8093 \
    --set liveness-path=/q/health/live --set readiness-path=/q/health/ready
  zadctl -p mpfm-w3h --no-rollout service assign publish-on-web -c "magazijnportaal$x"
  zadctl -p mpfm-w3h --no-rollout service assign authorization-wall -c "magazijnportaal$x"
done
zadctl -p mpfm-w3h project refresh
```

De probes staan ook in `gezondheidscontrole.sh` hiernaast. `keycloak` en het `restrict-access`-blok
staan al op het project, voor het demo-paneel, en bewust open voor iedereen met een rijksaccount
([`README.md`](README.md), "Wie er binnenkomt is een projectbrede keuze"). Een rol eisen kan daar dus
niet zonder ook de stakeholders van de demo buiten te sluiten.

## 3. Het ghcr-pakket

**Het pakket `fbs-magazijnportaal` moet publiek zijn.** Het ontstaat bij de eerste build en begint
mogelijk privé. Dan faalt die run al in `build (beheerconsole)`, bij "Controleer de publicatie", dat
de images anoniem ophaalt; de uitrol start niet. Zet het pakket op publiek en draai de mislukte jobs
opnieuw (`gh run rerun <id> --failed`). Raakt een component toch uitgeschakeld na een pull-fout, hef
dat dan op met `zadctl deployment update-image <deployment> -c magazijnportaal<x> --image <dezelfde
image>`.

## Controle

Na de eerste uitrol naar `test`:

```bash
Z=rig.prd1.gn2.quattro.rijksapps.nl
for x in a b; do
  curl -s -o /dev/null -w "magazijnportaal$x %{http_code}\n" "https://magazijnportaal$x-test-mpfm-w3h.$Z/"
done
# 403 met de inlogpagina: de muur staat. Na inloggen: "Beheer van het berichtenmagazijn".
```

**De uitrol zelf ziet het niet als een magazijnportaal niet gezond wordt.** De magazijnen-uitrol
wacht niet op gereedheid, en de controle erna kijkt alleen naar de uitvraag. Kijk na de eerste
uitrol dus zelf, ook in het gerenderde manifest: `replicas: 1`, de verwachte tag en een
geheugenlimiet van 384Mi (een auto-tune kan bij een nieuw component op 25Mi uitkomen; zie
[`docs/operations/zad-gitops.md`](../../../docs/operations/zad-gitops.md)).

Een preview kloont `test`: env, poorten en health-check staan op het component en gaan mee, het image
geeft de uitrol zelf mee.
