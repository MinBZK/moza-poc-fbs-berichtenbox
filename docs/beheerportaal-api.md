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
| Hoe is hij afgeschermd? | Geen publieke route; een netwerkregel per portaal; een **eigen bearer-token per instantie** dat alleen voor dat pad geldt, beslist op het genormaliseerde pad; TLS of een versleuteld pod-netwerk |
| Wat mag er eerst? | **Alleen lezen.** Een beheerhandeling komt pas met rollen (#1798) en vastleggen wie wat deed (#1799), of minstens een rol op de inlogmuur |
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
  naar een dienst is dezelfde. Op Fundament nog niet: zie "Wat dit nog niet regelt".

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
   zonder extra regel. Daar scheidt het netwerk de magazijnen van de demo niet van elkaar: dat doet het
   token (punt 2).
2. **Token, per instantie.** De dienst eist een eigen bearer-token, `BEHEERPORTAAL_TOKEN`, op elk pad
   onder `/q/beheerportaal/`. Eén waarde per instantie van een dienst en per omgeving: het portaal van
   magazijn A heeft niet het token van magazijn B, en `test` en een preview delen er geen. Daarbij:
   - **De meetgegevens-tokens gelden er niet.** `METRICS_AUTH_TOKEN` en `BEHEERPOORT_EXTRA_TOKEN`
     liggen bij Prometheus en de scraper van het platform; die mogen meetwaarden lezen, geen
     beheerhandeling doen. Nu laat `BeheerpoortBeveiliging` elk ingesteld token op de hele beheerpoort
     toe. `BeheerpoortToegang` krijgt een toewijzing van token naar pad die standaard weigert: de
     meetgegevens-tokens alleen op een vaste lijst (`/q/metrics`, `/q/metrics/*`), het
     beheerportaal-token alleen onder `/q/beheerportaal/`, en elk ander pad zonder geldend token dicht.
   - **Beslissen op het genormaliseerde pad** (`RoutingContext.normalizedPath()`), niet op het ruwe.
     Vert.x kiest de route op het genormaliseerde pad, dus `/q/metrics/../beheerportaal/v1/x`,
     `/q/%62eheerportaal/v1/x` en `//q/beheerportaal/v1/x` komen bij de beheerportaal-route uit. Een
     controle op het ruwe pad laat daar het meetgegevens-token door. De eerste route krijgt een test
     met deze varianten.
   - **Dezelfde regels als nu** voor het token zelf: zonder token dicht buiten `dev`/`test`,
     vergelijken in constante tijd, willekeurig gegenereerd (`openssl rand -base64 32`) en minimaal 32
     tekens, en een greppable regel in de log (`BEHEERPORTAAL_ZONDER_TOKEN`).
   - **Roteren zonder onderbreking:** de dienst accepteert naast het huidige een volgend token
     (`BEHEERPORTAAL_TOKEN_VOLGEND`). Eerst krijgt de dienst het nieuwe als volgend, dan het portaal het
     nieuwe, dan wordt het nieuwe het huidige.
   - Een gedeeld geheim wijkt af van het OAuth NL-profiel (`client_credentials` met `private_key_jwt`,
     of mTLS). Dat is bewust: authenticatie en autorisatie over de hele keten krijgen eerst een
     oplossingsrichting, en mTLS of een token van een autorisatieserver vervangt dit geheim dan.
3. **Transport.** Token en identiteit (punt 5) gaan niet onversleuteld over het netwerk. Dezelfde
   aanname als voor de applicatiepoort (`HTTP_TLS_TERMINATION=mesh`): op ZAD en Fundament levert het
   platform een versleuteld pod-netwerk of mesh. Waar dat niet zo is, krijgt de beheerpoort TLS
   (`quarkus.management.ssl.*`). De eerste route krijgt een controle bij de start, zoals
   `RedisVerbindingValidator`: buiten `dev`/`test` geen beheerportaal-API zonder TLS, tenzij een
   bewuste klep met een alert-token in de log aan staat.
4. **Alleen lezen, tot er rollen zijn.** Het portaal staat achter de inlogmuur van het platform, en
   die laat nu iedereen met een rijksaccount binnen (`restrict-access.enabled=false` in `fb-m6c` en
   `mpfm-w3h`). Daarom krijgt de beheerportaal-API eerst alleen `GET`. Een beheerhandeling komt er pas
   met rollen (#1798) en vastleggen wie wat deed (#1799), of minstens met `restrict-access` op een
   `realm-role` in het project van het portaal. In `mpfm-w3h` sluit zo'n rol ook de stakeholders van
   de demo buiten; dat vraagt dan een besluit over een eigen project voor de magazijnportalen.
5. **De identiteit van de beheerder.** Bij een beheerhandeling neemt de dienst op wie hem deed
   (#1799). Het portaal haalt die identiteit uit zijn eigen gevalideerde sessie of token (handtekening,
   `iss`, `aud`, `exp`), nooit uit een header die het binnenkrijgt; een header als
   `X-Forwarded-Email` is te vervalsen door alles wat de pod buiten de proxy om bereikt. Bij voorkeur
   gaat er een token mee dat de dienst zelf kan controleren (token exchange, RFC 8693, met de dienst
   als `aud`), zodat de vastlegging niet alleen "het portaal zei het" bewijst. De dienst legt de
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
  `openapi-request-validator-restassured`, voor succes en voor elke fout. Daarmee vangt de build wat
  de compiler bij de publieke API vangt.
- **Wat JAX-RS op de applicatiepoort vanzelf doet, doet hier één gedeelde Vert.x-handler per
  dienst:** de security-headers (`Filters` en `SecurityHeadersRegistratie` bereiken alleen de
  applicatiepoort), `API-Version` uit een eigen versieconstante van de beheerportaal-spec (de
  bestaande `ApiInfo` komt alleen uit de publieke spec), fouten als `application/problem+json` met de
  bestaande foutcodes, en een vangnet dat een 5xx maskeert met correlation-id. `MeldingenWebhook` heeft
  al een eigen problem-antwoord; dat wordt de basis.
- **Geen persoonsgegevens.** Over de beheerportaal-API gaan toestand en beheerhandelingen, geen
  gegevens van ondernemers: het logboekfilter (`LogboekContextDefaultFilter`) draait op de beheerpoort
  niet. Een route die toch persoonsgegevens raakt, zoals het opvragen van verwerkingen (#1494), krijgt
  eerst een eigen vastlegging in het logboek.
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
wie hem in een dashboard wijzigt, breekt de links. Het eerste scherm dat doorlinkt, krijgt een test die
de `uid`'s en variabelen uit de JSON-bestanden leest, zoals `BeheerbestandenTest` dat nu voor de
meetwaarden doet.

Net als bij Prometheus is de variabele een filter en geen afscherming: Grafana in `fb-bva` laat elk
rijksaccount binnen als kijker, en wie `var-magazijn` aanpast, ziet een ander magazijn. Dat hangt aan
dezelfde vragen, #1472 en #1473.

## Wat dit nog niet regelt

- **De eerste route.** Er is nog geen scherm met gegevens van een dienst. De eerste route komt met
  dat scherm, de aansluitstatus (#1802) of de publicatie-wachtrij (#1803), en brengt mee: het token per
  pad in `BeheerpoortToegang` met de padtest uit hoofdstuk 1, de gedeelde Vert.x-handler, de
  startcontrole op transport, en de netwerkregel.
- **Fundament.** `charts/fbs-dienst` kent de beheerpoort nog niet: geen `containerPort`, geen
  Service-poort, en de `NetworkPolicy` laat alleen de applicatiepoort binnen. Daar is de beheerpoort nu
  voor niemand bereikbaar, ook niet voor Prometheus. De chart krijgt een poort `beheer` met een
  ingress-regel van de portaal-pods.
- **Rollen** (#1798) en **vastleggen wie wat deed** (#1799), en daarmee de eerste beheerhandeling.
