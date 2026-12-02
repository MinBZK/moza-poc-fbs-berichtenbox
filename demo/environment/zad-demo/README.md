# De demo-console op ZAD

De demo draait op de keten die al op ZAD staat: de bestaande uitvraag, de twee magazijnen en de
externe stubs. Dit bestand beschrijft de **eenmalige creatie** van de componenten die daar in het
magazijnen-project `mpfm-w3h` bijkomen — `democonsole`, vier Toxiproxy's verdeeld over `mpfb-8wh` en
`mpfpsm-lcl`, en in §7 `demopersonas` en `proeftuin`. De doorlopende image-tag-updates lopen daarna
via `deploy-test-magazijnen` en `deploy-preview-magazijnen` in `.github/workflows/deploy.yml`, dat de
componentenlijst per project bijhoudt.

De magazijn-simulator heeft een eigen runbook met een eigen status: `magazijn-simulator.md` ernaast.
Dat bestand is de bron voor wat er van de simulator wél en niet staat; dit bestand doet daar geen
uitspraak over.

FSC voor Burgers (App Manager en Berichten-app, componenten `appmanager` en `berichtenapp`) heeft er
ook een: `fsc-voor-burgers.md`.

Waarom de console in `mpfm-w3h` woont en niet in een eigen deployment staat in
`docs/plans/2026-08-26-demo-op-zad-design.md`. Kort: `postgresql-database` is deployment-gebonden,
dus alleen een component ín dezelfde deployment als de magazijnen erft hun database-secret — en dat
secret is wat de legen-knop mogelijk maakt.

## Waarom dit handwerk is

**Poorten en diensten passen alleen bij het aanmaken** van een component, niet bij een re-POST op
een bestaand component. Die twee moeten dus in één keer goed staan; daarna draagt de deploy-workflow
alleen nog `name` + `image`.

**Aliassen en omgevingsvariabelen zijn wél los bij te werken**, met `zadctl alias add`/`set` en
`zadctl env add`/`set` op een bestaand component. Een vertypte alias kost dus geen hercreatie. Dit
runbook doet dat op meerdere plekken, en `proeftuin-component.sh` is er helemaal op gebouwd.

### Als een component uitstaat

Moeten poorten of diensten toch bijgesteld worden, of staat een component na een ImagePullBackOff
door Operations Manager uitgeschakeld, dan gaat het om twee heel verschillende handelingen — en de
tweede is destructief:

- **`zadctl component remove` + opnieuw aanmaken** is de route voor foute poorten of diensten. Het
  component draagt geen attachments, maar wél zijn `user-env-vars`: je raakt daarmee alles kwijt wat
  stap 3, stap 5 en `magazijn-simulator.md` §4 hebben gezet — inclusief `REDIS_PASSWORD`, dat via de
  API niet terug te lezen is. Noteer die waarden dus vóór je verwijdert.
- **De deployment verwijderen en opnieuw upserten** (`DELETE /api/v2/projects/{p}/{d}` — let op: het
  korte pad, zónder `/deployments/` — gevolgd door `POST /api/v2/projects/{p}/:upsert-deployment`) is
  de enige route die een door OM uitgeschakeld component reactiveert; `:refresh`, `deployment
  update-image` en "herverwerken" in de UI verhogen `replicas` niet.

  > **DESTRUCTIEF.** Die `DELETE` draait Argo `prune` + `Delete` en, voor elk project met de
  > `postgresql-database`-dienst, `database_cleanup`. In `mpfm-w3h` is daarmee de database weg die
  > `magazijna`, `magazijnb`, `magazijnsimulator` en `democonsole` delen — de hele gevulde demo. Doe
  > dit nooit tegen `test` zonder dat iemand meekijkt; tegen een preview is het goedkoop, want die
  > kloont bij het aanmaken opnieuw van `test`.

## Vooraf

```bash
zadctl login                 # SSO; de ZAD_API_KEY_*-secrets zijn niet lokaal leesbaar
zadctl project use mpfm-w3h  # schrijft .env.zadctl (0600, gitignored) in de werkmap
```

**Draai dit runbook vanuit de repository-root.** De commando's hieronder verwijzen naar
`.github/scripts/…` en `demo/environment/zad-demo/…`, dus alleen daar kloppen de paden — en
`.env.zadctl` wordt uitsluitend in de werkmap van dat moment gelezen, dus log ook vanuit de root in.
Zet `--dry-run` achter elk `zadctl`-commando om eerst de request te zien zonder iets te versturen.

**De drie API-sleutels.** Stap 5 en stap 6 praten rechtstreeks met de Operations-Manager-API, en die
gebruikt een sleutel per project in plaats van je SSO-sessie. Ze staan als
`ZAD_API_KEY_UITVRAAG`, `ZAD_API_KEY_MAGAZIJNEN` en `ZAD_API_KEY_PROFIEL` in de GitHub-secrets van
deze repository en zijn daar niet uit te lezen; vraag ze op bij iemand met OM-beheerrechten. Zet ze
vóór je aan stap 5 begint, zodat een lege waarde niet stilletjes een 401 oplevert:

```bash
export SLEUTEL_UITVRAAG=...    # mpfb-8wh
export SLEUTEL_MAGAZIJNEN=...  # mpfm-w3h
export SLEUTEL_PROFIEL=...     # mpfpsm-lcl

: "${SLEUTEL_UITVRAAG:?zet de drie sleutels eerst}" "${SLEUTEL_MAGAZIJNEN:?}" "${SLEUTEL_PROFIEL:?}"
```

## 1. Keycloak en de authorization-wall

`authorization-wall` zet een oauth2-proxy-sidecar vóór het component; bezoekers loggen in met hun
rijksaccount. De dienst noemt zelf drie voorwaarden (`zadctl service describe authorization-wall`):
`publish-on-web`, `keycloak`, en een `restrict-access`-blok op die Keycloak. De eerste twee worden
volgens de beschrijving automatisch meegeselecteerd; selecteer ze desnoods expliciet:

```bash
zadctl service add keycloak
zadctl service add authorization-wall
```

`restrict-access` is de enige inhoudelijke keuze: laat je iedereen met een rijksaccount binnen, of
alleen wie een rol draagt? Voor een demo die stakeholders zelf moeten kunnen openen is het eerste
het uitgangspunt:

```bash
zadctl service config set keycloak --set 'restrict-access.enabled=false'
```

Wil je het wél beperken, zet dan `restrict-access.enabled=true` met een `restrict-access.realm-role`
en deel die rol uit in Keycloak.

Let op dat elke uitrol van de deployment iedereen uitlogt: OM genereert het cookie-geheim van de
proxy (`<deployment>-<component>-oauth2-cookie`) bij iedere rendering opnieuw, waarna de herstarte
proxy geen enkele bestaande sessiecookie meer kan lezen. Dat staat upstream open als
[RIG-Cluster#153](https://github.com/RijksICTGilde/RIG-Cluster/issues/153) punt B; de dienst zelf
kent maar één instelling (`banner`), dus tot die tijd valt er hier niets aan te draaien. De pagina's
van de console vangen het op — zie `inlogmuur.js` — en sturen de bezoeker langs de aanmelding terug.

## 2. Het component aanmaken

De aliassen hieronder gebruiken `$DEPLOYMENT_NAME` en de platformvariabelen van de
`postgresql-database`-dienst. Enkele aanhalingstekens zijn nodig: de shell mag de `$` niet
uitbreiden, ZAD doet dat bij het uitrollen.

`UITVRAAG_URL` roept de console zelf server-side aan voor de ontdubbeling-webhook. Het is het
publieke adres: de uitvraag staat in een ánder project, dus cluster-interne DNS is er niet zonder
netwerkregel, en die noemt een vaste deployment en volgt dus geen preview. Over de publieke ingress
klopt het adres in elke deployment.

```bash
zadctl component add democonsole \
  --image ghcr.io/minbzk/fbs-demo-console:main-<sha7> \
  --deployment test \
  --port 8095 \
  --service postgresql-database \
  --service publish-on-web \
  --service authorization-wall \
  --aliases '
MAGAZIJN_A_URL: http://$DEPLOYMENT_NAME-magazijna:8090
MAGAZIJN_B_URL: http://$DEPLOYMENT_NAME-magazijnb:8090
MAGAZIJN_A_DB_URL: jdbc:postgresql://$DATABASE_SERVER_HOST:5432/$DATABASE_DB
MAGAZIJN_A_DB_USER: $DATABASE_SERVER_USER
MAGAZIJN_A_DB_PASSWORD: $DATABASE_PASSWORD
MAGAZIJN_B_DB_URL: jdbc:postgresql://$DATABASE_SERVER_HOST:5432/$DATABASE_DB
MAGAZIJN_B_DB_USER: $DATABASE_SERVER_USER
MAGAZIJN_B_DB_PASSWORD: $DATABASE_PASSWORD
UITVRAAG_URL: https://uitvraag-$DEPLOYMENT_NAME-mpfb-8wh.rig.prd1.gn2.quattro.rijksapps.nl
BEREIKBAARHEID_PERSONADIENST_URL: http://$DEPLOYMENT_NAME-demopersonas:8098
'
```

`BEREIKBAARHEID_PERSONADIENST_URL` is alleen voor de chip *componenten*: de console roept de
personadienst verder nergens aan en heeft dus geen adres om op terug te vallen. Zonder deze regel
staat de personadienst in het paneel op onbereikbaar, ook als hij draait.

Kies een tag die echt bestaat: `deploy.yml` pusht `main-<sha7>` en `pr-<n>-<sha7>`, nooit een kale
`:main`. De eerstvolgende merge naar main werkt hem alsnog bij.

**Bind daarna `keycloak` óók aan het component.** `authorization-wall` noemt `keycloak` bij zijn
voorwaarden, maar `--service authorization-wall` trekt de binding op het component niet mee: de
dienst wordt wél op projectniveau geselecteerd, en daar blijft het bij. Zonder deze stap rendert
er geen oauth2-proxy-sidecar en **staat het paneel open op het internet**, met de legen-knop erop.

```bash
zadctl service assign keycloak -c democonsole
```

Controleer het meteen, en niet pas bij de verificatie:

```bash
curl -sS -o /dev/null -w '%{http_code}\n' https://democonsole-test-mpfm-w3h.rig.prd1.gn2.quattro.rijksapps.nl/
```

`403` is goed: dat is de muur. `200` betekent dat hij er niet staat — bind dan `keycloak` alsnog, of
haal `publish-on-web` van het component tot het klopt.

Krijg je `000` of `404`, dan is er nog niets uitgerold: de ingress ontstaat pas bij stap 8. Dat zegt
dus niets over de muur; kom hier na die stap op terug. Krijg je `502` of `503`, dan staat de ingress
wel maar draait er geen pod — controleer `replicas` in het gerenderde manifest (stap 0 van
`verify-zad.md`).

**Elk nieuw component krijgt hier ook zijn gezondheidscontrole.** Laat je de `health-check`-dienst
weg, dan controleert Kubernetes het component met een blinde TCP-connect op zijn eerste poort — en
dat is een keuze die je dan niet gemaakt hebt. Zet het component in de tabel van hoofdstuk 9, en
draai het script daar; ook "een TCP-probe volstaat" hoort daar als regel te staan.

## 3. De omgevingsvariabelen die geen alias kunnen zijn

```bash
zadctl env add -c democonsole \
  MAGAZIJN_A_DB_SCHEMA=<schema van magazijna> \
  MAGAZIJN_B_DB_SCHEMA=<schema van magazijnb> \
  SESSIECACHE_BEREIKBAAR=false \
  SIMULATOR_BEREIKBAAR=false \
  MAGAZIJN_SIMULATOR_BEHEER_TOKEN= \
  TOXIPROXY_PROFIEL_URL= \
  TOXIPROXY_NOTIFICATIE_URL= \
  TOXIPROXY_AANMELD_URL= \
  TOXIPROXY_REDIS_URL= \
  TOXIPROXY_MAGAZIJN_A_URL= \
  TOXIPROXY_MAGAZIJN_B_URL=
```

**De twee schema's moeten exact gelijk zijn aan de `DB_SCHEMA` van `magazijna` respectievelijk
`magazijnb` in dezelfde deployment.** Lees ze af met `zadctl env list -c magazijna`. Wijken ze af,
dan leegt de console een leeg schema en meldt nul verwijderde berichten zónder te klagen — stap 4
van `verify-zad.md` is er om dat te vangen.

De zes lege `TOXIPROXY_*`-waarden schakelen de storingsknoppen uit: het paneel leest
`GET /api/demo/omgeving` en laat een knop weg zodra zijn proxy niet geconfigureerd is. Stap 6 vult er
vier van in zodra de Toxiproxy-componenten staan; de twee magazijn-proxies blijven leeg, want er
bestaan op ZAD geen `toxiproxy-magazijn*`-componenten. Lokaal houden A en B hun proxy wél — zij
dragen het aanleveren, de bijlagen, de notificatie-outbox en FSC, en dat zit niet in de simulator.

`SESSIECACHE_BEREIKBAAR=false` doet hetzelfde voor de cache-verval-knop; stap 5 zet hem aan zodra
het verkeer naar de sessiecache openstaat. `SIMULATOR_BEREIKBAAR=false` idem voor de groep
"Gesimuleerde magazijnen"; `magazijn-simulator.md` §4 zet hem aan. Beide móeten hier expliciet
gezet worden: de defaults in de console zijn `true` respectievelijk een leeg token, en die
combinatie levert zichtbare knoppen op die elk een 401 geven.

## 4. CORS op de uitvraag

De berichtenbox van de proeftuin hoort erop, al zet zijn nginx het API-verkeer server-side door.
Een browser stuurt bij elke schrijf-request (PATCH, zoals een bericht uit zijn map halen) zijn eigen
origin mee, de proxy geeft die door, en voor de uitvraag is dat een vreemde origin: zonder de
proeftuin in de regex een `403 CORS Rejected - Invalid origin` zonder body. Lezen merkt er niets
van, omdat een browser bij een GET naar zijn eigen origin geen `Origin` stuurt.

Hetzelfde geldt voor de previews van de proeftuin in hun eigen repository (`proef-pr<n>-…` in
project `pm-5sj`): die wijzen naar de uitvraag van `test`, zodat hun werk tegen onze keten te
bekijken is. Hun overige deployments (`poc`, `gebruikersonderzoek`, `release-…`) staan er bewust
niet op.

De console hoort er niet op: het paneel roept de uitvraag niet vanuit de browser aan, alleen
server-side voor de ontdubbeling.

Elke deployment heeft een eigen origin (`proeftuin-test-…`, `proeftuin-pr-<n>-…`), en previews
komen en gaan. Eén regex dekt ze allemaal; Quarkus leest een waarde tussen schuine strepen als
reguliere expressie. In het uitvraag-project:

```bash
zadctl -p mpfb-8wh env add -c uitvraag \
  QUARKUS_HTTP_CORS_ENABLED=true \
  'QUARKUS_HTTP_CORS_ORIGINS=/https://(proeftuin-[a-z0-9-]+-mpfm-w3h|proef-pr[0-9]+-pm-5sj)[.]rig[.]prd1[.]gn2[.]quattro[.]rijksapps[.]nl/'
```

Bestaat de waarde al, gebruik dan `env set` in plaats van `env add`.

**Geen backslashes in die waarde.** Een geëscapete variant
(`https:\/\/proeftuin-…\.rig\.…`) laat de SOPS-stap van Operations Manager falen op
`uitvraag-user-secret.to-sops.yaml`, en dan blokkeert élke uitrol van dit project tot de waarde
terug is. Een punt staat daarom als `[.]`: een kale punt matcht elk teken, en dan valt ook
`proeftuin-x-mpfm-w3h-rig-prd1-gn2-quattro-rijksapps.nl` eronder, een domein dat iedereen kan
registreren. Om dezelfde reden staat er `[a-z0-9-]+` en geen `.+`.

Methods en headers blijven ongezet; Quarkus spiegelt die uit het preflight-verzoek, zoals compose
het lokaal ook doet. De property heet `quarkus.http.cors.enabled` en niet `quarkus.http.cors`.

Controleer het met een preflight, en toets meteen dat het géén wildcard werd: alleen de proeftuin
krijgt een `access-control-allow-origin` terug, de console en `kwaadaardig.example` melden
"geweigerd".

Toets daarbij eerst de HTTP-status en pas daarna de header. Quarkus weigert een preflight met
`403`; alleen díe status, zonder `access-control-allow-origin`, telt als geweigerd. Elke andere
fout zegt niets: een dode uitvraag of een ingress die `502` geeft, zou anders lezen als de
geslaagde weigering die je voor `kwaadaardig.example` wilt zien. De proeftuin vooraan is de
controle dat de uitvraag leeft:

```bash
for o in https://proeftuin-test-mpfm-w3h.rig.prd1.gn2.quattro.rijksapps.nl https://democonsole-test-mpfm-w3h.rig.prd1.gn2.quattro.rijksapps.nl https://kwaadaardig.example; do
  antwoord=$(curl -sS -o /dev/null -D - -w 'STATUS=%{http_code}\n' \
    -X OPTIONS -H "Origin: $o" -H 'Access-Control-Request-Method: GET' \
    https://uitvraag-test-mpfb-8wh.rig.prd1.gn2.quattro.rijksapps.nl/api/v1/berichten) || {
      echo "geen antwoord van de uitvraag — deze toets zegt niets over CORS"; continue; }

  case "$antwoord" in
    *STATUS=200*|*STATUS=204*) ;;
    *STATUS=403*)
      printf '%s' "$antwoord" | grep -qi '^access-control-allow-origin:' \
        || { echo "geweigerd: $o"; continue; } ;;
    *) echo "onverwachte status voor $o; deze toets zegt niets:"; printf '%s\n' "$antwoord" | tail -2; continue ;;
  esac

  printf '%s' "$antwoord" | grep -i '^access-control-allow-origin:' || echo "geweigerd: $o"
done
```

## 5. De sessiecache openzetten

De cache-verval-knop wist de sessies in Redis, en Redis staat in `mpfb-8wh` terwijl de console in
`mpfm-w3h` woont. Cluster-intern verkeer tussen projecten bestaat alleen met een
`cross-domain-access`-regel, en zo'n regel noemt altijd één concrete peer-deployment — blijft die
open, dan slaat Operations Manager hem bij het genereren over.

Daarom: de regel zelf één keer op projectniveau **zonder** peer-deployment, en per deployment een
patch die hem invult. Voor `test` doe je dat hier met de hand; voor previews doet `deploy.yml` het
met `.github/scripts/cross-domain-preview.sh`, via `preview-klaarzetten.sh`. Opruimen hoeft niet
apart: de ingevulde regels staan in de projectspec onder de deployment, en verdwijnen met hem.

De ontvanger beslist, dus beide projecten dragen een regel — één kant alleen zet niets open.

Gebruik hiervoor de helper hieronder, en niet een kale `curl`. De reden staat in
`.github/scripts/cross-domain-preview.sh`, dat dezelfde API aanroept: de OM-API antwoordt op een
aangenomen verzoek met 202 en een taak-id, dus een `curl` zonder `-f` én zonder controle op dat id
eindigt met 0 bij een 401, een 404 én bij een foutmelding die als HTTP 200 terugkomt. Je ziet dan
een regel die er nooit komt — en dat merk je pas als iemand tijdens een demo op de knop drukt.

```bash
API=https://operations-manager.rig.prd1.gn2.quattro.rijksapps.nl/api

patch_regel() {  # project, sleutel, richting, json-body
  local antwoord
  antwoord=$(curl -sS --fail-with-body -X PATCH -H "X-API-Key: $2" \
    -H 'Content-Type: application/json' \
    "$API/v2/projects/$1/services/cross-domain-access/config/project/$3" -d "$4") || {
      echo "PATCH $3 op $1 geweigerd: $antwoord" >&2
      return 1
    }

  printf '%s' "$antwoord" | grep -q '"task_id"' || {
    echo "geen taak-id in het antwoord van $1/$3 — dat is een foutmelding met HTTP 200: $antwoord" >&2
    return 1
  }
}

# mpfb-8wh: hier staat Redis, dus hier hoort de inbound-regel.
patch_regel mpfb-8wh "$SLEUTEL_UITVRAAG" inbound \
  '{"add":[{"name":"democonsole-naar-redis","to":{"component":"redis","port":6379},"from":{"project":"mpfm-w3h","component":"democonsole"}}]}'

# mpfm-w3h: hier staat de console, dus hier hoort de outbound-regel.
patch_regel mpfm-w3h "$SLEUTEL_MAGAZIJNEN" outbound \
  '{"add":[{"name":"democonsole-naar-redis","from":{"component":"democonsole"},"to":{"project":"mpfb-8wh","component":"redis","port":6379}}]}'
```

`zadctl service config set cross-domain-access` kan dit niet: dat is een PUT over de héle
configuratie en zou de bestaande regels overschrijven. De `PATCH …/inbound` en `…/outbound`
hierboven zijn add/remove per regelnaam.

Die twee projectregels moeten er staan vóór een deployment ze invult. Operations Manager laat het
genereren namelijk nooit falen op een kapotte regel: een deployment-patch zonder projectregel wordt
een regel op zichzelf, mist component en poort, en verdwijnt met een waarschuwing in de log. De API
accepteert de patch wel. Het script hieronder controleert daarom eerst of de projectregel bestaat —
anders zou het groen melden over een netwerkregel die er nooit komt.

Daarna de invulling voor `test`, met hetzelfde script dat CI voor previews gebruikt:

```bash
ZAD_API_KEY=$SLEUTEL_UITVRAAG   .github/scripts/cross-domain-preview.sh zet mpfb-8wh test inbound  democonsole-naar-redis
ZAD_API_KEY=$SLEUTEL_MAGAZIJNEN .github/scripts/cross-domain-preview.sh zet mpfm-w3h test outbound democonsole-naar-redis
```

En de console erheen wijzen. Het adres is cross-namespace, dus met de volledige servicenaam; de
namespace van een project is zijn eigen naam met het cluster-voorvoegsel ervoor:

```bash
zadctl alias add -c democonsole \
  'REDIS_HOSTS=redis://$DEPLOYMENT_NAME-redis.rig-prd-mpfb-8wh.svc.cluster.local:6379'
zadctl env set -c democonsole SESSIECACHE_BEREIKBAAR=true
```

Zonder die laatste regel blijft het paneel de knop verbergen, ook al werkt hij dan.

**En het wachtwoord.** De Redis op ZAD eist er een; zonder komt de verbinding er wél doorheen — de
netwerkregel doet zijn werk — maar antwoordt Redis `NOAUTH Authentication required` op de eerste
opdracht. Dat is een fout die pas bij een druk op de knop verschijnt.

De waarde staat in de `user-env-vars` van `uitvraag` in `mpfb-8wh` en is via de API niet te lezen
(`(set, not returned by the API)`). Haal hem uit de Operations-Manager-UI — project `mpfb-8wh`,
component `uitvraag`, sectie *user-env-vars* — en zet dezelfde waarde hier:

```bash
zadctl env add -c democonsole REDIS_PASSWORD=<dezelfde waarde als bij uitvraag>
```

Loopt die waarde ooit uiteen met die van de uitvraag, dan faalt alleen deze knop, en pas op het
moment dat iemand hem gebruikt.

## 6. De storingsknoppen

Vier stromen lopen op ZAD langs een eigen Toxiproxy: `profiel` en `notificatie` in `mpfpsm-lcl`,
`aanmeld` en `redis` in `mpfb-8wh`. Elke proxy staat in dezelfde deployment als zijn upstream, zodat
een preview zijn eigen stubs aanspreekt en niet die van `test`.

Er komt géén `proxies.json` mee. De inhoud van een attachment wordt ongewijzigd gemount, dus zo'n
bestand zou in elke preview naar de upstream van `test` wijzen — en dat is de stilste faalwijze die
er is. De console maakt de proxies daarom zelf aan via de admin-API, met een upstream uit een alias;
aliassen kennen `$DEPLOYMENT_NAME` wél. Hij herhaalt dat elke dertig seconden, want Toxiproxy houdt
zijn proxies in het geheugen en verliest ze bij een herstart — en hij vergelijkt daarbij: een proxy
die naar de verkeerde upstream of poort wijst wordt opnieuw gebouwd. Zo blijft een bijgestelde alias
niet hangen achter een pod die toevallig bleef draaien. Wat klopt blijft ongemoeid, ook een bewust
uitgezette proxy.

### Twee poorten per component

Een component publiceert één ingress, maar het mág meer poorten dragen: `service.yaml.jinja` zet elke
poort ná de eerste als extra Service-poort, en de Ingress pakt alleen de eerste. Zo draagt de eerste
poort de stroom (publiek, TLS door de router) en blijft 8474 — de admin-API — cluster-intern, alleen
bereikbaar via de netwerkregel hieronder.

De volgorde is dus niet vrij: de listen-poort eerst, 8474 daarna.

| Component | Project | `--ports` | `publish-on-web` | Upstream |
|---|---|---|---|---|
| `toxiproxy-profiel` | `mpfpsm-lcl` | 18089, 8474 | ja | `$DEPLOYMENT_NAME-profiel:8080` |
| `toxiproxy-notificatie` | `mpfpsm-lcl` | 18084, 8474 | ja | `$DEPLOYMENT_NAME-notificatie:8080` |
| `toxiproxy-aanmeld` | `mpfb-8wh` | 18086, 8474 | ja | `$DEPLOYMENT_NAME-uitvraag:8086` |
| `toxiproxy-redis` | `mpfb-8wh` | 16379, 8474 | nee | `$DEPLOYMENT_NAME-redis:6379` |

De drie ingressen zijn geen luxe. Het magazijn weigert buiten dev een downstream die geen `https`
draagt of die op een intern adres uitkomt (`DownstreamClient.valideerUrl`: TLS-eis uit BIO 13.2.1
plus de SSRF-blocklist). `aanmeld` en `notificatie` móéten dus over de publieke ingress, en dan is
`profiel` ernaast houden eenvoudiger dan één stroom apart bedraden. `toxiproxy-redis` heeft er geen
nodig: hij staat in dezelfde deployment als de uitvraag, en dáár laat de tenant-baseline het verkeer
al toe.

### De probe moet naar 8474, niet naar de stroom

Zonder de `health-check`-dienst probeert Kubernetes een component op zijn eerste inbound-poort, met
een TCP-probe. Precies die poort sluit Toxiproxy zodra je een proxy uitzet — dus ongeveer anderhalve
minuut na een druk op "uit" zou de pod herstarten, mét verlies van álle proxies. De knop zou zichzelf
ongedaan maken en de keten meenemen.

Richt de probe daarom op de admin-API, die altijd staat:

```bash
zadctl service assign health-check -c toxiproxy-profiel
zadctl service config set health-check -c toxiproxy-profiel \
  --set scheme=http --set port=8474 --set liveness-path=/version --set readiness-path=/version
```

Readiness op 8474 is precies goed: de pod blijft `Ready` terwijl de stroom dicht is, dus de router
antwoordt een 503 en het magazijn ziet een dienst die wegviel — wat de demo wil laten zien.

Hoofdstuk 9 draagt deze keuze samen met die van alle andere componenten; het script daar zet ze
opnieuw wanneer een component herschapen is.

### De vier componenten aanmaken

Toxiproxy start met zijn eigen default-`CMD` (`-host=0.0.0.0`) prima op met nul proxies. Er is dus
geen startcommando nodig, en dat scheelt het UI-handwerk dat een hercreatie niet overleeft.

**Het image wordt op de amd64-child gepind, niet op de tag.** De ZAD-mirror geeft op
`rcr.rijksapps.nl/ghcr-rig/shopify/toxiproxy:2.12.0` een HTTP 500: de manifest list van Toxiproxy
draagt `linux/arm/v6` twee keer met dezelfde digest, en de Quay-pull-through-cache schendt daarop een
unique constraint. Een child is een gewoon manifest zónder kinderen, dus daar struikelt hij niet
over. `TOXIPROXY_IMAGE` in `deploy.yml` draagt de volledige verwijzing; de tag staat er alleen bij
zodat `pin-consistency.yml` hem aan `compose.yaml` kan binden.

```bash
# Dezelfde waarde als TOXIPROXY_IMAGE in deploy.yml; die is de bron.
TOXIPROXY_IMAGE='ghcr.io/shopify/toxiproxy:2.13.0@sha256:9941f0357759e6c9bfe0ad45e20c415100505113da0f5c436cfd0a4d27579fdc'

for c in profiel:18089 notificatie:18084; do
  naam=toxiproxy-${c%%:*}
  zadctl -p mpfpsm-lcl component add "$naam" \
    --image "$TOXIPROXY_IMAGE" \
    --deployment test \
    --ports "${c##*:}" --ports 8474 \
    --service publish-on-web \
    --service health-check
  zadctl -p mpfpsm-lcl service config set health-check -c "$naam" \
    --set scheme=http --set port=8474 --set liveness-path=/version --set readiness-path=/version
done

for c in aanmeld:18086; do
  naam=toxiproxy-${c%%:*}
  zadctl -p mpfb-8wh component add "$naam" \
    --image "$TOXIPROXY_IMAGE" \
    --deployment test \
    --ports "${c##*:}" --ports 8474 \
    --service publish-on-web \
    --service health-check
  zadctl -p mpfb-8wh service config set health-check -c "$naam" \
    --set scheme=http --set port=8474 --set liveness-path=/version --set readiness-path=/version
done

zadctl -p mpfb-8wh component add toxiproxy-redis \
  --image "$TOXIPROXY_IMAGE" \
  --deployment test \
  --ports 16379 --ports 8474 \
  --service health-check
zadctl -p mpfb-8wh service config set health-check -c toxiproxy-redis \
  --set scheme=http --set port=8474 --set liveness-path=/version --set readiness-path=/version
```

`pin-consistency.yml` houdt de tag in `deploy.yml` gelijk aan die in `compose.yaml`; de digest
ernaast beweegt bij een versiebump mee, en `deploy.yml` legt uit hoe je hem opzoekt. De verwijzing in
de OM-projectspec valt buiten die guard (andere repository, net als bij Redis), maar die beweegt
vanzelf mee met elke uitrol.

Alleen amd64: ZAD draait daarop. `compose.yaml` houdt bewust de multi-arch-tag, zodat de demo lokaal
ook op arm werkt.

Haalt upstream de dubbele child weg, of komt de Quay-dedupe (PROJQUAY-10068) in een release, dan kan
de digest weg en volstaat de tag.

### De netwerkregels voor de admin-API's

Vier hops, dus vier regels — één regel opent één poort op één component bij één peer. Elke regel
draagt twee kanten: de ontvanger beslist, dus één kant alleen zet niets open.

Beide helpers gaan door `patch_regel` uit stap 5 — draai die shell-functie en de `API`-variabele
dus eerst, zodat een geweigerde of stil mislukte patch hier net zo hard opvalt:

```bash
inbound() {  # project, sleutel, regel, component
  patch_regel "$1" "$2" inbound \
    "{\"add\":[{\"name\":\"$3\",\"to\":{\"component\":\"$4\",\"port\":8474},\"from\":{\"project\":\"mpfm-w3h\",\"component\":\"democonsole\"}}]}"
}

outbound() {  # project van de peer, regel, component
  patch_regel mpfm-w3h "$SLEUTEL_MAGAZIJNEN" outbound \
    "{\"add\":[{\"name\":\"$2\",\"from\":{\"component\":\"democonsole\"},\"to\":{\"project\":\"$1\",\"component\":\"$3\",\"port\":8474}}]}"
}

inbound mpfpsm-lcl "$SLEUTEL_PROFIEL"  democonsole-naar-toxiproxy-profiel     toxiproxy-profiel
inbound mpfpsm-lcl "$SLEUTEL_PROFIEL"  democonsole-naar-toxiproxy-notificatie toxiproxy-notificatie
inbound mpfb-8wh   "$SLEUTEL_UITVRAAG" democonsole-naar-toxiproxy-aanmeld     toxiproxy-aanmeld
inbound mpfb-8wh   "$SLEUTEL_UITVRAAG" democonsole-naar-toxiproxy-redis       toxiproxy-redis

outbound mpfpsm-lcl democonsole-naar-toxiproxy-profiel     toxiproxy-profiel
outbound mpfpsm-lcl democonsole-naar-toxiproxy-notificatie toxiproxy-notificatie
outbound mpfb-8wh   democonsole-naar-toxiproxy-aanmeld     toxiproxy-aanmeld
outbound mpfb-8wh   democonsole-naar-toxiproxy-redis       toxiproxy-redis
```

Daarna de invulling voor `test`, met hetzelfde script dat CI voor previews gebruikt. Het neemt
meerdere regelnamen in één patch:

```bash
ZAD_API_KEY=$SLEUTEL_PROFIEL .github/scripts/cross-domain-preview.sh zet mpfpsm-lcl test inbound \
  democonsole-naar-toxiproxy-profiel democonsole-naar-toxiproxy-notificatie

ZAD_API_KEY=$SLEUTEL_UITVRAAG .github/scripts/cross-domain-preview.sh zet mpfb-8wh test inbound \
  democonsole-naar-toxiproxy-aanmeld democonsole-naar-toxiproxy-redis

ZAD_API_KEY=$SLEUTEL_MAGAZIJNEN .github/scripts/cross-domain-preview.sh zet mpfm-w3h test outbound \
  democonsole-naar-toxiproxy-profiel democonsole-naar-toxiproxy-notificatie \
  democonsole-naar-toxiproxy-aanmeld democonsole-naar-toxiproxy-redis
```

### Twee dingen die in deze volgorde moeten

**De componenten eerst, de netwerkregels daarna.** Operations Manager rendert een regel waarvan het
peer-component niet bestaat gewoon niet — met een waarschuwing in een log die niemand leest. De
regel staat dan wél in de configuratie en de deployment meldt `Healthy`, maar de NetworkPolicy mist
die egress-regel en het verkeer loopt in een timeout. Zet je de regels vóór de componenten, draai dan
daarna `zadctl deployment refresh <deployment>` en controleer de gerenderde policy:

```bash
pad=repos/RijksICTGilde/rig-cluster-application-test/contents/odcn-production/mpfm-w3h/test/test-cross-domain-access-democonsole-network-policy.yaml

if ruw=$(gh api "$pad" --jq '.content'); then
  printf '%s' "$ruw" | base64 -d | grep -E 'app:|port:'
else
  echo "de policy is niet op te halen — bestaat hij wel? dat is zelf het antwoord" >&2
fi
```

Er horen vijf peers in te staan: `redis` plus de vier `toxiproxy-*`. Staat alleen `redis` er, dan is
precies dit gebeurd. De `||`-tak hierboven is er omdat het bestand in juist dát geval mogelijk
helemaal niet bestaat: zonder die tak levert `gh api` niets, decodeert `base64` niets met exit 0, en
drukt `grep` niets af — een lege uitvoer die als "geen peers" leest terwijl er niets gelezen ís.

**De keten pas omhangen als de console overal draait.** De stap hieronder leidt het verkeer door de
proxies, maar die proxies bestaan pas nadat de console ze heeft aangemaakt — en dat doet alleen een
console-image dat `ProxyBootstrap` kent. Hang je de keten om terwijl er nog een ouder image draait,
dan wijst de uitvraag naar een Redis-proxy die niemand aanmaakt en ligt de demo plat. Wacht dus tot
de merge naar main `deploy-test-*` heeft laten draaien.

### De keten door de proxies leiden

Welke dienst achter welke proxy hoort, staat vast in `compose.yaml`; ZAD spiegelt dat, anders doet
dezelfde knop lokaal iets anders dan op de demo.

| Proxy | Wie roept aan | Sleutel om te verzetten |
|---|---|---|
| `profiel` | `uitvraag` (`mpfb-8wh`) | `PROFIEL_SERVICE_URL` |
| `notificatie` | `magazijna`, `magazijnb` (`mpfm-w3h`) | `NOTIFICATIE_URL` |
| `aanmeld` | `magazijna`, `magazijnb` (`mpfm-w3h`) | `AANMELD_URL` |
| `redis` | `uitvraag` (`mpfb-8wh`) | `REDIS_HOSTS` |

Let op de eerste rij: het is de **uitvraag** die de profielservice bevraagt om te bepalen welke
magazijnen een ontvanger gebruikt. De magazijnen hebben óók een `PROFIEL_SERVICE_URL` — die blijft
rechtstreeks, precies zoals in `compose.yaml`. Zet je die ook om, dan haalt "profiel uit" twee
verschillende dingen tegelijk onderuit en is niet meer te vertellen wat de demo laat zien.

Op `uitvraag` in `mpfb-8wh`. Let op het schema in `REDIS_HOSTS`: het commando hieronder schrijft de
héle waarde, dus ook `redis://`. Draait de uitvraag op ZAD onder `%prod`, `%staging` of
`%acceptatie`, dan eist `RedisVerbindingValidator` daar `rediss://` en weigert hij de start — en dan
ligt de gedeelde keten plat, voor `test` én voor elke preview die daarvan kloont. Controleer dus
eerst met `zadctl -p mpfb-8wh env list -c uitvraag` welk schema er nu staat, en houd datzelfde
schema aan; staat er `rediss://`, dan hoort er hier ook `rediss://`. De Toxiproxy zelf spreekt
platte TCP, dus TLS naar de proxy vraagt om `FBS_REDIS_UNSAFE_ALLOW_PLAINTEXT=true` op de uitvraag —
een bewuste keuze die bij elke boot een `REDIS_UNPROTECTED`-waarschuwing logt.

```bash
zadctl -p mpfb-8wh alias set -c uitvraag \
  'PROFIEL_SERVICE_URL=https://toxiproxy-profiel-$DEPLOYMENT_NAME-mpfpsm-lcl.rig.prd1.gn2.quattro.rijksapps.nl' \
  'REDIS_HOSTS=redis://$DEPLOYMENT_NAME-toxiproxy-redis:16379'
```

Op `magazijna` én `magazijnb` in `mpfm-w3h`:

```bash
for m in magazijna magazijnb; do
  zadctl -p mpfm-w3h alias set -c "$m" \
    'NOTIFICATIE_URL=https://toxiproxy-notificatie-$DEPLOYMENT_NAME-mpfpsm-lcl.rig.prd1.gn2.quattro.rijksapps.nl/events' \
    'AANMELD_URL=https://toxiproxy-aanmeld-$DEPLOYMENT_NAME-mpfb-8wh.rig.prd1.gn2.quattro.rijksapps.nl/api/v1/aanmeldingen'
done
```

**De eerste van die twee aanroepen meldt een mislukte uitrol, en dat hoort zo.** Aliassen van alle
componenten in een deployment komen samen in één gedeeld secret, dus een sleutel die op twee
componenten staat moet op beide dezelfde waarde hebben. Na `magazijna` verschilt hij nog van
`magazijnb` (`Conflicting alias 'AANMELD_URL' in deployment 'test'`); de aanroep op `magazijnb`
trekt dat gelijk en rolt wél uit. Controleer daarna `AANMELD_URL` en `NOTIFICATIE_URL` in
`mpfm-w3h/test/magazijna-platform-secret.yaml` van de gerenderde manifests.

**Alleen een preview omhangen kan ook**, zonder `test` te raken. Aliassen kunnen dat niet — die
bestaan alleen op componentniveau (`Service 'aliases' has no values at target
'deployment-component'`) — maar `user-env-vars` wél:

```bash
zadctl env add -c uitvraag --deployment pr-<n> \
  'REDIS_HOSTS=redis://pr-<n>-toxiproxy-redis:16379'
```

Dat werkt omdat het gerenderde `envFrom` het user-secret ná het platform-secret zet, en bij gelijke
sleutels wint de laatste. Geen `$DEPLOYMENT_NAME` hierin: de waarde geldt maar voor één deployment,
dus de naam mag er hard in. Zo is een preview volledig te demonstreren terwijl `test` nog op een
oudere console draait.

**Op `test` loopt profiel door FSC, en daar hoort de proxy achter de inway.** De `uitvraag` in
`test` draagt een deployment-override voor `PROFIEL_SERVICE_URL`, samen met
`PROFIEL_SERVICE_GRANT_HASH` en de outway-TLS-configuratie: het verkeer gaat uitvraag →
`logius-fscoutway` → `logius-fscinway` → de `endpoint_url` van de dienst `profiel-service`. De alias
hierboven komt daar niet doorheen, en die override verzetten haalt FSC uit de keten. Zet in plaats
daarvan in de beheer-UI van `logius-fscctl` (Diensten → `profiel-service`, bijwerken, niet
verwijderen) de `endpoint_url` op de proxy:

```
https://toxiproxy-profiel-test-mpfpsm-lcl.rig.prd1.gn2.quattro.rijksapps.nl
```

Het terugrol-adres is `https://profiel-test-mpfpsm-lcl.rig.prd1.gn2.quattro.rijksapps.nl`. Er is geen
netwerkregel voor nodig: de inway bereikt de proxy over de publieke ingress, net als eerst de
profielservice. Een preview kent die override niet en volgt de alias.

**De console blijft rechtstreeks op Redis staan.** Zijn `REDIS_HOSTS` uit stap 5 verandert niet: de
cache-verval-knop is een beheeractie, en die hoort te blijven werken terwijl je de Redis-stroom
uitzet. Loopt hij mee door de proxy, dan valt met "redis uit" ook de knop weg waarmee je het verhaal
vertelt.

### En de console erheen wijzen

**Haal eerst de lege omgevingsvariabelen uit stap 3 weg.** Het gerenderde `envFrom` zet het
user-secret ná het platform-secret, en bij gelijke sleutels wint de laatste — zoals hierboven bij de
preview-override al werd gebruikt. Blijft de lege `TOXIPROXY_PROFIEL_URL` uit stap 3 dus staan, dan
overschrijft die de alias die je hier zet, laat het paneel alle vier de knoppen weg, en wijst niets
naar die oorzaak:

```bash
zadctl env unset -c democonsole \
  TOXIPROXY_PROFIEL_URL TOXIPROXY_NOTIFICATIE_URL TOXIPROXY_AANMELD_URL TOXIPROXY_REDIS_URL

zadctl alias add -c democonsole \
  'TOXIPROXY_PROFIEL_URL=http://$DEPLOYMENT_NAME-toxiproxy-profiel.rig-prd-mpfpsm-lcl.svc.cluster.local:8474' \
  'TOXIPROXY_NOTIFICATIE_URL=http://$DEPLOYMENT_NAME-toxiproxy-notificatie.rig-prd-mpfpsm-lcl.svc.cluster.local:8474' \
  'TOXIPROXY_AANMELD_URL=http://$DEPLOYMENT_NAME-toxiproxy-aanmeld.rig-prd-mpfb-8wh.svc.cluster.local:8474' \
  'TOXIPROXY_REDIS_URL=http://$DEPLOYMENT_NAME-toxiproxy-redis.rig-prd-mpfb-8wh.svc.cluster.local:8474' \
  'TOXIPROXY_PROFIEL_UPSTREAM=$DEPLOYMENT_NAME-profiel:8080' \
  'TOXIPROXY_NOTIFICATIE_UPSTREAM=$DEPLOYMENT_NAME-notificatie:8080' \
  'TOXIPROXY_AANMELD_UPSTREAM=$DEPLOYMENT_NAME-uitvraag:8086' \
  'TOXIPROXY_REDIS_UPSTREAM=$DEPLOYMENT_NAME-redis:6379'
```

De vier `TOXIPROXY_*_URL` waren in stap 3 leeg gezet en zijn hierboven weggehaald; deze aliassen
vullen ze. `TOXIPROXY_MAGAZIJN_A_URL` en `TOXIPROXY_MAGAZIJN_B_URL` blijven wél leeg staan — er zijn
op ZAD geen `toxiproxy-magazijn*`-componenten, en het paneel laat hun knoppen weg zolang de waarde
leeg is.

De listen-poorten hebben geen alias nodig; hun defaults in `application.properties` zijn al de
poorten uit de tabel hierboven. De upstreams wél: die noemen een deployment, en alleen een alias
vult `$DEPLOYMENT_NAME` in.

**De upstream wordt in de Toxiproxy-pod opgelost, niet in die van de console.** Daarom een korte
servicenaam (`$DEPLOYMENT_NAME-profiel`) en geen volledige cross-namespace-naam: de proxy staat in
dezelfde namespace als zijn upstream. De admin-URL's zijn andersom — die lost de console zelf op, en
dus staan daar de volledige namen.

### De Redis-knop aankondigen

De Redis-knop maakt de uitvraag bewust onbereikbaar (zie "Readiness op de uitvraag zakt mee met de
berichtenopslag" in hoofdstuk 9), en het statusdashboard meldt dat in Mattermost. De console
kondigt die melding vooraf aan in hetzelfde kanaal; waarom en wat er gecontroleerd wordt staat in
`docs/operations/statusdashboard.md`. Hij heeft daarvoor de webhook-url van dat kanaal nodig, de
url die Gatus ook gebruikt.

Zet hem als override op `test` en niet componentbreed: een override reist niet mee naar een
preview (zie "Env per component en per deployment" in `docs/operations/zad-gitops.md`), en de
storing van een preview meldt niemand.

```bash
zadctl -p mpfm-w3h env add -c democonsole --deployment test 'MATTERMOST_WEBHOOK_URL=<webhook-url>'
```

De url is een wachtwoord: wie hem heeft, kan onder elke naam in het kanaal posten. Hij hoort niet in
een commit, ticket of chat. De console vergelijkt daarnaast zijn `$DEPLOYMENT_NAME` met `test`
(`AANKONDIGING_BEWAAKTE_DEPLOYMENT`), zodat ook een componentbreed gezette url op een preview
niets plaatst. Wordt de webhook ooit vervangen, dan moet de nieuwe url zowel hier als bij Gatus.

Controleren: druk de Redis-knop op `uit` en daarna "Alles normaal (reset)". In het kanaal staan dan
twee berichten van **FBS Demo**. Komt er niets, kijk dan in de log van `democonsole` naar
`Storingsaankondiging niet geplaatst`; die regel noemt de statuscode of het soort fout, nooit de url.

## 7. De berichtenbox naast het paneel

Het paneel toont de berichtenbox van de proeftuin in een frame. Lokaal zet de demo-proxy beide
achter één origin; hier bestaat die proxy niet, dus draait de proeftuin als eigen component in dít
project. Dat is bewust niet het component uit hun eigen project: zo bepalen wij welke versie er
onder een demo hangt, en volgt de berichtenbox onze previews in plaats van hun uitrolritme.

**Deze stap gaat vóór de merge van de PR die `demopersonas` én `proeftuin` in `deploy.yml` zet.** Die
workflow noemt beide componenten bij naam, en een `reference` naar een component dat nog niet in de
projectspec staat laat de uitrol falen — één van de twee vergeten is dus genoeg. Andersom is
onschuldig: staat een component er wel en noemt de workflow het nog niet, dan draait het alleen op
`test`.

De image is publiek (`ghcr.io/minbzk/moza-poc`) en komt binnen via de pull-through-mirror, net als
onze eigen images. Welke versie dat is, staat op één plek: de `proeftuin`-regel in `compose.yaml`,
gepind op digest. `deploy.yml` leest die regel en zet hem per deployment, en het script hieronder
leest hem voor de eenmalige creatie — dus een bump in `compose.yaml` (meestal de PR van `proeftuin-pin.yml`)
werkt de demo op de eigen machine én die op ZAD bij. Om nog niet gemergd werk van hun kant te
beproeven kan daar een preview-referentie staan (`ghcr.io/minbzk/moza-poc/preview:pr-<n>-<sha>`),
maar alleen tijdelijk: hun opruiming verwijdert alle `pr-<n>-*`-versies zodra die PR sluit, en dan
trekt een herstart een image dat er niet meer is. `pin-consistency.yml` waarschuwt zolang zo'n pin
staat, en faalt zodra hij onvindbaar is geworden.

```bash
demo/environment/zad-demo/proeftuin-component.sh plan   # toont beide aanroepen, muteert niets
demo/environment/zad-demo/proeftuin-component.sh apply
```

Het script doet drie dingen: `demopersonas` aanmaken, `proeftuin` aanmaken, en `BERICHTENBOX_URL`
op `democonsole` zetten. De image van de proeftuin leest het uit `compose.yaml`, zodat er één waarde
is die bepaalt wat er draait; de tag van de personadienst leest het af van de `democonsole` die al
in dezelfde deployment draait — hetzelfde register, dezelfde tag.

Dat werkt pas ná de eerste uitrol van deze module. Vóór die tijd zit je klem: het component moet
bestaan vóórdat `deploy.yml` het bij naam noemt, maar het image bestaat pas ná die uitrol. Geef
dan met `PERSONAS_IMAGE` een bestaand, onschadelijk image mee — bijvoorbeeld dat van een
WireMock-stub — en laat de eerste uitrol het vervangen. Neem daar níet het console-image voor: dat
draagt de legen-knop, op een component dat bewust geen muur krijgt. Draai eerst `plan`: dat toont
beide aanroepen en alle aliassen zonder iets te muteren, ook wanneer de componenten nog niet
bestaan. Poorten en diensten zijn wat je in één keer goed wilt hebben — die passen alleen bij het
aanmaken; de aliassen trekt een tweede aanroep alsnog recht.

**`demopersonas` krijgt geen `authorization-wall`, en dat is de hele reden dat hij bestaat.** De
berichtenbox van de proeftuin vraagt bij het kiezen van een testaccount `/api/demo/personas` op. Dat
verzoek loopt via de nginx van de proeftuin, die het server-side ophaalt en dus geen sessie heeft:
achter een muur is het antwoord 403 en meldt de berichtenbox dat het ophalen van berichten is
mislukt. De muur is daar niet gedeeltelijk voor open te zetten — hij is een sidecar in de pod van de
console, de Service publiceert alleen de poort van die sidecar, en de dienst kent geen uitzonderingen
per pad. Vandaar een eigen image dat niets anders kan dan die lijst teruggeven; het bedieningspaneel
houdt zijn muur, want daar zit het legen achter.

Staat het `proeftuin`-component er al van vóór de splitsing, dan hoeft het niet opnieuw: aliassen
zijn los bij te werken. Draai dan gewoon het script nog een keer. Het kiest per sleutel de vorm die
past bij wat er staat — `add` weigert een bestaande sleutel en `set` een nieuwe, dus geen van beide
is op zichzelf idempotent — en het zet alle zes de aliassen. Doe je het met de hand, dan mis je
`BACKEND_KETEN`, en dan kapt de catch-all `/api/` de ophaalstream na zestig seconden af.

`BACKEND_PERSONAS` en niet `BACKEND_DEMO`: de proeftuin kent sinds hun splitsing een eigen variabele
voor de testaccountlijst, en `BACKEND_DEMO` blijft naar het bedieningspaneel wijzen. Er ís een
terugval van de eerste op de tweede, maar daarop leunen zou het paneel onbereikbaar maken voor alles
wat niet de personalijst is.

Waarom zes aliassen en niet drie: de nginx van de proeftuin proxyt `/api/v1/` naar de uitvraag,
`/api/demo/personas` naar de personadienst en de rest van `/api/demo/` naar het paneel, en de
ingress ervóór routeert op de Host-header. De browser-host
doorgeven levert daar de verkeerde bestemming op, dus de `*_HOST`-variant zet de servernaam apart.

Die twee paden hebben een eigen bestemming nodig omdat de catch-all `/api/` een leestijdslimiet van
zestig seconden draagt. Een ophaalronde langs tientallen magazijnen is een SSE-stream die langer stil
kan liggen dan dat, en wordt daar dus middenin afgekapt. Ontbreekt `BACKEND_KETEN`, dan antwoordt de
proeftuin met een 502 die de variabelenaam noemt in plaats van stil naar een andere dienst te
proxyen; `BACKEND_DEMO` valt bij afwezigheid terug op `BACKEND_KETEN`.

**Richt de health-check niet op `/health`.** Dat pad proxyt in het proeftuin-image naar een
chat-backend die in dit project niet bestaat; een probe erop faalt gegarandeerd en herstart de pod
anderhalve minuut later. Een TCP-probe op de eerste poort volstaat — hoofdstuk 9 legt dat vast als
`scheme=tcp`, zodat het een keuze is en niet een gevolg van de standaard.

**Geen `authorization-wall` op dit component.** De muur staat op het paneel, waar de legen-knop op
zit. De berichtenbox zelf leest alleen, en leest bij de uitvraag die op deze omgeving toch al
publiek bereikbaar moet zijn — de browser praat er rechtstreeks mee. Een muur zou hem bovendien
onbruikbaar maken in het frame: de aanmeldpagina van Keycloak laat zich niet in een frame tonen.

De aliassen gebruiken `$DEPLOYMENT_NAME`, zodat elke preview zijn eigen berichtenbox en zijn eigen
keten aanspreekt.

Blijft het frame leeg, dan is die variabele niet gezet of wijst hij mis: het paneel toetst het adres
niet vooraf, want een HEAD naar een ander component strandt op CORS en dat is niet van onbereikbaar
te onderscheiden. Open het adres los in de browser om de twee gevallen uit elkaar te halen.

## 8. Uitrollen en verifiëren

```bash
zadctl deployment refresh test
zadctl deployment url test -c democonsole
```

Open die URL in een browser en log in. **Met `curl` lijkt het component stuk:** de
authorization-wall antwoordt een niet-ingelogde aanvraag met HTTP 403 en de inlogpagina in de body,
niet met een 302. Achter deze muur is 403 het teken dát de muur staat.

Doe daarna hoofdstuk 9 hieronder — de gezondheidscontrole — en loop dan pas `verify-zad.md` af.
Stap 10 daar controleert wat hoofdstuk 9 instelt, dus in de omgekeerde volgorde meet je niets. Sla
stap 4 niet over: dat is de enige controle die een verkeerd schema aanwijst.

## 9. De gezondheidscontrole per component

Zonder de `health-check`-dienst controleert Kubernetes een component met een blinde TCP-connect op
zijn eerste inbound-poort. Een open poort telt dan als een gezonde dienst: een component dat zijn
database of zijn berichtenopslag kwijt is blijft verkeer krijgen, en de storing komt pas aan het
licht bij degene die de demo staat te geven. Andersom net zo: een te grove probe herstart een
component dat alleen maar netjes op iets anders staat te wachten.

Elk component in de drie projecten draagt daarom de dienst, met een keuze die bij dat component
past. Ook "een TCP-probe volstaat hier" is een prima uitkomst — maar dan als opgeschreven keuze.

```bash
zadctl login
demo/environment/zad-demo/gezondheidscontrole.sh plan          # toont alles, muteert niets

demo/environment/zad-demo/gezondheidscontrole.sh apply mpfpsm-lcl     # de stubs
demo/environment/zad-demo/gezondheidscontrole.sh apply mpfm-w3h       # de demo
demo/environment/zad-demo/gezondheidscontrole.sh apply mpfb-8wh       # de keten
demo/environment/zad-demo/gezondheidscontrole.sh apply fsc-logius     # de federatie
demo/environment/zad-demo/gezondheidscontrole.sh apply fsc-magazijna
```

Het script draagt de tabel hieronder als data en is daarmee de bron; dit hoofdstuk beschrijft
diezelfde tabel met de redenen erbij. Wijzigt een keuze, wijzig hem in het script en werk dit
hoofdstuk bij.

`plan` toetst de tabel, haalt bij OM op wat er in elke deployment staat, en meldt zowel een regel
zonder component als een component zonder regel — dat laatste is het geval dat stil de
standaardcontrole houdt.

**De API-key is per project.** `zadctl -p <ander project>` met de key van een ander project geeft
`401 Invalid API key`, dus het script haalt per project zijn eigen key op met `zadctl project use`
in een eigen tijdelijke map. Jouw actieve project blijft daardoor staan waar het stond. Wat je wél
nodig hebt is een geldige SSO-sessie in `.env.zadctl` van de map waaruit je draait — `zadctl login`,
vanuit de repository-root.

**Een mislukte uitrol is niet hetzelfde als een mislukte instelling.** `project refresh`
reconcilieert het hele project; een component dat om een losstaande reden niet gezond wordt — bij de
eerste apply was dat een image dat de ZAD-mirror niet kon ophalen — laat die stap falen terwijl de
instellingen wél in de gerenderde manifests staan. `zadctl -p <project> project pending` op nul is
het bewijs dat er niets is blijven hangen.

**Doe de apply per project, niet in één keer.** Het script groepeert zijn tabel op soort en niet op
project, dus een kale `apply` wisselt tussendoor van project — en omdat de uitrol pas ná alle
mutaties komt, is er dan ook geen tussenstand om in het manifest te bekijken. Het tweede argument
neemt een projectnaam of een deploymentnaam; de twee FSC-deployments hebben die laatste vorm nodig,
want een projectfilter kan ze niet van de app-componenten scheiden. Let op dat `test` in alle drie
de projecten bestaat en er dus drie selecteert.

### Wat de dienst rendert

Twee paden, drie probes. `liveness-path` voedt zowel de `startupProbe` als de `livenessProbe`,
`readiness-path` alleen de `readinessProbe`. De cadans ligt vast en is niet instelbaar:

| Probe | Interval | Drempel | Gevolg |
|---|---|---|---|
| `startupProbe` | 5s, na 5s | 36× | ruim drie minuten opstartbudget vóór liveness begint te tellen |
| `livenessProbe` | 30s, na 5s | 3× | ~90 seconden falen → pod herstart |
| `readinessProbe` | 2s, direct | 3× | ~6 seconden falen → uit de endpoints, geen verkeer |

Dat opstartbudget is waarom een omgeving die opstart niet als kapot wordt herstart: zolang de
`startupProbe` loopt telt liveness niet mee, en Flyway-migraties en een vulactie passen daarbinnen.

**Liveness hoort naar een pad te wijzen dat alléén over het proces gaat.** Op `/q/health/ready`
gezet zou liveness meezakken met de datasource en de berichtenopslag, en dan herstart de pod precies
wanneer hij netjes staat te wachten — de controle maakt dan de storing die ze moest opmerken.

### De keuze per component

| Component | Project | `scheme` | Poort | Paden |
|---|---|---|---|---|
| `uitvraag` | `mpfb-8wh` | `http` | 8086 | `/q/health/live` · `/q/health/ready` |
| `magazijna`, `magazijnb` | `mpfm-w3h` | `http` | 8090 | `/q/health/live` · `/q/health/ready` |
| `democonsole` | `mpfm-w3h` | `http` | 8095 | `/q/health/live` · `/q/health/ready` |
| `demopersonas` | `mpfm-w3h` | `http` | 8098 | `/q/health/live` · `/q/health/ready` |
| `magazijnsimulator` | `mpfm-w3h` | `http` | 8092 | `/q/health/live` · `/q/health/ready` |
| `appmanager` | `mpfm-w3h` | `http` | 8093 | `/q/health/live` · `/q/health/ready` |
| `berichtenapp` | `mpfm-w3h` | `http` | 8099 | `/q/health/live` · `/q/health/ready` |
| `toxiproxy-aanmeld`, `-redis` | `mpfb-8wh` | `http` | 8474 | `/version` · `/version` |
| `toxiproxy-profiel`, `-notificatie` | `mpfpsm-lcl` | `http` | 8474 | `/version` · `/version` |
| `profiel`, `notificatie` | `mpfpsm-lcl` | `tcp` | 8080 | — |
| `redis` | `mpfb-8wh` | `tcp` | 6379 | — |
| `proeftuin` | `mpfm-w3h` | `tcp` | 8080 | — |
| `logius-fscpg`, `magazijna-fscpg` | `mpfb-8wh` / `mpfm-w3h` | `tcp` | 5432 | — |
| `logius-fscmgr`, `magazijna-fscmgr` | `mpfb-8wh` / `mpfm-w3h` | `http` | 8080 | `/health/live` · `/health/ready` |
| `logius-fsc{ctl,inway,txlog}`, `magazijna-fsc{ctl,inway,txlog}` | `mpfb-8wh` / `mpfm-w3h` | `http` | 8081 | `/health/live` · `/health/ready` |
| `logius-fscoutway` (magazijn-a heeft er geen) | `mpfb-8wh` | `http` | 8081 | `/health/live` · `/health/ready` |
| `logius-fscbootstrap`, `magazijna-fscbootstrap` | `mpfb-8wh` / `mpfm-w3h` | `none` | — | — |

**De Kotlin-componenten** dragen alle `quarkus-smallrye-health`; `/q/health/live` en
`/q/health/ready` bestaan dus al. Readiness telt de afhankelijkheden mee die Quarkus zelf aanmeldt,
liveness niet. Wát readiness meetelt verschilt per component: `democonsole` sluit de twee
magazijn-datasources bewust uit (`quarkus.datasource.<naam>.health-exclude=true`), zodat een
magazijn dat wegvalt het paneel niet uit de endpoints haalt. Die uitsluiting blijft staan.

**De Toxiproxy's** houden de probe die hoofdstuk 6 ze gaf, op de admin-API en niet op de proxy die
de knop dichtzet; het waarom staat daar. De `--set`-regels in hoofdstuk 6 horen bij het aanmaken van
die componenten en herhalen dezelfde waarden — wijzigt de keuze, werk dan beide plekken bij, of laat
het script hem overschrijven en pas hoofdstuk 6 aan zodra het component herschapen wordt.

**De WireMock-stubs** krijgen een TCP-connect op 8080. Hun admin-API staat dicht: elk image zet
bij het starten een wegwerpwachtwoord op `/__admin` (`wiremock/externe-stubs/admin-dicht.sh`), want
via de publieke route kon iedereen de mappings wijzigen, de stub stilleggen en het request-journaal
lezen. De stub-mapping `GET /gezondheid` is wat het statusdashboard controleert, maar als probe is
hij niet bruikbaar: de probe-instelling geldt voor elke deployment van het component, ook voor de
preview van een branch die die mapping nog niet kent. Een poort antwoordt in elk image.

Zet de probe om vóór een image met dichte admin uitrolt: een httpGet op `/__admin/health` krijgt
daar 401, en omdat liveness hetzelfde pad had, herstart de pod dan in een lus.

**Redis en de twee PostgreSQL'en** spreken geen HTTP. Een TCP-connect is daar een eerlijke probe:
beide protocollen beginnen met een connect die het serverproces zelf accepteert, en geen van beide
logt een afgebroken poging als fout. `proeftuin` staat om een andere reden in die rij — zie
hoofdstuk 7.

**De bootstrap-componenten** openen geen inbound poort en krijgen nu al geen probe gerenderd.
`none` maakt daar een opgeschreven keuze van in plaats van een gevolg. Poort en paden blijven leeg —
het schema laat ze weg — want een waarde invullen zou suggereren dat er iets gecontroleerd wordt.

### De FSC-componenten: de monitoring-poort, niet de functionele poort

Op de manager, de inway, de outway en de txlog is de eerste poort (8443) een TLS-luisteraar. De
readinessProbe van de standaardcontrole opent daar elke twee seconden een socket en sluit hem meteen
weer, wat de Go-server logt als `http: TLS handshake error ... EOF` — dag en nacht, zonder dat er
iets aan de hand is.

De twee controllers hebben dat probleem niet: hun eerste poort is de plain-HTTP UI op 8080. Ze
volgen dezelfde keuze omdat `/health/ready` meer zegt dan een open UI-poort, niet vanwege de ruis.

Alle vijf de FSC-images bedienen op hun `MONITORING_ADDRESS` twee paden: `/health/live` en
`/health/ready`. Kaal `/health` geeft 404, en dat is waarom eerder onderzoek concludeerde dat er
niets te vinden was. Nagemeten op v2.5.2 in de lokale harness
(`demo/environment/logius/deploy/local/`):

| | manager | controller | inway | outway | txlog |
|---|---|---|---|---|---|
| `/health/live`, gezond | 200 | 200 | 200 | 200 | 200 |
| `/health/ready`, gezond | 200 | 200 | 200 | 200 | 200 |
| `/health`, gezond | 404 | 404 | 404 | 404 | 404 |
| `/health/live`, txlog weg | 200 | niet gemeten | 200 | 200 | — |
| `/health/ready`, txlog weg | 200 | niet gemeten | 503 | 503 | — |

Precies de scheiding die we willen: een outway die zijn txlog kwijt is krijgt geen verkeer meer,
maar wordt niet herstart, en komt vanzelf terug zodra de txlog er weer is.

De manager luistert op 8080, de rest op 8081 — de `MONITORING_ADDRESS`-regels in
`demo/environment/{logius,magazijn-a}/deploy/zad/upsert-peer.sh` zijn daarvoor de bron.

**Die monitoring-poort staat niet in `ports.inbound` van het component, en dat mag.** Kubernetes
staat een httpGet toe naar elke poort die de container opent, en ZAD rendert hem ook: nagemeten bij
de eerste apply op `magazijna-fscmgr`, dat `ports: [8443, 9443, 9444, 1234]` draagt en `httpGet
port: 8080` kreeg. Was dat anders uitgevallen, dan had de monitoring-poort als extra inbound-poort
gemoeten op de negen FSC-componenten die er een gebruiken — en dát vraagt een hercreatie.

### Readiness op de uitvraag zakt mee met de berichtenopslag

`quarkus-redis-client` levert een readiness-check, en `REDIS_HOSTS` van de uitvraag loopt op ZAD
door `toxiproxy-redis` (hoofdstuk 6). Zet je de Redis-storingsknop dicht, dan hoort de uitvraag
binnen ongeveer zes seconden `NotReady` te zijn, uit de endpoints te vallen, en antwoordt de ingress
503 — in plaats van dat de applicatie zelf laat zien hoe ze degradeert. Het mechanisme staat vast,
de timing en het ingress-gedrag zijn afgeleid; stap 10(b) van `verify-zad.md` meet ze.

Dat is een bewuste keuze: zonder berichtenopslag kán de uitvraag zijn werk niet doen, en 503 is wat
er in productie zou gebeuren. De pod herstart niet — liveness staat op `/q/health/live`.

Het statusdashboard ziet hetzelfde en meldt het als storing; de console kondigt die melding vooraf
aan ("De Redis-knop aankondigen" in hoofdstuk 6).

Wil de demo die degradatie tóch tonen in plaats van een 503, dan is het alternatief een eigen
health-group in de uitvraag die de bewust-breekbare afhankelijkheden buiten readiness houdt. Dat is
applicatiewerk, geen ZAD-instelling.

### Elke deployment leest dezelfde keuze

De configuratielaag hangt aan het **component binnen het project**
(`components[*]/services{health-check}`), niet aan een deployment. Elke deployment die dat component
draait — `test` en elke preview — leest dus dezelfde instelling, en een bestaande preview pikt hem
op bij zijn eerstvolgende sync. Er is geen stap per preview en ook geen reden om er een opnieuw aan
te maken.

Dat strookt met de meting: `mpfb-8wh/test` en `mpfb-8wh/pr-290` dragen in
`RijksICTGilde/rig-cluster-application-test` dezelfde drie httpGet-probes op `toxiproxy-redis`.

De andere richting is bij de eerste apply vastgesteld: de dienst slaat óók aan op een component dat
er al stond. Poorten en aliassen gelden alleen bij component-creatie, maar de dienstconfiguratie
gaat naar een eigen laag bij OM (`PUT /v2/projects/{p}/services/health-check/config/component/{c}`).
`profiel` ging van een `tcpSocket`-probe naar `httpGet /__admin/health` zonder dat er iets
herschapen werd (en is later teruggezet op `tcpSocket`, zie hierboven).

## 10. De beheer-UI's van de FSC-peers achter de muur

De controller van een FSC-peer draait met `AUTHN_TYPE=none`. Die instelling komt uit de lokale
harness, waar alles op loopback luistert, en is met de peers meegereisd naar ZAD. Daar is het iets
anders: de beheer-UI staat op `ports[0]` en dus op de publieke ingress, en wie hem opent is meteen
beheerder. Het menu voert naar diensten publiceren, contracten intrekken, peers toevoegen en de
audit- en transactielogs. De adressen zijn af te leiden uit deze repository.

De afscherming zit daarom niet in het component maar ervóór, in dezelfde `authorization-wall` die
hoofdstuk 1 voor het paneel beschrijft. Dat is een keuze mét een grens: OpenFSC kent een eigen
OIDC-modus, en die zou de controller een échte identiteit geven in zijn RBAC en zijn auditlog. De
muur doet dat niet — achter de proxy blijft elke bezoeker `admin` voor de controller zelf. Wat de
muur wél doet is de deur sluiten, en dat is wat er nu ontbreekt.

Twee bindingen per controller-component, en de tweede is degene die vergeten wordt:

```bash
zadctl -p mpfb-8wh service add keycloak
zadctl -p mpfb-8wh service add authorization-wall
zadctl -p mpfb-8wh service assign authorization-wall -c logius-fscctl
zadctl -p mpfb-8wh service assign keycloak -c logius-fscctl
zadctl -p mpfb-8wh deployment refresh fsc-logius
```

en hetzelfde voor de andere peer:

```bash
zadctl -p mpfm-w3h service assign authorization-wall -c magazijna-fscctl
zadctl -p mpfm-w3h service assign keycloak -c magazijna-fscctl
zadctl -p mpfm-w3h deployment refresh fsc-magazijna
```

`service assign` selecteert de dienst meteen op projectniveau, dus de twee `service add`-regels zijn
er voor de leesbaarheid. De API-key is per project: draai deze reeksen vanuit een map waar
`zadctl project use <project>` het juiste project heeft gezet, anders komt de tweede reeks terug als
`401 Invalid API key`.

**Controleer de bindingen, ga er niet van uit.** Bij `magazijna-fscctl` trok `service assign
authorization-wall` de `keycloak`-binding op het component wél mee; bij de creatie van `democonsole`
deed hij dat niet. Wat er staat lees je zo:

```bash
zadctl -p mpfm-w3h -o json component list | jq -r '.[] | select(.component=="magazijna-fscctl") | .services'
```

Verwacht `keycloak` én `authorization-wall` in die lijst. Ontbreekt de eerste, dan rendert OM geen
oauth2-proxy-sidecar en staat de beheer-UI open, ook al draagt het component de muur-dienst.

Een project zonder eerdere muur-consument heeft nog geen `restrict-access`-blok, en
`authorization-wall` eist dat. `mpfb-8wh` was zo'n project:

```bash
zadctl -p mpfb-8wh service config set keycloak --set 'restrict-access.enabled=false' --yes
```

Zet die waarde vóór de bindingen; zie de volgende paragraaf voor de keuze die eronder ligt.

### Wie er binnenkomt is een projectbrede keuze

`authorization-wall` eist `keycloak` én een `restrict-access`-blok op die Keycloak, en de
configuratie van `keycloak` kent maar één laag: `project` (`zadctl service describe keycloak`). Er is
dus geen instelling die voor het ene component in een project een rol eist en voor het andere niet.

Dat valt per project anders uit:

- **`mpfb-8wh`** draagt geen ander component achter de muur, dus daar kan de toegang op een rol:

  ```bash
  zadctl -p mpfb-8wh service config set keycloak \
    --set 'restrict-access.enabled=true' \
    --set 'restrict-access.realm-role=<rol>'
  ```

  De rol deel je in Keycloak uit aan de teamleden die de koppeling beheren.

- **`mpfm-w3h`** draagt ook het demo-paneel, en dat staat er bewust met
  `restrict-access.enabled=false`: stakeholders moeten de demo zelf kunnen openen met hun
  rijksaccount. Een rol aanzetten sluit dus óók hen buiten. Tot het team daarover beslist is
  `magazijna-fscctl` daar afgeschermd op "ingelogd met een rijksaccount" en niet op een beheerrol.
  Wil je beide, dan moet de peer naar een eigen project met een eigen realm — dat is een verhuizing
  van de certificaten en de adressen, geen instelling.

### CSRF hoort erbij

De muur houdt een onbekende bezoeker tegen. Hij houdt niet tegen dat een formulier op een andere
site de browser van een ingelogd teamlid laat posten: die aanvraag draagt de sessiecookie van de
proxy gewoon mee. Daarom staat `CSRF_PROTECTION_ENABLED=true` in de controller-env van beide
`upsert-peer.sh`-scripts.

**De vlag komt nooit alleen.** Zonder sleutel erbij weigert de controller te starten, en niet met een
waarschuwing maar fataal:

```
csrf-auth-key is required when csrf-protection-enabled is set to true
```

Dat kost de beheer-UI en de Registration-API tegelijk: de pod komt niet meer up, de ingress antwoordt
503 en de inway van dezelfde peer verliest de kant waar hij zich registreert. Zet de twee dus in één
adem. De sleutel ondertekent het CSRF-token, is 32 tekens en hoort nergens in deze repo:

```bash
zadctl -p mpfm-w3h env add "CSRF_AUTH_KEY=$(openssl rand -hex 16)" -c magazijna-fscctl
zadctl -p mpfm-w3h env set CSRF_PROTECTION_ENABLED=true -c magazijna-fscctl
```

en hetzelfde met `-p mpfb-8wh -c logius-fscctl`. Beide scripts eisen hem bij `apply` als
`ZAD_CSRF_AUTH_KEY`, net als het Postgres-wachtwoord.

`env add` voegt een sleutel toe die er nog niet is, `env set` wijzigt een bestaande; ze kijken allebei
alleen naar de laag die je aanspreekt. Deze laag heeft het component níet opnieuw nodig — de
`env_vars` uit `upsert-peer.sh` gelden alleen bij component-creatie, maar hier blijven de
cert-bijlagen gewoon staan.

Controleer na het uitrollen één schrijfactie in de UI — een dienst publiceren is de kortste. De
router termineert de TLS en stuurt platte HTTP naar de pod, dus als OpenFSC zijn CSRF-oordeel op het
schema van de aanvraag baseert, is dit de plek waar dat blijkt. Weigert de UI zijn eigen formulier,
zet de instelling dan terug op `false` en noteer het in issue [#1090](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1090): dan is de muur de enige
maatregel en verdient de OIDC-modus voorrang.

### De outway hoort niet op het web

`logius-fscoutway` is een egress-proxy: de weg naar buiten voor de berichtenuitvraag, niet een
ingang. Hij draagt toch een ingress, met een antwoord dat verraadt hoe die tot stand komt — de
router termineert de TLS en de pod (`LISTEN_HTTPS=true`) antwoordt `Client sent an HTTP request to an
HTTPS server`. Er komt daardoor geen verkeer doorheen, maar de publicatie zelf hoort er niet:

```bash
zadctl -p mpfb-8wh service unassign publish-on-web -c logius-fscoutway --yes
zadctl -p mpfb-8wh deployment refresh fsc-logius
```

`--yes` hoort erbij: `unassign` vraagt anders om bevestiging op stdin en breekt in een reeks af met
`Aborted.`

De manager en de inway houden hun publicatie wél: die staan in modus 2 (SNI-passthrough) en dragen
de mesh, waar een peer zich met een clientcertificaat meldt.

### Uitrollen per deployment, niet per project

Zet `--no-rollout` op elke mutatie hierboven en rol daarna één keer uit met
`deployment refresh <deployment>`. **Niet** met `project refresh`: beide projecten droegen bij deze
ingreep al tientallen wachtende wijzigingen van dagen oud (`zadctl -p <project> project pending`), en
een projectbrede refresh rolt die allemaal mee uit. Een deployment-refresh raakt alleen de peer.

Dat scheelt ook de demo: `fsc-magazijna` staat los van `test`, dus het paneel en de magazijnen rollen
niet mee en niemand wordt er uitgelogd.

### Controleren, en blijven controleren

Deze bindingen zijn componentconfiguratie bij OM. Ze staan in geen enkel bestand in deze repo, dus
een hercreatie van een component brengt de oude toestand terug zonder dat er een controle daalt.
`beheertoegang.sh` ernaast kijkt daarom van buitenaf, zonder sessie en zonder key, precies zoals een
buitenstaander kijkt:

```bash
demo/environment/zad-demo/beheertoegang.sh
```

De tabel in dat script is de bron: elk FSC-component staat erin met wat het aan een bezoeker zonder
account hoort te tonen. Komt er een peer bij, dan hoort zijn controller daar als `muur` bij — anders
staat zijn beheer-UI open zonder dat iemand het merkt.

## Wat er bewust niet meekomt

**De magazijn-storingen.** De twee `TOXIPROXY_MAGAZIJN_*_URL` blijven leeg en het paneel laat die
knoppen weg: er zijn op ZAD geen `toxiproxy-magazijn*`-componenten aangemaakt. Lokaal houden A en B
hun proxy wél. Dat is geen inconsistentie die nog rechtgetrokken moet worden — de variatie in
storingsgedrag komt op een gedeelde omgeving uit de simulator, terwijl A en B daar juist het
aanleveren, de bijlagen, de notificatie-outbox en FSC dragen.

**De knoppen voor de gesimuleerde magazijnen** hangen aan `SIMULATOR_BEREIKBAAR`, dat stap 3 op
`false` zet en `magazijn-simulator.md` §4 op `true`. Blijft hij op `false` staan, dan is de bediening
onzichtbaar terwijl alles eronder werkt.

De andere knoppen werken wél. **De cache-verval-knop** sinds stap 5, **de vier storingsknoppen**
sinds stap 6. Ze vragen allebei cluster-intern verkeer naar een ander project, en zo'n netwerkregel
noemt op ZAD altijd één vaste deployment — daarom schrijven `deploy.yml` en `cleanup-preview.yml` de
per-deployment invulling zelf bij en weer weg.

Wat daarbij níet meekomt is een `proxies.json`: de inhoud van een attachment wordt ongewijzigd
gemount, dus zo'n bestand zou in elke preview de upstream van `test` noemen — een preview die
stilzwijgend het verkeer van een ander magazijn afhandelt. De console maakt de proxies daarom zelf
aan. Dat schrapt meteen het `command` dat Toxiproxy naar zo'n bestand zou wijzen, en dat scheelt
UI-handwerk dat een hercreatie niet overleeft.

## Wat het wonen in `test` met zich meebrengt

- De demo rolt mee met elke merge naar main, dus de omgeving kan tijdens een presentatie herstarten.
- De legen-knop op de console ín `test` wist de database van `test`, waar nieuwe previews van
  klonen. Op een preview raakt legen alleen die preview: elke deployment heeft zijn eigen database.
- Elke openstaande PR draagt de hele set mee: de console (~250 Mi), vier Toxiproxy's (~32 Mi elk),
  `demopersonas`, `proeftuin`, de magazijn-simulator (~450 MB met 98 magazijnen) en zeven ingressen.
  `zadctl resource tune` stelt de aanvragen bij op werkelijk gebruik.
- Het ketenverkeer loopt voortaan altijd door die proxies, ook als niemand demonstreert. Dat is een
  extra hop in het pad, bewust geaccepteerd omdat de knoppen anders niet bestaan.
