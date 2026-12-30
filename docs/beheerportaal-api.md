# De beheerportaal-API

Hoe een beheerportaal een dienst van de berichtenketen bevraagt en bedient, hoe het de toestand
uit de monitoring leest, en hoe het naar een dashboard doorlinkt. Dit is de afspraak voor elk scherm
in het stelselportaal (#1367) en het magazijnportaal (#1366) dat gegevens van een dienst toont of een
beheerhandeling uitvoert. Issue: MinBZK/MijnOverheidZakelijk#1800.

De naam is **beheerportaal-API**, niet "beheer-API": in het magazijn heet de API waarmee de status
van berichten wordt bijgewerkt al de Ophaal- en Beheer API.

## Samenvatting

| Vraag | Besluit |
|---|---|
| Waar draait de API? | Op de **beheerpoort** van de dienst (`2<applicatiepoort>`), onder `/q/beheerportaal/v1/` |
| Hoe is hij afgeschermd? | Geen publieke route; een netwerkregel per portaal; een **eigen bearer-token per instantie** dat alleen voor dat pad geldt, beslist op het genormaliseerde pad; TLS op de beheerpoort, of een verklaard versleuteld pod-netwerk |
| Wat mag er? | **Lezen** met het token van het portaal. Een **beheerhandeling** vraagt daarnaast het token van de beheerder, met de rol voor dit magazijn (#1798), en wordt vastgelegd (#1799) |
| Hoe ligt het contract vast? | Een eigen OpenAPI-spec per dienst, buiten de map van de publieke spec; modellen gegenereerd, routes met de hand, een contracttest per route |
| Waar komt de toestand vandaan? | Meetwaarden uit de **HTTP-API van Prometheus**; wat geen meetwaarde is, uit de beheerportaal-API |
| Hoe linkt het portaal door? | Naar de dashboards uit `beheer/dashboards/` op hun vaste `uid`, met de variabelen in de URL |

## 1. Waar de API draait: de beheerpoort

Elke dienst heeft al een tweede HTTP-poort, de beheerpoort (`quarkus.management.port=2${quarkus.http.port}`:
uitvraag 28086, magazijn 28090, stelselregister 28094, beheerconsole 28093). Daar staan nu
`/q/metrics` en, in de beheerconsole, de webhook voor de meldingen (`POST /q/meldingen`). De
beheerportaal-API komt daarbij, onder `/q/beheerportaal/v1/`. Het voorvoegsel `/q` is
`quarkus.management.root-path`, zoals bij `MeldingenWebhook`; een implementatiedetail in het pad, maar
dit is geen publieke API en het houdt elk pad op de beheerpoort onder één root.

Waarom daar:

- **Geen publieke route.** Op ZAD krijgt alleen de eerste poort van een component een route naar
  buiten; de beheerpoort is een tweede poort en blijft binnen het cluster. Op een cluster buiten ZAD
  (`charts/fbs-dienst`) publiceren de Ingress en de HTTPRoute alleen de applicatiepoort. Zo is "niet
  via het publieke adres bereikbaar" een eigenschap van de plek, en geen regel die per pad op de
  ingress moet staan.
- **Op ZAD werkt de weg al.** Prometheus in `fb-bva` leest de beheerpoorten van uitvraag, magazijn en
  stelselregister, en Alertmanager bereikt die van de beheerconsole
  ([`demo/environment/zad-beheer/`](../demo/environment/zad-beheer/README.md)). De weg van een portaal
  naar een dienst is dezelfde. Met de Helm-chart is het een keuze: zie "Wat dit nog niet regelt".

Overwogen en afgewezen:

- **Een pad op de applicatiepoort** (bijvoorbeeld `/api/v1/beheerportaal`) met een blokkade op de
  ingress. `publish-on-web` op ZAD publiceert de poort als geheel; de afscherming per pad zou dan in
  de dienst zelf zitten, en één vergissing maakt een beheerhandeling publiek.
- **Een derde poort met een eigen JAX-RS-API.** Quarkus kent één applicatiepoort en één beheerpoort;
  een derde vraagt een eigen Vert.x-server naast Quarkus, met eigen TLS, limieten en headers.
- **Het portaal leest de database of Redis van de dienst.** Dan kent het portaal het schema van elke
  dienst, en raakt het de berichten zelf (persoonsgegevens). Het portaal praat alleen met de API.

### Afscherming

1. **Netwerk.** Op ZAD een cross-domain-access-regel van het portaal naar de beheerpoort, zoals
   `meldingen-naar-beheerconsole` nu: het stelselportaal (`fb-m6c`) naar de uitvraag (`mpfb-8wh`) en het
   stelselregister (`mpfs-rab`). Het magazijnportaal draait naast zijn magazijn in dezelfde deployment
   van `mpfm-w3h` en bereikt `<deployment>-<component>:28090` (bijvoorbeeld `test-magazijna:28090`)
   zonder extra regel. Daar scheidt het netwerk de magazijnen van de demo niet van elkaar: dat moet het
   token doen (punt 2).
2. **Token, per instantie.** De dienst eist een eigen bearer-token, `BEHEERPORTAAL_TOKEN`, op elk pad
   onder `/q/beheerportaal/`. Eén waarde per instantie van een dienst en per omgeving: het portaal van
   magazijn A heeft niet het token van magazijn B, en `test` en een preview delen er geen. Daarbij:
   - **Op ZAD per component via de env-laag** (`zadctl env set -c <component>`), **niet als alias.**
     ZAD voegt de aliassen van alle componenten in een deployment samen tot één secret dat elk
     component ziet; twee magazijnen met elk een eigen alias-waarde laten de uitrol falen, en met
     verschillende alias-namen ziet elk component in de deployment alle tokens. Controleer na de
     inrichting in de gerenderde repo dat de `envFrom` van elk portaal alleen
     `<deployment>-<eigen component>-user` noemt, en dat `BEHEERPORTAAL_TOKEN` in geen
     `*-platform-secret.yaml` staat. De waarde zelf staat daar alleen versleuteld. Het secret van de
     meetgegevens deelt elk component in de deployment; dat kan zolang die tokens hier niet gelden.
   - **De meetgegevens-tokens gelden er niet.** `METRICS_AUTH_TOKEN` en `BEHEERPOORT_EXTRA_TOKEN`
     liggen bij Prometheus en de scraper van het platform; die mogen meetwaarden lezen, geen
     beheerhandeling doen. `BeheerpoortToegang` wijst elk token aan een pad toe en weigert standaard: de
     meetgegevens-tokens alleen op een vaste lijst (`/q/metrics`, `/q/metrics/*`), het
     beheerportaal-token alleen onder `/q/beheerportaal/`, en elk ander pad zonder geldend token dicht.
   - **Beslissen op het genormaliseerde pad** (`RoutingContext.normalizedPath()`), niet op het ruwe.
     Vert.x kiest de route op het genormaliseerde pad, dus `/q/metrics/../beheerportaal/v1/x`,
     `/q/%62eheerportaal/v1/x`, `/q/metrics/%2e%2e/beheerportaal/v1/x`, `//q/beheerportaal/v1/x` en
     `/q//beheerportaal/v1/x` komen bij de beheerportaal-route uit. Een controle op het ruwe pad laat
     daar het meetgegevens-token door. De eerste route krijgt een test met deze varianten.
   - **Dezelfde regels als nu** voor het token zelf: zonder token dicht buiten `dev`/`test`,
     vergelijken in constante tijd, willekeurig gegenereerd (`openssl rand -base64 32`) en minimaal 32
     tekens, en een greppable regel in de log (`BEHEERPORTAAL_ZONDER_TOKEN`).
   - **Roteren zonder onderbreking:** de dienst accepteert naast het huidige een volgend token
     (`BEHEERPORTAAL_TOKEN_VOLGEND`). Eerst krijgt de dienst het nieuwe als volgend, dan het portaal het
     nieuwe, dan wordt het nieuwe het huidige.
   - Een gedeeld geheim wijkt af van het OAuth NL-profiel (`client_credentials` met `private_key_jwt`,
     of mTLS). Dat is bewust: authenticatie en autorisatie over de hele keten krijgen eerst een
     oplossingsrichting, en mTLS of een token van een autorisatieserver vervangt dit geheim dan.
3. **Transport.** Token en identiteit (punt 5) gaan niet onversleuteld over het netwerk. De ADR eist
   TLS op elke verbinding. De beheerpoort krijgt daarom een eigen instelling, los van de
   applicatiepoort en zonder standaardwaarde: `fbs.beheerpoort.tls=app|podnetwerk`. Met `app` eist de
   startcontrole buiten `dev`/`test` `quarkus.management.ssl.*` of
   `quarkus.management.tls-configuration-name`. `podnetwerk` is een bewuste klep, met bij elke start
   een alert-token in de log (`BEHEERPOORT_ONVERSLEUTELD`), zoals `FBS_REDIS_UNSAFE_ALLOW_PLAINTEXT`.
   De `fbs.http.tls.termination=mesh` van de applicatiepoort telt hier niet: die zegt dat de ingress
   TLS termineert, niet dat het verkeer tussen pods versleuteld is. Op ZAD is dat niet vastgesteld
   (`deploy.yml`), op Fundament evenmin (`charts/README.md`). Zolang de beheerpoort geen eigen TLS
   heeft, staat de klep daar dus open: een bewuste afwijking van de ADR, zichtbaar in de log.
4. **Een beheerhandeling vraagt een rol.** Lezen kan met het token van het portaal alleen, en geeft dus alleen
   gegevens die elke gebruiker van het portaal mag zien: geen vrije tekst uit een fout en geen bericht-id's.
   Elke route zegt in de spec welke gegevens hij geeft. Een route die meer laat zien of iets verandert, vraagt
   ook het token van de beheerder (punt 5) met een rol bij dit magazijn (#1798), en legt vast wie wat deed
   (#1799).
5. **De identiteit van de beheerder.** Bij een beheerhandeling neemt de dienst op wie hem deed
   (#1799). Het portaal haalt die identiteit uit een ondertekend token dat het zelf controleert, nooit
   uit een onondertekende header als `X-Forwarded-Email`: die is te vervalsen door alles wat de pod
   buiten de proxy om bereikt. Achter de inlogmuur van ZAD heeft het portaal geen eigen sessie; het
   token komt dan van de muur (`Authorization` of `X-Forwarded-Access-Token`), gecontroleerd tegen de
   JWKS van Keycloak, met `iss` gelijk aan de realm en `aud`/`azp` gelijk aan de client van de muur,
   en die client is projectbreed. Zo'n token is dus niet aan het portaal gebonden: elk component achter
   dezelfde muur krijgt hetzelfde token van de gebruiker, en binnen een deployment kan elk component
   de pod van het portaal buiten de muur om bereiken. Voor toestand is dat genoeg. **Voor een
   beheerhandeling niet**: daar is, naast de vastlegging uit #1799, een token dat aan de dienst
   gebonden is een harde voorwaarde, via token exchange (RFC 8693, met de dienst als `aud`) of via
   een eigen OIDC-client per portaal (`authorization_code` met PKCE, OIDC NL GOV, `aud` = dat portaal).
   Dan bewijst de vastlegging meer dan "het portaal zei het", en kan wie `BEHEERPORTAAL_TOKEN` heeft
   geen willekeurige beheerder opgeven. De dienst legt de
   pseudonieme `sub` vast, niet het e-mailadres, en weigert een waarde buiten het vastgelegde patroon
   en de maximale lengte. De vorm beslist #1799.
6. **CSRF in het portaal.** Een handeling start in de browser, met de sessiecookie van de inlogmuur,
   en de backend van het portaal roept de dienst aan met zijn eigen token. Een andere site onder
   `rijksapps.nl` telt voor `SameSite` als dezelfde site. Elk pad van het portaal dat iets verandert,
   eist daarom een eigen header en een `Origin` die gelijk is aan het eigen adres; het portaal geeft
   geen CORS, dus een vreemde site krijgt die header niet mee.

## 2. Het contract: OpenAPI-first, met routes met de hand

Elke dienst met een beheerportaal-API krijgt een eigen spec naast de publieke:
`src/main/resources/beheerportaal/<dienst>-beheerportaal-api.yaml`. **Niet** in
`src/main/resources/openapi/`: SmallRye voegt elk bestand in die map (`additional-docs-directory`)
samen tot het publieke `/openapi.json`, en dan staat de beheerportaal-API alsnog in het publieke
document. De spec zelf staat op `/q/beheerportaal/v1/openapi.json`, op de beheerpoort.

De beheerpoort kent alleen Vert.x-routes, geen JAX-RS. Een gegenereerde interface heeft daar niets om
aan te hangen. Dat is een bewuste uitzondering op "interfaces gegenereerd, resources implementeren".
Daarom:

- **De modellen** genereert `openapi-generator` uit de beheerportaal-spec, in een tweede execution
  met `generateApis=false` en een eigen `modelPackage` (`<base>.beheerportaal.model`). Met het pakket
  van de publieke spec zou hij gelijknamige modellen, zoals `Problem`, overschrijven.
- **De routes** schrijft de dienst met de hand op de `ManagementInterface`, zoals `MeldingenWebhook`.
- **Een contracttest per route** valideert verzoek en antwoord tegen de spec met
  `openapi-request-validator-restassured`, voor succes en voor elke fout. Bij de publieke API
  dwingen de gegenereerde interface en Bean Validation het contract af; hier doen de contracttest en
  de validatie in de handler dat samen.
- **Wat JAX-RS op de applicatiepoort vanzelf doet, doet hier één gedeelde Vert.x-handler per
  dienst:** de security-headers met de strikte API-policy (`default-src 'none'`), niet de soepelere
  policy die `SecurityHeaders.voorPad` aan alles onder `/q` geeft. `SecurityHeaders.voorApi()` geeft
  die policy, met een test die op `/q/beheerportaal/v1/*` `default-src 'none'` verwacht. `Filters` en `SecurityHeadersRegistratie`
  bereiken de beheerpoort niet. Verder: `API-Version` uit een eigen versieconstante van de
  beheerportaal-spec (de bestaande `ApiInfo` komt alleen uit de publieke spec), fouten als `application/problem+json` met de
  bestaande foutcodes, een vangnet dat een 5xx maskeert met correlation-id, en **validatie van de
  invoer**: Bean Validation draait op de beheerpoort niet vanzelf, en met `generateApis=false` komen
  de regels voor pad- en query-parameters (`pattern`, `maxLength`, `enum`) in geen gegenereerde klasse
  terecht. De handler toetst daarom elk verzoek bij het draaien aan de beheerportaal-spec zelf, met
  `OpenApiInteractionValidator` (swagger-request-validator, al op het classpath), en de body daarnaast
  met `Validator.validate` op het gegenereerde model. Een fout wordt een 400 als problem+json met een
  vaste `detail`, zonder de invoer of het rapport van de validator te citeren, ook niet in de log. Per
  parameter is er een test die een 400 verwacht. `MeldingenWebhook` doet dit al voor zijn body en heeft een eigen problem-antwoord; dat wordt de
  basis.
- **Geen persoonsgegevens, op één route na.** Over de beheerportaal-API gaan toestand en
  beheerhandelingen, geen gegevens van ondernemers: het logboekfilter (`LogboekContextDefaultFilter`)
  draait op de beheerpoort niet. `POST /aanleveringen` ontvangt wel een ontvanger en een bericht; die
  legt de verwerking zelf vast in het logboek, zie hoofdstuk "Met de hand aanleveren". Een volgende
  route die persoonsgegevens raakt, zoals het opvragen van verwerkingen (#1494), krijgt
  eerst een eigen vastlegging in het logboek, en wacht op rollen (#1798), zie hoofdstuk 1, punt 4.
- **Geen HAL-links.** De enige afnemer is het portaal, dat zelf bladert met `page` en `totalPages`. Een
  lijst heeft hier dus geen `_links`.
- **Verder dezelfde afspraken** als de publieke API: `/v1` in het pad, camelCase JSON, `GET` leest
  toestand, en een beheerhandeling is een `POST` op een eigen pad (`.../_<handeling>`, zoals
  `_verlengen` bij de sessies), idempotent waar dat kan. De spec gaat door de ADR-lint
  (`tools/adr-lint`, een eigen doel per spec), en elke route krijgt een request in de Bruno-collectie
  van de dienst.

## 3. Toestand uit de monitoring

Een portaal toont de toestand van nu. Wat in de tijd verloopt (verkeer, fouten, achterstand) staat op
de dashboards; het portaal linkt daarheen (hoofdstuk 4).

- **Meetwaarden** leest het portaal met een instant query op de HTTP-API van Prometheus
  (`GET /api/v1/query`). Dat zijn dezelfde reeksen als op de dashboards en in de meldingen, met de
  labels die `Meetfilters` zet (`dienst`, `omgeving`, en bij het magazijn `magazijn`). Op ZAD is dat de
  Prometheus van `fb-bva`, vanuit een ander project te bereiken als
  `test-prometheus.rig-prd-fb-bva.svc.cluster.local:9090`, met een cross-domain-access-regel per
  portaal; het adres komt uit `BEHEERPORTAAL_PROMETHEUS_URL`.
- **Er is alleen een Prometheus voor `test`.** Een portaal in een preview vindt daar geen reeksen
  van zijn eigen omgeving. Dat is iets anders dan "onbereikbaar", en het scherm zegt dat ook zo.
- **Wat geen meetwaarde is**, zoals de inhoud van de publicatie-wachtrij of de ingeschreven
  magazijnen, komt uit de beheerportaal-API van de dienst. Een meetwaarde zegt hoeveel, de API zegt
  welke.
- **Is Prometheus niet bereikbaar**, dan toont het scherm dat, en niet een nul. Een ontbrekende reeks
  en een waarde 0 zijn verschillende dingen.

Het scherm *Afhankelijkheden* van het magazijnportaal werkt zo; het leest de tellers van de aanroepen naar
andere diensten. *Controle op wissen* leest zo of verwijderde berichten op tijd
definitief gewist worden. Over deze verbinding gaan geen geheimen of persoonsgegevens; zonder TLS, zoals op ZAD, is de
stand te vervalsen, en logt de start buiten dev en test `PROMETHEUS_ONVERSLEUTELD`.

Het magazijnportaal vraagt alleen reeksen met `magazijn="<eigen OIN>"`. Bij één gedeelde Prometheus,
zoals nu op `test`, is dat een filter in de query en geen afscherming: wie bij die Prometheus kan, ziet
alle magazijnen. In productie heeft elke organisatie haar eigen monitoring, of laat #1472 toe dat één
partij de beheergegevens van alle magazijnen ziet. Waar de beheergegevens terechtkomen, is #1473.

## 4. Doorlinken naar een dashboard

Het portaal linkt naar de dashboards uit `beheer/dashboards/`, op hun vaste `uid`, met de variabelen
in de URL:

| Dashboard | `uid` | Variabelen |
|---|---|---|
| Berichtenuitvraag | `fbs-berichtenuitvraag` | `omgeving`, `instance` |
| Berichtenmagazijn | `fbs-berichtenmagazijn` | `omgeving`, `magazijn` |
| Stelselregister | `fbs-stelselregister` | `omgeving`, `instance` |

```
<BEHEERPORTAAL_GRAFANA_URL>/d/fbs-berichtenmagazijn?var-omgeving=test&var-magazijn=00000001823288444000
```

De dienst zit in de keuze van het dashboard, niet in een variabele. De `uid` is daarmee een contract:
wie hem in een dashboard wijzigt, breekt de links. *Afhankelijkheden* en *Controle op wissen* linken door;
`MonitoringverbindingTest` leest de `uid` en de variabelen daarvoor uit het JSON-bestand. Het adres komt uit
`BEHEERPORTAAL_GRAFANA_URL`.

Net als bij Prometheus is de variabele een filter en geen afscherming: Grafana in `fb-bva` laat elk
rijksaccount binnen als kijker, en wie `var-magazijn` aanpast, ziet een ander magazijn. Dat hangt aan
dezelfde vragen, #1472 en #1473.

## Wat er staat

| Dienst | Route | Doet |
|---|---|---|
| Magazijn | `GET /q/beheerportaal/v1/aanmeldingen` | De wachtende en definitief mislukte aanmeldingen (#1803) |
| Magazijn | `POST /q/beheerportaal/v1/aanmeldingen/_heraanbieden` | Zet de definitief mislukte aanmeldingen voor één bestemming terug in de wachtrij (#1803); alleen met de rol beheerder |
| Magazijn | `GET /q/beheerportaal/v1/instellingen` | De beveiligingen die uit staan en de instellingen die ontbreken, zonder waarden (#1802) |
| Magazijn | `GET /q/beheerportaal/v1/handelingen` | Wie welke beheerhandeling deed (#1799); alleen met de rol beheerder of logboekinzage |
| Magazijn | `GET /q/beheerportaal/v1/logboekafwijkingen` | De gevallen waarin het logboek een verwerking mogelijk onjuist weergeeft, open of afgehandeld (#1804) |
| Magazijn | `POST /q/beheerportaal/v1/logboekafwijkingen/_afhandelen` | Markeert een geval als afgehandeld (#1804); alleen met de rol beheerder |
| Magazijn | `POST /q/beheerportaal/v1/aanleveringen` | Levert met de hand een bericht aan (#1916); alleen met de rol beheerder |

Het magazijnportaal toont de eerste twee routes onder *Wachtrij*, de instellingen onder *Aansluiting* en de twee
routes voor logboekafwijkingen onder *Werklijst logboek*; de andere twee horen bij *Handelingen* en *Bericht aanleveren*. Zijn backend leest de aanmeldingen, de instellingen en de
logboekafwijkingen met hetzelfde token en geeft de schermen een eigen `GET /api/v1/aanmeldingen`,
`GET /api/v1/instellingen` en `GET /api/v1/logboekafwijkingen`, met de rol meekijker; `MagazijncontractTest` in de beheerconsole houdt het
portaal aan de spec van het magazijn.

Bij het bouwen zijn drie dingen anders gekozen dan hierboven:

- **Geen vrije fouttekst, ook niet voor een beheerder.** `laatste_fout` kan een stuk van het antwoord van
  de bestemming bevatten, en dus een persoonsgegeven. De API geeft een vaste oorzaak met de HTTP-status,
  en het nummer van de rij in de outbox om in de database mee verder te zoeken. Geen bericht-id.
- **De invoer toetst de handler zelf**, niet `OpenApiInteractionValidator`. Die staat alleen op het
  test-classpath, en de route kent drie eenvoudige parameters. De contracttest gebruikt hem wel.
- **De eis aan het transport geldt pas als er een `BEHEERPORTAAL_TOKEN` is.** Zonder token gaat er geen
  geheim over het netwerk, en een bestaande opstelling blijft zonder nieuwe instelling starten.

## Besluit: vastleggen wie wat deed

Besloten op 24 december 2026 door de opdrachtgever (#1799): het spoor van beheerhandelingen blijft **een jaar**
staan, en **iedereen met een rol hoger dan meekijken** mag het inzien. Dat zijn beheerder en logboekinzage.

- **Wat erin staat:** wanneer, het pseudoniem van de beheerder (`sub`), welke handeling, wat er veranderde
  (bijvoorbeeld een bericht-id) en of het lukte. Geen naam of e-mailadres, en niets van een ondernemer. Het
  is een persoonsgegeven van de beheerder: wie de gebruikers beheert, kan de naam erbij zoeken.
- **Waar:** in de database van het magazijn. Elke handeling gaat langs `Beheerhandelingen.voerUit`, dat eerst
  vastlegt en dan pas uitvoert. Lukt het vastleggen niet, dan gaat de handeling niet door.
- **Wie het is, stelt het magazijn zelf vast** (hoofdstuk 1, punt 5). Het portaal geeft het access token van de
  beheerder mee in `X-Beheerder-Token`, naast zijn eigen token. Het magazijn controleert handtekening, `iss`,
  looptijd, `azp` en de rol voor zijn eigen OIN. `azp` en niet `aud`: Keycloak zet de client van een access
  token daar. Is dat niet vast te stellen, dan is het antwoord 403.
- **Opruimen:** elke nacht, wat ouder is dan `retentie.beheerhandelingen.bewaartermijn`. Afgehandelde gevallen van de
  werklijst (#1804) verdwijnen na `retentie.logboekafwijkingen.bewaartermijn`, ook een jaar; open gevallen nooit.

Het stelselportaal heeft nog geen handelingen; daar geldt dezelfde afspraak zodra de eerste komt (#1485).

## Met de hand aanleveren

`POST /q/beheerportaal/v1/aanleveringen` (#1916) is de eerste beheerhandeling. Het portaal geeft het bericht
door; het magazijn doet de rest, met dezelfde code als de aanlever-API (`Berichtaanlevering`).

- **Wie:** alleen de rol beheerder bij dit magazijn, vastgesteld door het magazijn. Het portaal toetst de rol ook.
- **Afzender:** altijd de eigen organisatie (`magazijn.publicatie.organisatie.oin`). Het verzoek kan geen andere noemen.
- **Controles en logboek:** dezelfde als bij de aanlever-API, inclusief de toestemming van de ontvanger en een regel in
  het Logboek Dataverwerkingen. In het spoor van beheerhandelingen staat het bericht-id, niet de ontvanger.
- **Niet idempotent.** Twee keer versturen geeft twee berichten. Krijgt het portaal geen bruikbaar antwoord, dan
  zegt het scherm dat niet bekend is of het bericht er staat, en verwijst het naar *Handelingen*.
- **Alleen van de eigen schermen.** Een verzoek aan het portaal dat iets verandert, vraagt de header
  `X-Beheerportaal` en een `Origin` gelijk aan het eigen adres (`Herkomstcontrole`). Zo kan een andere site geen
  handeling doen met de sessie van een beheerder. Een ingress moet `Host` daarom ongewijzigd doorgeven.
- **Transport.** Met `FBS_BEHEERPOORT_TLS=podnetwerk` gaan de ontvanger (ook een BSN) en de berichttekst zonder TLS
  over het netwerk tussen de pods. Voor een omgeving met echte berichten hoort de beheerpoort op `app` te staan.

## Opnieuw aanbieden

`POST /q/beheerportaal/v1/aanmeldingen/_heraanbieden` geeft alle definitief mislukte aanmeldingen voor één
bestemming een nieuwe reeks pogingen.

- **Per bestemming**, niet per aanmelding: na een storing bij een bestemming staan er vaak veel, en de melding
  `MagazijnPublicatieMislukt` telt ook per bestemming.
- **Idempotent.** Alleen wat op dat moment definitief mislukt is, verandert. Een bestemming die een aanmelding toch al
  had, kan haar herkennen aan hetzelfde `id` van het CloudEvent.
- **In porties** van een halve pollronde. De poller neemt wie het eerst aan de beurt was, over alle bestemmingen heen;
  tegelijk zouden ze na een grote storing elk nieuw bericht ophouden. De wachttijd telt vanaf de nieuwe beurt, dus een
  grote groep laat `MagazijnPublicatieStaatStil` niet afgaan zolang het afleveren lukt.
- **Alleen een bestemming die het magazijn kent**: uit de instellingen, of van een aanmelding die er nog staat. Iets
  anders is een `400`, zodat er geen vrije tekst in het spoor komt.
- **Niet voor verwijderde berichten.** Die aanmeldingen blijven staan.
- **Geen regel in het Logboek Dataverwerkingen** voor de handeling zelf: ze leest niets van het bericht of de
  ontvanger. Elke leverpoging daarna legt het magazijn vast zoals altijd. In het spoor van beheerhandelingen staan
  het aantal en de bestemming; slaagt het niet, dan alleen de bestemming.

## Besluit: het magazijnportaal leest de contracten rechtstreeks bij de FSC-manager

Besloten op 24 december 2026 door de opdrachtgever, bij het bouwen van de aansluitstatus (#1802).

**De vraag.** De contracten staan bij de FSC-manager van de organisatie. Diens interne API vraagt een
clientcertificaat van de interne CA, en kent geen rol die alleen mag lezen (OpenFSC v2.5.2): met elk
certificaat dat erbij kan, zijn ook contracten te tekenen en in te trekken.

**Het besluit.** Het portaal krijgt zelf zo'n certificaat. Een alleen-lezen doorgeefluik ertussen (een proxy
die het certificaat heeft en alleen het lezen doorlaat) komt er niet: dat is een extra onderdeel dat elke
organisatie met FSC moet draaien en bijhouden.

**De risico's die daarmee geaccepteerd zijn:**

| Risico | Gevolg | Wat het beperkt |
|---|---|---|
| Iemand neemt het portaal over, of krijgt de sleutel in handen | Contracten intrekken: het magazijn is dan niet meer bereikbaar voor de uitvraag. Of een contract tekenen: een ander krijgt toegang tot een dienst van het magazijn | De client in het portaal kent alleen het lezen, en een test bewaakt dat; tegen een gestolen sleutel helpt dat niet |
| Het portaal is via de browser te bereiken, de manager niet | De sleutel ligt op een plek met een groter aanvalsoppervlak dan nu | Inloggen met een rol; het adres en de sleutel komen niet in een antwoord of in de log |
| De manager ziet niet of een wijziging van het portaal of van een beheerder komt | Misbruik valt pas op als iemand de log naloopt | Een eigen certificaat voor het portaal, zodat het los te herkennen en te vervangen is |

De maatregelen voor de organisatie staan in de [operator-handleiding](operator-handleiding.md). Elke start logt
`FSC_CERTIFICAAT_KAN_WIJZIGEN`. Krijgt OpenFSC een rol die alleen mag lezen, dan krijgt het portaal die en
vervalt dit risico.

## Wat dit nog niet regelt

- **De netwerkregel op ZAD.** De eerste route, de publicatie-wachtrij van het magazijn (#1803), staat er,
  met het token per pad, de padtest uit hoofdstuk 1 en de startcontrole op transport. Op ZAD zijn de API en
  het portaal nog niet ingericht: zonder `BEHEERPORTAAL_TOKEN` weigert de API daar elk verzoek, en zonder
  `MAGAZIJN_BEHEERPOORT_URL` zegt het scherm dat het geen toegang heeft.
- **TLS op de beheerpoort.** Tot die er is, draait de beheerportaal-API op ZAD en Fundament met de
  klep `podnetwerk` open, en logt elke start `BEHEERPOORT_ONVERSLEUTELD`.
- **Kubernetes buiten ZAD.** `charts/fbs-dienst` zet de beheerpoort met `beheerpoort.enabled` op de Service,
  en laat er alleen pods met het label `beheer.fbs.minbzk.nl/<fullname>: "true"` binnen. Standaard staat hij
  uit. Het label geeft het netwerkpad, niet de toegang: die hangt aan het token. TLS op de beheerpoort levert de
  chart niet.
