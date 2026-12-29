# Het magazijnportaal op ZAD

Naast elk demomagazijn draait zijn magazijnportaal: `magazijnportaala` naast `magazijna`,
`magazijnportaalb` naast `magazijnb`, in project `mpfm-w3h` ("magazijnen"). Het image is
`fbs-magazijnportaal`, gebouwd uit `services/beheerconsole` met `-Dbeheerconsole.portaal=magazijn`
(zie de README van de beheerconsole). Het stelselportaal blijft het component `beheerconsole` in
`fb-m6c` ([`beheerconsole.md`](beheerconsole.md)). Lokaal draait dezelfde opstelling in de
demo-stack ([`docs/demo-runbook.md`](../../../docs/demo-runbook.md), §5c), zonder de inlogmuur van
ZAD; het portaal logt zelf in bij een eigen Keycloak, zoals in hoofdstuk 2b.

Naast het magazijn, in hetzelfde project en dezelfde deployment: in productie draait een organisatie
haar portaal naast haar eigen magazijn, en zo kan het portaal de beheerpoort van zijn magazijn binnen
de deployment bereiken (`test-magazijna:28090`), zonder netwerkregel tussen projecten. Hoe een portaal
een dienst aanroept, beslist MinBZK/MijnOverheidZakelijk#1800.

Twee portalen en niet één: elk demomagazijn krijgt het zijne, zoals elke organisatie in productie.
Met hoofdstuk 2b weet elk portaal via `MAGAZIJN_OIN` bij welk magazijn het hoort; verder zijn ze gelijk
op de instellingen van hun eigen magazijn na. Elk heeft een geheugenlimiet van 384 Mi (een limiet, geen
meting), in `test` en in elke preview, en tot hoofdstuk 2b een oauth2-proxy: de kosten schalen met
twee JVM's maal (1 + het aantal open PR's).

Het portaal heeft nu de gedeelde schil, een startpagina, de wachtrij, de aansluiting, de afhankelijkheden, het wissen en de meldingen. Er stuurt nog geen
Alertmanager meldingen naartoe, dus die lijst blijft leeg. De wachtrij is hier nog niet ingericht: het
scherm zegt dat, en de start logt `WACHTRIJ_NIET_INGERICHT`. Voor de instellingen onder *Aansluiting*
geldt hetzelfde. Het vraagt per portaal
`MAGAZIJN_BEHEERPOORT_URL`, `BEHEERPORTAAL_TOKEN` en `FBS_BEHEERPOORT_TLS=podnetwerk`, en de laatste twee
ook bij het magazijn ([`docs/beheerportaal-api.md`](../../../docs/beheerportaal-api.md), hoofdstuk 1).
Het scherm *Handelingen* vraagt daarnaast bij het magazijn `BEHEERPORTAAL_OIDC_ISSUER` en
`BEHEERPORTAAL_OIDC_CLIENT_ID`, met de realm en de client van hoofdstuk 2b.
De afhankelijkheden en het wissen zijn hier ook nog niet ingericht; de schermen zeggen dat. Ze vragen
`BEHEERPORTAAL_PROMETHEUS_URL` en, voor de link, `BEHEERPORTAAL_GRAFANA_URL`
([`docs/beheerportaal-api.md`](../../../docs/beheerportaal-api.md), hoofdstuk 3 en 4).
Ook de aansluiting is hier nog niet ingericht (`STELSELREGISTER_NIET_INGERICHT` bij de start). Die vraagt
per portaal dezelfde vier instellingen als het stelselportaal: `STELSELREGISTER_URL`,
`STELSELDOCUMENT_UITGEVER_OIN`, `STELSELDOCUMENT_OMGEVING` en `STELSELDOCUMENT_ROOT_PEM`
([`beheerconsole.md`](beheerconsole.md)). Zet ze samen: met alleen het adres start het portaal niet.

Dit bestand is de eenmalige inrichting. **Doe hem voordat de PR die de componenten aan `deploy.yml`
toevoegt uit draft gaat**: een draft- of gestapelde PR rolt niet uit, dus de eerste run die de
componenten noemt, is de preview van die PR zodra hij ready for review naar `main` wijst. OM neemt
bij een uitrol alleen componenten over die in het project bestaan; zonder inrichting faalt dan
`preview-klaarzetten (magazijnen)` of `deploy-preview-magazijnen`, en na de merge
`deploy-test-magazijnen`. **Niet terwijl er een uitrol
loopt** (`gh run list --workflow "Deploy ZAD"`): OM vergrendelt op project.

`zadctl` heeft voor `mpfm-w3h` een `ZAD_API_KEY` nodig: een persoonlijk token van een lid van het
project (OM geeft sinds 2026-11 geen projectsleutels meer), uitgegeven na een step-up met 2FA en
bewaard in de `.env.zadctl` van een eigen map voor dit project.

De commando's in hoofdstuk 1 en 2 draaien met `--no-rollout`: de componenten staan nog in geen deployment,
dus een uitrol levert niets op en vergrendelt telkens het hele project, met `test`, `fsc-magazijna` en
elke preview. Ook een `project refresh` aan het eind is niet nodig: de eerste uitrol die de
componenten noemt, zet ze neer.

## Wat er staat

Ingericht op 2026-12-15, met deze stappen: `magazijnportaala` en `magazijnportaalb` in `mpfm-w3h`,
poorten 8093 en 28093, geheugenlimiet 384Mi, `HTTP_TLS_TERMINATION=mesh`, de health-check, het
publieke adres, `keycloak` en `authorization-wall`. Nog in geen deployment: de eerste uitrol die ze
noemt, zet ze neer. Hoofdstuk 2b (eigen inloggen, rollen, `MAGAZIJN_OIN`) is nog niet uitgevoerd.

## 1. De componenten

Twee keer hetzelfde, voor `a` en `b`. De beheerpoort (28093) gaat er nu al bij, voor meldingen van
Alertmanager later. De app-poort eerst: alleen die krijgt de publieke route.

Eerst een kaal component, dan de rest apart: `component add` met `--ports`, `--memory-limit` en `-e`
tegelijk gaf op 2026-12-15 een HTTP 500 (kenmerk `req-0c121888`), ook na herhalen.

```bash
for x in a b; do
  zadctl -p mpfm-w3h --no-rollout component add "magazijnportaal$x" --port 8093
  zadctl -p mpfm-w3h --no-rollout component update "magazijnportaal$x" --ports 8093 --ports 28093
  zadctl -p mpfm-w3h --no-rollout component update "magazijnportaal$x" --memory-limit 384Mi
  zadctl -p mpfm-w3h --no-rollout env add -c "magazijnportaal$x" HTTP_TLS_TERMINATION=mesh
done
```

De geheugenlimiet staat daarna in `rig-cluster-projects`, `projects/mpfm-w3h.yaml`, onder
`resources` van het component.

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
  zadctl -p mpfm-w3h --no-rollout service assign keycloak -c "magazijnportaal$x"
  zadctl -p mpfm-w3h --no-rollout service assign authorization-wall -c "magazijnportaal$x"
done
```

**Controleer de muur vóór ready for review.** `authorization-wall` neemt de koppeling met `keycloak`
niet altijd mee ([`README.md`](README.md), hoofdstuk 2, en hoofdstuk 10 voor de controle); zonder die koppeling komt er geen oauth2-proxy
en staat het portaal open op het internet. Daarom staat `keycloak` hierboven apart, en:

```bash
zadctl -p mpfm-w3h -o json component list | jq -e '
  [.[] | select(.component | startswith("magazijnportaal"))]
  | length == 2 and all(.services | any(. == "keycloak") and any(. == "authorization-wall"))'
# true en exitcode 0: beide portalen bestaan en hebben keycloak én authorization-wall
```

De probes staan ook in `gezondheidscontrole.sh` hiernaast. `keycloak` en het `restrict-access`-blok
staan al op het project, voor het demo-paneel, en bewust open voor iedereen met een rijksaccount
([`README.md`](README.md), "Wie er binnenkomt is een projectbrede keuze"). Een rol eisen kan daar dus
niet zonder ook de stakeholders van de demo buiten te sluiten.

## 2b. Inloggen, rollen en de OIN van het magazijn

Het portaal logt zelf in bij de realm van `mpfm-w3h` en leest de rollen uit het token, net als het
stelselportaal ([`beheerconsole.md`](beheerconsole.md), hoofdstuk 5). De rollen dragen de OIN van het
magazijn: `magazijn-<OIN>-meekijker`, `-beheerder` en `-logboekinzage`. Beide portalen delen de realm
met het demo-paneel; de OIN houdt ze uit elkaar, en een gebruiker kan rollen voor beide magazijnen
hebben.

**Vóór de eerste uitrol van de versie die zelf inlogt** (dus vóór die PR uit draft gaat): elk portaal
krijgt de OIN van zijn magazijn, en de versie die zelf inlogt start niet zonder. De rollen en de OIN
raken de huidige versie niet.

```bash
zadctl -p mpfm-w3h --no-rollout env add -c magazijnportaala MAGAZIJN_OIN=00000000000000100000   # RVO
zadctl -p mpfm-w3h --no-rollout env add -c magazijnportaalb MAGAZIJN_OIN=00000001823288444000   # Belastingdienst
zadctl -p mpfm-w3h --no-rollout service config set keycloak \
  --set 'restrict-access.enabled=false' --set 'realm-roles=[
  {name: magazijn-00000000000000100000-meekijker}, {name: magazijn-00000000000000100000-beheerder},
  {name: magazijn-00000000000000100000-logboekinzage},
  {name: magazijn-00000001823288444000-meekijker}, {name: magazijn-00000001823288444000-beheerder},
  {name: magazijn-00000001823288444000-logboekinzage}]'
```

De config van `keycloak` geldt voor het hele project, en `config set` schrijft hem in zijn geheel: een
veld dat je niet noemt, verdwijnt. Daarom staat `restrict-access.enabled=false` erbij; zonder dat blok
weigert de muur van het demo-paneel. Kijk eerst met `zadctl -p mpfm-w3h service config get keycloak`
wat er nog meer staat, en zet dat mee.

**Na de uitrol gaat de muur eraf**, volgens de stappen in [`beheerconsole.md`](beheerconsole.md),
hoofdstuk 5b: eerst
nagaan dat elke deployment de versie draait die zelf inlogt (ook de previews: een `unassign` geldt voor
het component, dus voor elke deployment), dan met de muur nog aan in de browser inloggen en uitloggen,
dan per portaal de muur eraf, met uitrol, en daarna de controle. Alleen bij de portalen: het
demo-paneel houdt zijn muur. Geen `project refresh`: die rolt ook alle andere wachtende wijzigingen in
het project uit.

```bash
zadctl -p mpfm-w3h service unassign authorization-wall -c magazijnportaala
# wacht tot die uitrol klaar is (zadctl task status <taak>): OM vergrendelt op project
zadctl -p mpfm-w3h service unassign authorization-wall -c magazijnportaalb
for D in test pr-<n>; do   # elke deployment: zadctl -p mpfm-w3h deployment list
  for x in a b; do
    curl -s -o /dev/null -w "$D magazijnportaal$x %{http_code} %{redirect_url}\n" "https://magazijnportaal$x-$D-mpfm-w3h.$Z/"
  done
done
# 302 naar keycloak.rijksapp.nl/realms/mpfm-w3h-odcn-production: het portaal logt zelf in.
# 403 met de inlogpagina: de muur staat nog, of de uitrol loopt; kijk zo opnieuw.
# 200: geen inloggen. Zet dan meteen de muur terug: zadctl -p mpfm-w3h service assign authorization-wall -c magazijnportaal<x>
```

De startregel van elk portaal noemt zijn rollen (`Beheerportaal: magazijn, rollen
magazijn-<OIN>-*`); controleer in de log dat a de OIN van RVO heeft en b die van de Belastingdienst.

**Gebruikersbeheer** gaat zoals bij het stelselportaal ([`beheerconsole.md`](beheerconsole.md),
"Gebruikersbeheer"), in de realm `mpfm-w3h-odcn-production` en met het beheeraccount van dit project:
een groep per magazijn en rol, bijvoorbeeld "RVO – beheerders" met `magazijn-00000000000000100000-beheerder`.
Een organisatie beheert haar mensen nog niet zelf: Keycloak kan beheerrechten alleen voor de hele
realm uitdelen, dus een beheerder van het ene magazijn zou ook de gebruikers van het andere kunnen
beheren.

## 3. Het ghcr-pakket

Het pakket `fbs-magazijnportaal` ontstaat bij de eerste build en is publiek, zoals elk nieuw pakket in
de organisatie. "Controleer de publicatie" in `build (beheerconsole)` haalt het anoniem op en vangt het
zodra dat niet zo is. Raakt een component na een pull-fout uitgeschakeld, hef dat dan op (met uitrol,
dus zonder `--no-rollout`) met `zadctl deployment update-image <deployment> -c magazijnportaal<x>
--image <dezelfde image>`.

## Controle

Na de eerste preview van de PR (`pr-<n>`) en na de eerste uitrol naar `test`:

```bash
Z=rig.prd1.gn2.quattro.rijksapps.nl
D=test   # of pr-<n>
for x in a b; do
  curl -s -o /dev/null -w "magazijnportaal$x %{http_code}\n" "https://magazijnportaal$x-$D-mpfm-w3h.$Z/"
done
# Met de muur (vóór hoofdstuk 2b): 403 met de inlogpagina. Na hoofdstuk 2b: 302 naar Keycloak.
# 200 zonder in te loggen: er staat niets voor. Na inloggen: "Beheer van het berichtenmagazijn".
```

**Geen uitrol en geen bewaking ziet het als een magazijnportaal niet gezond wordt**, niet bij de
eerste uitrol en niet bij latere. De magazijnen-uitrol wacht niet op gereedheid; de controle erna in
de preview kijkt alleen naar de uitvraag, en `deploy-test-magazijnen` heeft er geen. Het
statusdashboard (Gatus) kan niet langs het inloggen, net als bij `democonsole`. Dat is aanvaard
zolang het portaal alleen een startpagina en meldingen heeft. Kijk na de eerste uitrol zelf, ook in
het gerenderde manifest: `replicas: 1`, de verwachte tag en een geheugenlimiet van 384Mi. Een
auto-tune kan bij een nieuw component op een veel te lage limiet uitkomen; onderzoek dat met de gids
in [`docs/operations/zad-gitops.md`](../../../docs/operations/zad-gitops.md) of `/zad-debug`, en
verwijder de deployment in dit project nooit zonder die gids: `mpfm-w3h` heeft een database.

Een preview kloont `test`: env, poorten en health-check staan op het component en gaan mee, het image
geeft de uitrol zelf mee.
