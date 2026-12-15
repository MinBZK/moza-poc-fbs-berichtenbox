# De beheerportaal-API

Hoe een beheerportaal een dienst van de berichtenketen bevraagt en bedient, hoe het de toestand
uit de monitoring leest, en hoe het naar een dashboard doorlinkt. Dit is de afspraak voor elk scherm
in het stelselportaal (#1367) en het magazijnportaal (#1366) dat gegevens van een dienst toont of een
beheerhandeling uitvoert. Issue: MinBZK/MijnOverheidZakelijk#1800.

De naam is **beheerportaal-API**, niet "beheer-API": in het magazijn heet de API waarmee een
ondernemer de status van zijn berichten bijwerkt al de Ophaal- en Beheer API.

## Samenvatting

| Vraag | Besluit |
|---|---|
| Waar draait de API? | Op de **beheerpoort** van de dienst (`2<app-poort>`), onder `/q/beheerportaal/v1/` |
| Hoe is hij afgeschermd? | Geen publieke route, netwerkregel per portaal, en een **eigen bearer-token** dat alleen voor dit pad geldt |
| Hoe ligt het contract vast? | Een eigen OpenAPI-spec per dienst; modellen gegenereerd, routes met de hand, een contracttest per route |
| Waar komt de toestand vandaan? | Meetwaarden uit de **HTTP-API van Prometheus**; wat geen meetwaarde is, uit de beheerportaal-API |
| Hoe linkt het portaal door? | Naar de dashboards uit `beheer/dashboards/` op hun vaste `uid`, met de variabelen in de URL |

## 1. Waar de API draait: de beheerpoort

Elke dienst heeft al een tweede HTTP-poort, de beheerpoort (`quarkus.management.port=2${quarkus.http.port}`:
uitvraag 28086, magazijn 28090, stelselregister 28094, beheerconsole 28093). Daar staan nu
`/q/metrics` en, in de beheerconsole, de webhook voor de meldingen (`POST /q/meldingen`). De
beheerportaal-API komt daarbij, onder `/q/beheerportaal/v1/`.

Waarom daar:

- **Geen publieke route.** Op ZAD krijgt alleen de eerste poort van een component een route naar
  buiten; de beheerpoort is een tweede poort en blijft binnen het cluster. Op een cluster buiten ZAD
  (`charts/fbs-dienst`) publiceren de Ingress en de HTTPRoute alleen de app-poort. Zo is "niet via het publieke adres
  bereikbaar" een eigenschap van de plek, en geen regel die per pad op de ingress moet staan.
- **Het werkt al.** Prometheus in `fb-bva` leest de beheerpoorten van uitvraag, magazijn en
  stelselregister, en Alertmanager bereikt die van de beheerconsole
  ([`demo/environment/zad-beheer/`](../demo/environment/zad-beheer/README.md)). De weg van een portaal
  naar een dienst is dezelfde.

Overwogen en afgewezen:

- **Een pad op de applicatiepoort** (bijvoorbeeld `/api/v1/beheerportaal`) met een blokkade op de
  ingress. `publish-on-web` op ZAD publiceert de poort als geheel; de afscherming per pad zou dan in
  de dienst zelf zitten, en één vergissing maakt een beheerhandeling publiek.
- **Een derde poort met een eigen JAX-RS-API.** Quarkus kent één applicatiepoort en één beheerpoort;
  een derde vraagt een eigen Vert.x-server naast Quarkus, met eigen TLS, limieten en headers.
- **Het portaal leest de database of Redis van de dienst.** Dan kent het portaal het schema van elke
  dienst, en raakt het de berichten zelf (persoonsgegevens). Het portaal praat alleen met de API.

### Afscherming: drie lagen

1. **Netwerk.** Op ZAD een cross-domain-access-regel van het portaal naar de beheerpoort, zoals
   `meldingen-naar-beheerconsole` nu: het stelselportaal (`fb-m6c`) naar de uitvraag (`mpfb-8wh`) en het
   stelselregister (`mpfs-rab`). Het magazijnportaal draait naast zijn magazijn in dezelfde deployment
   van `mpfm-w3h` en bereikt `<component>-<deployment>:28090` zonder extra regel. Op Fundament een
   `NetworkPolicy` op de beheerpoort.
2. **Token.** Een eigen bearer-token per dienst, `BEHEERPORTAAL_TOKEN`, dat het portaal meestuurt.
   Het geldt **alleen** voor `/q/beheerportaal/`, en de tokens van de meetgegevens
   (`METRICS_AUTH_TOKEN`, `BEHEERPOORT_EXTRA_TOKEN`) gelden daar niet. Nu laat
   `BeheerpoortBeveiliging` elk ingesteld token toe op de hele beheerpoort; een scraper die meetwaarden
   leest, mag geen beheerhandeling kunnen doen. `BeheerpoortToegang` krijgt daarvoor een toewijzing van
   token naar pad, met dezelfde regels als nu: zonder token dicht buiten `dev`/`test`, vergelijken in
   constante tijd, minimaal 32 tekens, en een greppable regel in de log (`BEHEERPORTAAL_ZONDER_TOKEN`).
3. **De gebruiker.** Het portaal zelf staat achter de inlogmuur van het platform. Wie het portaal mag
   gebruiken en welke rol daarbij hoort, is #1798; de dienst vertrouwt het portaal en niet de
   eindgebruiker. Een beheerhandeling legt vast welke beheerder hem deed (#1799); het portaal geeft die
   identiteit mee in een header, en de dienst neemt hem op in zijn eigen vastlegging.

## 2. Het contract: OpenAPI-first, met routes met de hand

Elke dienst met een beheerportaal-API krijgt een eigen spec naast de publieke:
`src/main/resources/openapi/<dienst>-beheerportaal-api.yaml`. Gescheiden, omdat de publieke spec op
`/openapi.json` gepubliceerd wordt en de beheerportaal-API niet bekend hoeft te zijn bij wie de
dienst van buiten aanroept.

De beheerpoort kent alleen Vert.x-routes, geen JAX-RS. Een gegenereerde interface heeft daar niets om
aan te hangen. Daarom:

- **De modellen** genereert `openapi-generator` uit de beheerportaal-spec, net als nu (een tweede
  execution met `generateApis=false`). Zo blijft de spec de bron van de vorm van elk antwoord.
- **De routes** schrijft de dienst met de hand op de `ManagementInterface`, zoals `MeldingenWebhook`.
- **Een contracttest per route** valideert verzoek en antwoord tegen de spec met
  `openapi-request-validator-restassured`, voor succes en voor elke fout. Daarmee vangt de build wat
  de compiler bij de publieke API vangt.
- **Dezelfde conventies** als de publieke API: `/v1` in het pad, camelCase JSON, fouten als
  `application/problem+json` met de bestaande foutcodes, `API-Version` in elk antwoord, en voor 5xx de
  gemaskeerde melding met correlation-id. De spec zelf staat op `/q/beheerportaal/v1/openapi.json`,
  ook op de beheerpoort.
- **Lezen en handelen gescheiden.** `GET` leest toestand; een beheerhandeling is een `POST` op een
  eigen pad (`.../_<handeling>`, zoals `_verlengen` bij de sessies) en is idempotent waar dat kan.

## 3. Toestand uit de monitoring

Een portaal toont de toestand van nu. Wat in de tijd verloopt (verkeer, fouten, achterstand) staat op
de dashboards; het portaal linkt daarheen (hoofdstuk 4).

- **Meetwaarden** leest het portaal met een instant query op de HTTP-API van Prometheus
  (`GET /api/v1/query`). Dat zijn dezelfde reeksen als op de dashboards en in de meldingen, met de
  labels die `Meetfilters` zet (`dienst`, `omgeving`, en bij het magazijn `magazijn`). Op ZAD is dat de
  Prometheus van `fb-bva` (`test-prometheus:9090`), bereikbaar met een cross-domain-access-regel per
  portaal; het adres komt uit `BEHEERPORTAAL_PROMETHEUS_URL`.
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

## Wat dit nog niet regelt

- **De eerste route.** Er is nog geen scherm met gegevens van een dienst. De eerste route, met het
  token per pad in `BeheerpoortToegang` en de bijbehorende netwerkregel, komt met dat scherm: de
  aansluitstatus (#1802) of de publicatie-wachtrij (#1803).
- **Rollen** (#1798) en **vastleggen wie wat deed** (#1799).
