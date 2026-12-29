# CLAUDE.md - Projectcontext voor AI-assistentie

## Project

MOZa PoC Federatief Berichtenstelsel (FBS) - Proof of Concept binnen MijnOverheid Zakelijk.
Monorepo met Maven, Quarkus en Kotlin. Architectuurdocumentatie in Structurizr DSL (C4 model).

## Twee routes voor het ophalen van berichten

Berichten ophalen kan langs twee routes. Ze staan los van elkaar en hebben elk hun eigen regels.
Bepaal bij elke taak eerst welke route hij raakt, en vraag het als dat niet blijkt. Neem geen
patroon, header of begrip over van de andere route.

| | Uitvraagroute | App-route |
|---|---|---|
| Keten | portaal → berichtenuitvraag → magazijnen | Berichten-app → magazijnen, zonder portaal en uitvraag |
| Stand | gebouwd | verkenning; waar ontwerp en code staan, zegt het regelbestand |
| Verbinding met het magazijn | FSC tussen organisaties (inway, outway, grant-hash) | HTTPS volgens de standaard *FSC voor Burgers*, zonder inway of outway |
| Wie is de ontvanger | header `X-Ontvanger` | het credential van de App Manager, nooit `X-Ontvanger` |
| Sessie | inlogsessie van het portaal, header `X-Sessie` | magazijnsessie, per magazijn, `Authorization: Bearer` |
| Welke magazijnen | `Magazijnregister`-facade | stelseldocument van het stelselregister |
| Samenvoegen en bewaren | sessiecache (Redis) | in de app |
| Eigen code | `services/berichtenuitvraag`, `libraries/fbs-berichtensessiecache` | `libraries/fbs-rechtstreeks`, `demo/app-manager`, `demo/berichten-app` |
| Regels | `.claude/rules/uitvraagroute.md` | `.claude/rules/app-route.md` |

- **Gedeeld:** het magazijn, de magazijn-simulator, `demo-personas`, `fbs-kern`, `fbs-common` en
  `fbs-magazijnregister` (voedt de uitvraag én het stelseldocument dat de app leest). Een wijziging daar
  voor de ene route verandert het gedrag van de andere niet; noem in de PR voor welke route hij is.
  Het stelselregister hoort bij de app-route; daarnaast leest de beheerconsole het.
- **Namen:** schrijf "uitvraagroute" en "app-route". Vermijd "FSC-route" (FSC komt in beide voor),
  "BUS" en, waar beide routes in beeld zijn, kaal "sessie". In de architectuur heet de app-route
  *Rechtstreeks ophalen*; in code van de uitvraagroute is "rechtstreeks" een gewoon woord, vaak "zonder
  outway" en soms "zonder uitvraag". Lees daar de context.
- **Regelbestanden** laden pas als je een bestand van die route met Read, Edit of Write opent, en niet
  door `grep`, `sed` of `git show`. Werk je zo, of gaat het om een vraag of ontwerp zonder code, lees
  het regelbestand dan eerst zelf.
- **Subagents:** noem de route in de opdracht. De ingebouwde Explore en Plan krijgen dit bestand niet.

## Taal

Communicatie in het Nederlands. Code en technische termen in het Engels waar gangbaar.

Grens tussen NL en EN — geldt voor identifiers én comments/KDoc:
- **Domeinbegrippen blijven Nederlands:** bericht, magazijn, ontvanger, afzender, ophalen, aanleveren, sessie. Ook in code (`meldFout`, `toegestaan`, `drempel`).
- **Vaste technische idiomen blijven Engels en worden NIET vertaald.** Patroon-, concurrency- en infrastructuurjargon hebben een herkenbare Engelse standaardvorm; vertalen maakt ze juist minder leesbaar. Voorbeelden: circuit breaker, bulkhead, (half-open) probe, acquire/release pairing, starvation, retry, backoff, batch, timeout, permit, semaphore, stream, connection, push, **root**. Dus `probe`/`pairing`/`starvation`/`stream`/`connection`/`push`/`root`/`batch`, niet `proef`/`paring`/`uithongeren`/`stroom`/`verbinding`/`duw`/`wortel`/`partij` — ook niet in samenstellingen: `module-root`, `root-pom`.
- **Werkwoorden vertalen wél, en dan naar de Nederlandse vakterm.** `call`/`caller` wordt `aanroepen`/`aanroeper`, niet `bellen`/`beller`; kun je geen natuurlijke Nederlandse vorm vinden, laat het dan Engels staan.
- **Twijfel?** Is de Engelse vorm de term die in de docs/libraries van dát patroon staat? Dan niet vertalen.
- **Uitzondering: user-facing tekst.** Deze grens geldt voor identifiers en code-comments, niet voor Nederlandse tekst die rechtstreeks aan een gebruiker of operator getoond wordt (foutmeldingen, UI-labels, alerts). Die blijft Nederlands, ook als de onderliggende oorzaak een technisch idioom is: een UI-string als `'geen verbinding: ' + fout` is prima, ook al heet de variabele in de code zelf `connection`.

## Technische stack

- **Build:** Maven monorepo (parent POM + modules), Maven wrapper (`./mvnw`)
- **Runtime:** Quarkus 3.x, Java 21
- **Taal:** Kotlin (JVM 21, all-open plugin voor CDI/JAX-RS)
- **API:** OpenAPI-first (`jaxrs-spec` generator, `interfaceOnly=true`), gegenereerde Java interfaces die Kotlin resources implementeren
- **REST:** RESTEasy Reactive + Jackson
- **Persistentie:** berichtenmagazijn-specifiek: PostgreSQL 18 + Hibernate ORM Panache. Tests via Quarkus Dev Services (Testcontainers); dev via `compose.yaml`. Geen H2. Het magazijn heeft geen cache. Het Logboek Dataverwerkingen (LDV) schrijft daarnaast naar zijn eigen PostgreSQL — elke service naar de database van zijn eigen deployment (`LDV_DBMS=postgresql`, default; `clickhouse` blijft een werkend alternatief).
- **Validatie:** Hibernate Validator (Bean Validation via gegenereerde interface-annotaties)
- **Test:** JUnit 5 + REST-assured + QuarkusTest

## Architectuurprincipes

- **OpenAPI-first:** De OpenAPI spec per service (`berichtenuitvraag-api.yaml`, `berichtenmagazijn-api.yaml`, `stelselregister-api.yaml`, `beheerconsole-api.yaml`) is de bron van waarheid. Interfaces worden gegenereerd; Kotlin resources implementeren deze. De sessiecache en het magazijnregister zijn interne libraries zonder eigen API-spec: hun CDI-facades (`Sessiecache`, `Magazijnregister`) zijn daar het contract. Uitzondering: de beheerportaal-API op de beheerpoort krijgt een eigen spec buiten `openapi/` (anders publiceert SmallRye hem mee), gegenereerde modellen en routes met de hand, omdat de beheerpoort geen JAX-RS kent (besluit in `docs/beheerportaal-api.md`; eerste route: de publicatie-wachtrij van het magazijn).
- **Functionele packages:** `berichten/`, `magazijn/`, `notificatie/`, `sessie/` — niet technisch (`controller/`, `service/`).
- **NL API Design Rules:** `/api/v1` prefix, camelCase JSON, `application/problem+json` fouten (RFC 9457), `API-Version` header, HAL `_links`. Spec valideren met de ADR-linter (zie Tooling).
- **ExceptionMappers in fbs-common:** `ProblemExceptionMapper` (WebApplicationException, maskeert 5xx met correlation-id; een 405 krijgt de `Allow` uit de spec in `fbs.openapi.spec`, want Quarkus REST zet die niet), `ConstraintViolationExceptionMapper` (Bean Validation), `DomainValidationExceptionMapper` (domein-invarianten), `JsonProcessingExceptionMapper`/`MismatchedInputExceptionMapper` (Jackson, zonder originalMessage lek), `UncaughtExceptionMapper` (vangnet voor alle overige `Exception`s, 500 + correlation-id). Gedeelde response-helpers: `problemResponse(...)` en `maskedServerErrorProblem(...)` in `ProblemResponses.kt`.
- **BSN/PII-handling:** elfproef-validatie via `Bsn`/`Rsin` (in `fbs-kern`). BSN nooit in URL of spec. Bij ophalen en beheren op de uitvraagroute gaat hij alleen via de header `X-Ontvanger: BSN:<waarde>`; aanleveren, aanmelden en de Profiel-service dragen hem in de body. Op de app-route komt de ontvanger uit het credential. BSN nooit in applicatie-logs (`.type` mag, `.waarde` niet), op geen enkel niveau, ook niet via de melding van een bibliotheek-exceptie (Jackson, Bean Validation en JDBC citeren de invoer): een exception mapper en elke andere logregel die zo’n exceptie meekrijgt, geeft `Foutspoor.van(e)` mee in plaats van de exceptie, en een veld als `Veldpad`. Quarkus REST logt een kapotte body of parameter zelf op DEBUG/TRACE (`RequestDeserializeHandler`, `ParameterHandler`, `AbstractResteasyReactiveContext`, `WebApplicationException`): elke dienst zet die vast met `level=INFO` én `min-level=INFO`. De REST-client logt verzoek en antwoord met body op INFO (`org.jboss.resteasy.reactive.client.logging`): die staat vast op `WARN`; haar JSON-lezer citeert op DEBUG een onleesbaar antwoord en staat vast op `INFO`. Vert.x citeert op ERROR een antwoord dat geen geldige HTTP is (`io.vertx.core.net.impl.ConnectionBase`): die staat op `OFF` in elke dienst met een REST-client. Een dienst met inloggen (quarkus-oidc) zet de categorieën uit die bij een mislukte tokencontrole het hele token citeren, met naam en e-mail. Hibernate en de PostgreSQL-driver loggen hele rijen op DEBUG en TRACE; het magazijn zet die categorieën vast op `INFO`. De lijsten staan in `fbs-testhulp` (`QUARKUS_REST_MET_INVOER`, `REST_CLIENT_LOGGING`, `VERTX_MET_ANTWOORD`, `REST_CLIENT_MET_ANTWOORD`, `QUARKUS_OIDC_MET_TOKEN`, `DATABASE_MET_RIJEN`); een canary per dienst eist dat bij een kapotte body of parameter alleen geklemde categorieën de invoer citeren. Een dienst met PostgreSQL zet `logServerErrorDetail=false` op de applicatie-datasource. LDV's `dataSubjectId` mag de waarde bevatten zolang het endpoint TLS gebruikt (BIO 13.2.1, afgedwongen door `fbs-common/LdvEndpointValidator` in `%prod`/`%staging`/`%acceptatie`).
- **Centrale autorisatie:** `opslag/BerichtAutorisatie.vereisOntvanger(...)` voor alle ontvanger-checks in magazijn-services. Niet dupliceren; wordt later vervangen door AuthZEN PEP (Issue 10).
- **Berichtgrootte = theoretisch plafond, niet realistisch werkpunt:** `Bericht.MAX_INHOUD_BYTES = 1 MiB` is een harde validatiegrens; in de praktijk zijn berichten een paar kilobytes (notificaties, korte mededelingen). Combinaties als "100 berichten × 1 MiB × meegeleverde bijlagen" zijn theoretische worst-cases die in productie niet voorkomen. Geen extra payload-caps, projection-parameters of view-varianten op `GET /berichten` toevoegen "voor het geval dat" — wacht op een concrete productieaanleiding voor je hier complexiteit toevoegt. Wel: `quarkus.http.limits.max-body-size` blijft als vangnet voor inkomende aanlever-requests.

## Conventies

- **GroupId:** `nl.rijksoverheid.moz`
- **Packages:** `nl.rijksoverheid.moz.fbs.<module-naam>.*` — `fbs` reserveert een productnamespace onder de MOZ-organisatie-groupId, zowel voor services als voor gedeelde libraries.
- **Monorepo structuur:** drie module-roots met elk een betekenis: `services/<service-naam>/` en `libraries/<library-naam>/` vormen het stelsel, `demo/<module-naam>/` bevat demonstratiecode die nooit in productie draait. `.github/scripts/demo-grens.sh` faalt zodra een pom van het stelsel de naam van een demo-module noemt — als dependency, parent of plugin; andersom mag wel.
- **Actieve modules:** `services/berichtenmagazijn`, `services/berichtenuitvraag` en `services/stelselregister` (publiceert het magazijnregister als ondertekend stelseldocument; geen persoonsgegevens, geen database) en `services/beheerconsole` (beheerschermen in React met het NLDD-designsysteem, gebouwd en geserveerd via Quinoa; toont geen persoonsgegevens van ondernemers, wel naam en rollen van de ingelogde beheerder, zie `docs/plans/2026-11-27-beheerconsole.md`); demonstratiecode in `demo/demo-console` (bedieningspaneel voor demo's), `demo/demo-personas` (de demo-identiteiten, als eigen dienst zodat een berichtenbox ze kan lezen zonder bij het paneel te kunnen) en `demo/magazijn-simulator` (één service die zich als veel magazijnen voordoet, zie `demo/README.md`). Gedeelde libraries: `libraries/fbs-kern` (de regels zonder beans die stelsel én demo delen: identificatienummers met elfproef, `DomainValidationException`/`requireValid`, de vaste `detail`-teksten voor frameworkfouten (`FrameworkfoutDetail`), `Foutspoor` en `Veldpad` voor foutregels zonder invoer, bijlage-weergave en -bestandsnaam; geen Jandex, geen beans — daarom mogen de demo-modules eraan hangen), `libraries/fbs-testhulp` (de `Logvanger` waarmee stelsel en demo toetsen dat er geen persoonsgegevens in de log komen, en de `AfbrekendeServer` die een HTTP-antwoord afbreekt of laat stilvallen; alleen met `<scope>test</scope>` te nemen, en een gewone jar in plaats van een test-jar, omdat de CodeQL-build bij `compile` stopt en een test-jar dan niet vindt), `libraries/fbs-common` (JAX-RS filters, exception mappers, de Profiel-serviceclient met voorkeuren en toestemming, de FSC-outway-headers en -TLS-validatie, en de LDV-validators), `libraries/fbs-magazijnregister` (1:1-koppeling afzender-OIN ↔ magazijn achter de `Magazijnregister`-facade) en `libraries/fbs-berichtensessiecache` (in-process sessiecache achter de `Sessiecache`-facade; alles daarbinnen is `internal`).
- **Magazijnregister:** één magazijn per deelnemende organisatie; het `magazijnId` dat door DTO's/SSE stroomt ís de afzender-OIN (publiek, geen PII). Config-conventie: `magazijnen."<OIN>".{url,naam}` — de map-key is de OIN, dus dubbele OIN's zijn structureel onmogelijk. Beide velden zijn verplicht: `naam` is de weergavenaam die de ondernemer bij elk bericht ziet. `ConfigMagazijnregister` valideert keys/URLs/namen fail-fast bij boot (https-eis buiten dev/test). Consumers (sessiecache-aggregatie, `MagazijnRouter`-routering) lezen uitsluitend de `Magazijnregister`-facade; database-opslag + beheer-interface volgen later.
- **Gegenereerde code:** `target/generated-sources/openapi/` — nooit handmatig aanpassen
- **Versies van afhankelijkheden:** neem een versienummer nooit uit het geheugen; dat loopt achter op wat er sindsdien is uitgebracht, en Dependabot stelt de bump dan direct na de merge voor. Zoek het op met `/nieuwe-afhankelijkheid`, ook voor een regel die je van elders kopieert. Gebruikt de repo hem al, dan dezelfde versie als de rest; beheert een BOM of de parent hem, dan geen eigen versie; anders de nieuwste die past (een Quarkus-extensie volgens het Quarkus-register, npm buiten de cooldown uit `dependabot.yml`). Kies je bewust een oudere, leg de reden dan vast als `ignore`-regel in `.github/dependabot.yml`.
- **Bestandsnamen:** geen spaties in bestands- of mapnamen; gebruik `kebab-case` of `snake_case` (documentatie/markdown/configuratie) of `PascalCase`/`camelCase` (Kotlin/Java sources) — zodat shellscripts, build-tools en CI-pipelines zonder quoting werken.
- **Bruno-collectie:** per service met een OpenAPI-spec hoort een Bruno-collectie onder `bruno/<service-naam>/` (met `bruno.json`, `environments/lokaal.bru` en requests per functioneel pad). Nieuwe endpoints in de OpenAPI-spec krijgen direct een bijbehorende `.bru`-request; zo blijft de collectie een levend exempel van de spec.
- **Tests:** Mock externe clients via `@Mock @ApplicationScoped` CDI beans in test-package
- **Commentaar:** leg het *waarom* vast (niet-evidente beslissing, security-/contract-invariant), niet het *wat* dat de code al toont. Herhaal aan een call-site niet wat de KDoc van de aangeroepen functie/veld al beschrijft. Houd het kort: condenseer rationale tot enkele regels; laat opsommingen/voorbeelden weg die niets verduidelijken. Ga uit van werken-naar-productie — geen "PoC"/"voorlopig"/productie-twijfel in comments; verwijs naar toekomstig werk alleen via `TODO(#ticket)`. Geen verwijzingen naar review-iteratie-bevindingen (`K1`, `B7`, `W3`, etc.) in comments of test-namen — die labels zijn buiten de oorspronkelijke review-sessie niet terug te vinden en rotten. Beschrijf het probleem zelf, niet hoe het ontdekt werd. Verwijs evenmin naar CLAUDE.md-regels of -secties (`zie CLAUDE.md ...`) in comments — beschrijf de regel/het waarom zelf, zodat een comment zonder CLAUDE.md leesbaar blijft.

## Padgebonden regels

Naast de twee routes staan in `.claude/rules/` de regels die alleen voor bepaalde bestanden gelden:
`kotlin-stijl.md` (lege regels in `*.kt`), `database.md` (migraties, entiteiten en hun tests) en
`ci.md` (`.github/`: de gedeelde scripts, en waar een ZAD-project-id nog meer staat). Ze laden pas
bij Read, Edit of Write van zo'n bestand; werk je via `grep`, `sed` of `git show`, lees het
regelbestand dan zelf.

## Database & migraties

Surrogate PK, FK's via `<parent>_db_id`, RESTRICT in plaats van CASCADE, immutable
Flyway-migraties, in tests opruimen van child naar parent, geen `@Lob byte[]`: uitgewerkt in
`.claude/rules/database.md`.

## Quarkus configuratie

- **Security-headers staan op de Vert.x-laag, niet in config of een JAX-RS-filter:** `fbs-common/SecurityHeaders` bepaalt de waarden, `SecurityHeadersRegistratie` plaatst ze via een `headersEndHandler` met `set`. Dat is de enige laag waar een header te *vervangen* is; `quarkus.http.header.*` en `quarkus.http.filter.*` vóegen toe en kennen bovendien één pad per headernaam. Twee lagen naast elkaar leverde eerder elke header dubbel op — en twee CSP-headers doorsnijdt een browser tot de strengste, dus een padspecifieke waarde is zo niet uit te drukken. Voeg security-headers voor de **stelsel-diensten** dus niet toe in `application.properties` of in een `ContainerResponseFilter`. De demo-modules hangen bewust niet aan `fbs-common` en zetten ze wél in hun eigen `application.properties` — daar is dat de juiste plek.
- **`SecurityHeadersRegistratie` staat per dienst, niet in fbs-common:** alleen de wáárden zijn gedeeld. Elke consumer van `fbs-common` erft de jandex-index en dus elke bean daarin, ook `fbs-berichtensessiecache` — een library die een Quarkus zónder HTTP-laag start en daardoor omviel op een `ClassNotFoundException` voor `Filters` (de Vert.x-runtime stond er als `provided` niet op). Een bibliotheek die door niet-HTTP-consumers wordt gebruikt, hoort geen HTTP-bedrading te bevatten. De kopieën van magazijn, uitvraag en stelselregister moeten identiek blijven; die van de beheerconsole wijkt bewust af (policy voor de webapp, `no-cache` op het app-document). Een volgende dienst krijgt zijn eigen kopie.
- **CSP verschilt per pad:** API-paden (inclusief `/openapi.json`) krijgen `default-src 'none'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'`; alles onder het non-application root-pad (`/q`) houdt alleen `frame-ancestors 'none'`, want Swagger UI en de dev-UI laden hun eigen script en stylesheet. Let op: Quarkus levert `quarkus.http.non-application-root-path` relatief terug (`q`, niet `/q`).
- **Een `inline`-bijlage mag same-origin geframed worden:** die responses krijgen `SAMEORIGIN` + `frame-ancestors 'self'` (plus `img-src`/`object-src 'self'`, anders blijft de weergave leeg). De beslissing hangt aan de `Content-Disposition` die er al op staat en niet aan het pad — zo zijn "mag getoond worden" en "mag ingesloten worden" per definitie dezelfde verzameling. Toegestaan binnen NCSC U/PW.03-04 (`SAMEORIGIN` "indien functioneel noodzakelijk"; `frame-ancestors: none of self`); een benóémde vreemde origin valt buiten die norm. De internet.nl-toets is ruimer: die slaagt zodra `frame-ancestors` `'self'` of `'none'` bevat, ook met andere origins ernaast (`checks/tasks/http_headers.py` in internetstandards/Internet.nl), dus een groene toets bewijst niet dat aan de NCSC-norm is voldaan.
- **`/openapi.json` expliciet configureren:** ADR-vereiste; default Quarkus-path is `/q/openapi`. Alle diensten hebben `quarkus.smallrye-openapi.path=/openapi.json`, en leveren hetzelfde document ook onder het basisadres (`/api/v1/openapi.json`, pad in de spec, `specificatie/SpecificatieResource`); zo slaagt de ADR-lint. Magazijn, uitvraag en beheerconsole zetten `Access-Control-Allow-Origin: *` op alleen dat pad; het stelselregister is als geheel publiek, en zijn CORS-configuratie zet de `Origin` van het verzoek terug. Het gepubliceerde document ís de geschreven spec (`quarkus.smallrye-openapi.additional-docs-directory=openapi` met `mp.openapi.scan.disable=true`): het skelet dat SmallRye uit de code afleidt mist servers, contact, headers en foutresponses, en haalt de ADR-toets niet. `GepubliceerdeSpecTest` per dienst eist gelijkheid; zet dus geen `info-title`/`info-version` in de config, die overschrijven het document. Het magazijnportaal van de beheerconsole publiceert de spec min wat `x-beheerportaal: stelsel` draagt; `MagazijnportaalTest` toetst dat.
- **Meetgegevens op de beheerpoort, health op de applicatiepoort:** `quarkus.management.enabled=true` met `quarkus.management.port=2${quarkus.http.port}` (8090 → 28090) en `quarkus.management.host=${quarkus.http.host}`, zodat `/q/metrics` niet via het publieke adres komt en diensten in één netns niet botsen. `quarkus.smallrye-health.management.enabled=false` en `quarkus.smallrye-openapi.management.enabled=false` houden `/q/health` en `/openapi.json` waar ZAD, Kubernetes en het statusdashboard ze lezen. De beheerpoort eist het bearer-token uit `METRICS_AUTH_TOKEN` (`BeheerpoortBeveiliging` per dienst, de regel in `fbs-common/BeheerpoortToegang`); zonder token is hij alleen in `dev`/`test` open. Op ZAD koppelt `.github/scripts/meetgegevens-scraper.sh` de dienst `metrics-scraper` aan het component. Zie `docs/operations/meetgegevens.md`.
- **`quarkus.jackson.serialization-inclusion=non_null`:** optionele HAL-velden (bv. `_links.next` op laatste pagina) moeten afwezig zijn i.p.v. `null`, anders faalt `swagger-request-validator` op de Problem-schema-check.
- **Dynamic Content-Type pattern:** voor endpoints met variabel MIME-type (bv. bijlage-download) — OpenAPI `content: '*/*':` + een `ContainerResponseFilter` die `Content-Type` overschrijft uit een unieke request-property. **NameBinding (`@NameBinding`) werkt niet** op override-methodes vanuit gegenereerde JAX-RS interfaces in Quarkus REST; property-driven gating is de werkbare guard (zie `BijlageContentTypeFilter`).
- **Een dienst zonder logboek zet `fbs.logboek.afwezig=true`:** `fbs-common` levert ook onderdelen voor diensten die persoonsgegevens verwerken. Het stelselregister en de beheerconsole doen dat niet en sluiten ze uit: de validators via `quarkus.arc.exclude-types`, en `LogboekContextDefaultFilter` via deze build-time-property — `exclude-types` haalt een JAX-RS-provider wel uit CDI maar niet uit de registratie als filter, en dan draait hij zonder zijn injectie.

## Build & test commando's

> **Altijd `clean` vóór `test`/`verify`.** We wisselen vaak van branch en delen de
> sources via een bind mount; een achtergebleven `target/` van een andere branch-state
> laat Surefire stale `.class`-bestanden draaien → misleidende `NoSuchMethodError`/
> "Failed to start quarkus"-fouten in ongewijzigde code. `mvn clean ...` voorkomt dit.

De volledige ontwikkelgids (tests per module, gates, linting, tweede magazijn, de gekoppelde demo,
configuratie) staat in `docs/ontwikkelen.md`; houd dat bestand leidend en werk het bij als deze
commando's wijzigen.

```bash
# Tests draaien hun eigen infra via Dev Services; compose is voor dev-mode.
docker compose up -d                                             # Redis, WireMock, PostgreSQL (dev-mode)
./mvnw clean test -pl libraries/fbs-kern -am                     # Tests fbs-kern (pure JVM)
./mvnw clean test -pl libraries/fbs-common -am                   # Tests fbs-common (pure JVM)
./mvnw clean test -pl libraries/fbs-magazijnregister -am         # Tests magazijnregister-library (pure JVM)
./mvnw clean test -pl libraries/fbs-berichtensessiecache -am     # Tests sessiecache-library (Docker vereist)
./mvnw clean test -pl demo/demo-console -am                      # Tests demo-console (Docker vereist voor één Redis-test)
./mvnw clean test -pl demo/demo-personas -am                     # Tests personadienst (pure JVM + één @QuarkusTest)
./mvnw clean test -pl demo/magazijn-simulator -am                 # Tests magazijn-simulator (Docker vereist)
./mvnw clean test -pl services/berichtenuitvraag -am             # Tests berichtenuitvraag (Docker vereist)
./mvnw clean test -pl services/berichtenmagazijn -am             # Tests berichtenmagazijn (Docker vereist)
./mvnw clean test -pl services/stelselregister -am               # Tests stelselregister (geen Docker; testsleutels via keytool)
./mvnw clean test -pl services/beheerconsole -am                 # Tests beheerconsole (geen Docker; Quinoa installeert Node, bouwt de app en draait haar tests)
./mvnw clean verify -pl services/berichtenmagazijn -am           # Volledige suite + JaCoCo + detekt
./mvnw clean verify -pl services/berichtenuitvraag,demo/demo-console -am -T 1C   # Modules parallel
./mvnw clean test -pl services/berichtenuitvraag -am -Dtest='Klasse' \
  -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true     # Alleen geraakte klassen, zonder gate
./mvnw compile quarkus:dev -pl services/berichtenuitvraag -am    # Dev mode (poort 8086)
./mvnw compile quarkus:dev -pl services/berichtenmagazijn -am    # Dev mode (poort 8090)
```

`compile` en `-am` horen bij `quarkus:dev`: zonder die twee draait Maven alleen het dev-goal en
faalt de resolution van de `libraries/`-jars die nog niet in de lokale Maven-repository staan.
De JaCoCo-90%-gate hangt aan de fase `test`, detekt aan `verify`.

**Na een clusterproef ligt de keuze bij de gebruiker.** `charts/fundament-testcluster.sh` en
`charts/lokaal-testcluster.sh` laten clusters achter die ook zonder verkeer stroom kosten: op
batterij gemeten bijna een derde van het verbruik bij stilstand. Draaide de proef vanuit Claude,
vraag dan na afloop of de opstelling mag blijven draaien, gepauzeerd of opgeruimd moet worden, met
pauzeren of opruimen als aanbeveling; beslis het niet zelf. Pauzeer en hervat de Fundament-clusters
met `k3d cluster stop`/`start` via `mise exec` in de worktree die het script noemt (`k3d` staat niet
op het PATH), zoals Fundaments eigen `cluster-start`, nooit met `docker stop`/`start`: k3d zet bij het
starten ook de adressen van het netwerk opnieuw in CoreDNS.

### Build- en test-warnings nalopen

Bij elke wijziging de build-/test-output op waarschuwingen controleren en per stuk
oplossen of bewust accepteren-met-reden. "Build groen" is alleen een betrouwbaar
kwaliteitssignaal als er geen onverklaarde nieuwe waarschuwingen bij komen. Nieuwe,
onverklaarde waarschuwingen blokkeren een PR tot ze getrieerd zijn.

De bewust geaccepteerde waarschuwingen staan op één plek: de skill `/warnings-triage`
(`.claude/skills/warnings-triage/SKILL.md`). Accepteer je er een, voeg hem daar toe.

## ZAD deploy & GitOps (debug)

De volledige debug-gids staat in [`docs/operations/zad-gitops.md`](docs/operations/zad-gitops.md):
de zes ZAD-eigenschappen die bepalen wat een component wél en niet kan, de drie GitOps-lagen met
de grond-waarheid per laag, de `zadctl`-commando's (incl. inloggen vanuit een container) en de
valkuilen. Lees dat bestand vóór je een falende deploy of een vastgelopen preview onderzoekt.

Wat je hoe dan ook moet weten:

- **Git is de bron van waarheid, niet de cluster.** Argo-Applications hebben `selfHeal: true` +
  `prune: true`, dus een directe `kubectl`- of live-OM-wijziging aan een draaiende deployment wordt
  teruggedraaid. Reactiveren en schalen gaat via OM, dat commit naar de Git-repo die Argo volgt.
- **Projecten (project-id = OM-project):** `berichtenuitvraag` = `mpfb-8wh`,
  `magazijnen` = `mpfm-w3h`, `externe-stubs` = `mpfpsm-lcl`, `stelselregister` = `mpfs-rab`, `beheerconsole` = `fb-m6c`; de monitoring van `test` staat in `fbs-beheer` = `fb-bva` (`demo/environment/zad-beheer/`, zonder previews). Deployment-namen: `test` (baseline,
  push→main) en `pr-<n>` (previews). Waar een id nog meer staat, zegt `.claude/rules/ci.md`.
- **`DELETE /api/v2/projects/{p}/{d}` is DESTRUCTIEF.** Het draait Argo `prune`+`Delete` en, voor
  projecten met de `postgresql-database`-service, `database_cleanup` → DB-data weg (geverifieerd
  2026-07-02 op magazijnen `mpfm-w3h`). Doe het nooit zonder de gids erbij — en niet om een door
  OM uitgeschakeld component weer aan te zetten: daar volstaat één `zadctl deployment
  update-image` met dezelfde tag.
- **Geen handmatig OM-werk terwijl er een deploy loopt** (`gh run list --workflow "Deploy ZAD"`):
  OM vergrendelt op project. Een projectbrede taak neemt de wachtstap van de lopende deploy over;
  de deploy-stap volgt die taak, en faalt mee als die taak faalt.

## Belangrijke bestanden

| Pad                                    | Beschrijving                                                    |
|----------------------------------------|-----------------------------------------------------------------|
| `pom.xml`                              | Parent POM (Quarkus BOM, Kotlin plugin config)                  |
| `libraries/fbs-magazijnregister/`      | Magazijnregister-library (1:1 OIN↔magazijn, `Magazijnregister`-facade) |
| `libraries/fbs-berichtensessiecache/`  | In-process sessiecache-library (`Sessiecache`-facade, Redis)    |
| `services/berichtenuitvraag/src/main/resources/openapi/berichtenuitvraag-api.yaml` | OpenAPI spec frontend-API |
| `libraries/fbs-kern/`                  | Regels zonder beans voor stelsel én demo: `identificatie/` (BSN/RSIN/KVK/OIN), `bijlage/`, `exception/` (`DomainValidationException`, `FrameworkfoutDetail`, `Foutspoor`, `Veldpad`). Nooit een bean, filter of Jandex-index toevoegen: dan erft elke demo-module die mee |
| `libraries/fbs-common/`                | Gedeeld cross-cutting: JAX-RS filters, exception mappers, `profiel/` (Profiel-serviceclient, voorkeuren, toestemming), `fsc/` (outway-headers, outbound-TLS) en de LDV-validators |
| `demo/`                                | Demonstratiecode: modules, FSC-harness, stubgenerator — nooit productie (`demo/README.md`) |
| `demo/demo-personas/`                  | De demo-identiteiten als eigen dienst (`GET /api/demo/personas`); apart van het paneel zodat een berichtenbox de lijst kan lezen zonder bij de knoppen te kunnen |
| `demo/demo-console/`                   | Demo-bedieningspaneel (geen JaCoCo-gate; pure-JVM-tests en `@QuarkusTest`s zonder Docker, plus één test die het eigen Lua-script tegen een echte Redis draait: Docker vereist) |
| `demo/magazijn-simulator/`             | Eén service die zich als veel magazijnen voordoet, per pad-prefix `/magazijn/<OIN>`. Genereert uit `berichtenmagazijn-api.yaml` van het echte magazijn — die koppeling is een pad-verwijzing (`api.spec.file`) en staat niet in de reactor-graaf |
| `demo/up.sh`, `demo/smoke.sh`   | De demo-stack draaien op Docker of podman (`up`/`down`/`ps`/`compose`) en er een rookproef overheen halen. De modus-keuze (docker, bridge, hostnet) staat in `demo/lib/podman-modus.sh` en wordt gedeeld met `demo/environment/<peer>/deploy/local/up.sh` |
| `services/berichtenmagazijn/pom.xml`   | Module POM (OpenAPI generator, PostgreSQL + Flyway, JPA, Fault Tolerance) |
| `services/berichtenmagazijn/src/main/resources/openapi/berichtenmagazijn-api.yaml` | OpenAPI spec Aanlever API |
| `services/stelselregister/`            | Het magazijnregister als ondertekend stelseldocument (JWS, ES256). Sleutel uit een PKCS#12-keystore; een wegwerpketen alleen in ontwikkel- en testmodus, gekoppeld aan de launch mode |
| `services/beheerconsole/`              | Beheerconsole: Quarkus met Quinoa, de React-app in `src/main/webui` (`shell/` gedeelde opmaak, `onderdelen/<naam>/` de schermen). Levert twee portalen uit één bron, gekozen bij het bouwen met `beheerconsole.portaal` (`stelsel`, `magazijn`): `@IfBuildProperty` in de backend, `src/portalen/` in de app, `x-beheerportaal` in de spec (README). Logt zelf in bij Keycloak (`quarkus-oidc`), met drie rollen per portaal en `@RolesAllowed` per resource (README, "Inloggen en rollen"). Opgezet om later met `MinBZK/moza-nmc-portaal` samen te gaan. npm-versies exact gepind, `npm ci` tegen de lockfile |
| `services/stelselregister/src/main/resources/openapi/stelselregister-api.yaml` | OpenAPI spec stelseldocument, met de verificatiestappen voor afnemers |
| `docs/analyse-rollen-beheerportalen.md` | De rollen in de beheerportalen (meekijker, beheerder, logboekinzage), waar ze vandaan komen en hoe ze op de keten-autorisatie (AuthZEN) aansluiten |
| `docs/beheerportaal-api.md`            | Hoe een beheerportaal een dienst bevraagt en bedient (beheerpoort, eigen token per pad, eigen spec), de toestand uit Prometheus leest en naar een dashboard linkt |
| `docs/stelseldocument-toepassingsprofiel.md` | Hoe FBS het stelseldocument uit BK Connect invult: vorm, geldigheid, verificatie, afwijkingen |
| `demo/environment/stelselregister/`    | Sleutelketen voor de demo (`pki/maak-keten.sh`); de inrichting op ZAD staat in `demo/environment/zad-demo/stelselregister.md` |
| `docs/architecture/`                   | C4 model (Structurizr DSL)                                      |
| `docs/ontwikkelen.md`                  | Lokale ontwikkelgids: tests, kwaliteitsgates, linting, tweede magazijn, de demo met de Berichtenbox van het portaal, configuratie |
| `docs/demo-runbook.md`                 | De demo opzetten en spelen: images bouwen (jib), stub-artefacten genereren, stack starten, poorten, persona's, bedieningspaneel, scenario's en valkuilen |
| `docs/operator-handleiding*.md`        | Productie-overrides per service (magazijn en uitvraag), incl. de onveilige kleppen en hun alert-tokens; voor het stelselregister de ondertekensleutel |
| `docs/operations/`                     | Operationele notities per onderwerp: `zad-gitops.md` (deploy-debug), `statusdashboard.md` (Gatus-bewaking van `test` en de Redis-knop-aankondiging), `meetgegevens.md` (beheerpoort en `/q/metrics`), `profiel-404-alert.md`, `redisearch-schema-bump.md` |
| `beheer/`                              | Grafana-dashboards (`dashboards/`) en Prometheus-alertregels (`meldingen/`) per dienst, onderdeel van het product. Ze kiezen op de labels `dienst`, `omgeving` en (magazijn) `magazijn` die `Meetfilters` op elke reeks zet; `BeheerbestandenTest` per dienst eist dat elke genoemde meetwaarde met zijn labels bestaat, en leest de `expr` van een alertregel per tekstregel (dus kaal op één regel). `.github/scripts/test-beheer-meldingen.sh` draait de promtool-toetsen in `beheer/meldingen/toetsen.yml` |
| `bruno/<service-naam>/`                | Bruno-collectie per service (handmatige / exploratieve API-requests tegen de lokale dev-mode) |
| `charts/fbs-dienst/`                   | Generieke Helm-chart voor uitvraag, magazijn, magazijnportaal en stelselregister op een cluster buiten ZAD (Fundament): values per dienst in `diensten/`, `common` gevendord van mijn-bureau-infra (niet hier wijzigen, zie `HERKOMST.md`). `charts/controleer.sh` toetst zonder cluster en draait in `ci-scripts.yml`; `charts/lokaal-testcluster.sh` is de proef op k3d |
| `charts/fbs-demo/`                     | De demo op Fundament: de Berichtenbox van het portaal, bedieningspaneel (achter een wachtwoord), personas, simulator, stubs, Toxiproxy en Redis als één chart, plus de values onder `stelsel/` waarmee vier releases van `fbs-dienst` erin passen. Stelselcharts verwijzen niet naar `fbs-demo`; `charts/policy/demo/` toetst de vijf releases samen |
| `compose.yaml`                         | Lokale dev-omgeving (Redis, WireMock, PostgreSQL, magazijn-simulator) en de demo-stack met de Berichtenbox van het MOZa-portaal (`portaal`). Die image-regel is de enige pin van de Berichtenbox, lokaal én op ZAD: `.github/scripts/portaal-image.sh` leest hem voor de deploy, het ZAD-creatiescript en de Fundament-installatie. Zo ook voor Prometheus, Alertmanager en Grafana: `.github/scripts/compose-image.sh` leest hun pin voor de promtool-toetsen en de beheeromgeving op ZAD, zodat een Dependabot-bump in één PR compleet is |
| `compose.portaal-versie.yaml`           | Overlay om de lokale Berichtenbox op een andere versie van het portaal te zetten dan de gepinde digest (`PORTAAL_IMAGE`); `compose.portaal-lokaal.yaml` bouwt hem uit een lokale checkout |
| `.github/workflows/`, `.github/scripts/` | CI: tests + coverage, detekt, CodeQL, Scorecard, ClusterFuzzLite, pin-consistentie, architectuursite, FSC-harness en ZAD-deploy. De gedeelde scripts en hun suites staan beschreven in `.claude/rules/ci.md` |

## Omgevingsvariabelen

| Variabele               | Default | Beschrijving                                                                                                     |
|-------------------------|---------|--------------------------------------------------------------------------------------------------------------------|
| `LDV_DBMS`             | `postgresql` | Backend voor het Logboek Dataverwerkingen (`postgresql` of `clickhouse`) |
| `LDV_POSTGRES_URL`     | per profiel | JDBC-URL van het logboek; buiten dev/test TLS-verplicht |
| `LDV_POSTGRES_USERNAME`, `LDV_POSTGRES_PASSWORD` | per profiel | LDV-credentials |
| `REDIS_HOSTS`          | per profiel | Adres van de tijdelijke berichtenopslag; buiten dev/test `rediss://` verplicht (`RedisVerbindingValidator`) |
| `REDIS_PASSWORD`       | per profiel | Wachtwoord van de berichtenopslag; buiten dev/test verplicht |
| `FBS_REDIS_UNSAFE_ALLOW_PLAINTEXT` | `false` | Zet de TLS-/auth-eis op de berichtenopslag BEWUST uit; logt bij elke boot `REDIS_UNPROTECTED` voor alert-routing |
| `FBS_BEHEERCONSOLE_UNSAFE_ZONDER_ROOT` | `false` | Laat de beheerconsole buiten dev/test BEWUST starten zonder root van de stelselbeheerder (stelseldocument dan niet geverifieerd); logt bij elke boot `STELSELDOCUMENT_NIET_GETOETST` voor alert-routing |
| `MELDINGEN_TOKEN` | leeg | Bearer-token waarmee Alertmanager meldingen naar de beheerconsole stuurt (`POST /q/meldingen` op de beheerpoort 28093). Leeg = in `dev`/`test` open, elders dicht (`MELDINGEN_ZONDER_TOKEN` bij de start) |
| `FBS_OUTWAY_UNSAFE_ALLOW_UNVERIFIED_TLS` | `false` | Staat een `outway`-TLS-configuratie toe die certificaten niet verifieert (`trust-all`, hostnaam-verificatie `NONE`); logt bij elke boot `OUTWAY_TLS_UNVERIFIED` voor alert-routing |
| `QUARKUS_TLS_OUTWAY_TRUST_STORE_PEM_CERTS` | leeg | Trust anchor voor uitgaand verkeer door de eigen FSC-outway; leeg = JVM-default trust-store |
| `MAGAZIJN_A_GRANT_HASH`, `MAGAZIJN_B_GRANT_HASH` | leeg    | Grant-hash van het FSC-contract per magazijn (uitvraag); leeg = rechtstreeks, zonder outway. Op ZAD `test` alleen voor magazijn-a gezet |
| `PROFIEL_SERVICE_GRANT_HASH` | leeg    | Idem voor de Profiel-service (uitvraag én magazijn). Op ZAD `test` alleen op de uitvraag gezet |
| `NOTIFICATIE_URL`, `AANMELD_URL` | per profiel | Bestemmingen van de CloudEvents-push door het magazijn; wijzen naar de eigen outway zodra die push door FSC loopt |
| `NOTIFICATIE_GRANT_HASH` | leeg    | Idem voor de notificatiedienst (magazijn). Alleen samen met `NOTIFICATIE_URL` en `OUTWAY_HOST`: alleen de hash geeft buiten `dev` een configuratiefout, alleen de URL `service not found`. Op ZAD niet gezet |
| `OUTWAY_HOST`          | leeg    | Host van de eigen outway van het magazijn; alleen een downstream-URL op deze host mag met grant-hash de SSRF-blocklist passeren |
| `METRICS_AUTH_TOKEN`   | leeg    | Bearer-token dat de beheerpoort (`/q/metrics`) eist; op ZAD levert de dienst `metrics-scraper` het, en dezelfde waarde aan de Prometheus van het cluster. Leeg = poort open in `dev`/`test`, elders dicht (`BEHEERPOORT_ZONDER_TOKEN` bij de start) |
| `BEHEERPOORT_EXTRA_TOKEN` | leeg | Tweede bearer-token voor de beheerpoort, voor een eigen Prometheus naast die van het platform (het token van ZAD is geheim, ook voor het project). Elk van de twee geeft toegang. Minstens 32 tekens; korter geldt buiten dev/test niet (`BEHEERPOORT_TOKEN_TE_KORT`) |
| `BEHEERPORTAAL_TOKEN`, `BEHEERPORTAAL_TOKEN_VOLGEND` | leeg | Bearer-token van de beheerportaal-API op de beheerpoort van het magazijn (`/q/beheerportaal/v1`), en het volgende om zonder onderbreking te wisselen. Gelden niet op `/q/metrics`, en de tokens hierboven niet op deze API. Minstens 32 tekens. Leeg = open in `dev`/`test`, elders dicht (`BEHEERPORTAAL_ZONDER_TOKEN`) |
| `FBS_BEHEERPOORT_TLS` | leeg | Verplicht buiten dev/test zodra er een `BEHEERPORTAAL_TOKEN` is: `app` (TLS op de beheerpoort) of `podnetwerk` (bewust zonder; logt `BEHEERPOORT_ONVERSLEUTELD`) |
| `BEHEERPORTAAL_OIDC_ISSUER`, `BEHEERPORTAAL_OIDC_CLIENT_ID`, `BEHEERPORTAAL_OIDC_JWKS_URL` | leeg | Waar het magazijn het token controleert van de beheerder die iets vraagt (`X-Beheerder-Token`); issuer en client horen bij elkaar. Leeg = alles wat een beheerder vraagt is een 403 (`BEHEERDER_NIET_VAST_TE_STELLEN` bij de start). `JWKS_URL` alleen als de sleutels niet onder de issuer staan |
| `MAGAZIJN_OIN` | leeg | De OIN van het magazijn naast welk een magazijnportaal draait; de rollen in Keycloak heten `magazijn-<OIN>-<rol>`. Het magazijnportaal start niet zonder geldige OIN, het stelselportaal leest hem niet |
| `MAGAZIJN_BEHEERPOORT_URL` | per profiel | Beheerpoort van het eigen magazijn, waar het magazijnportaal de publicatie-wachtrij leest, met hetzelfde `BEHEERPORTAAL_TOKEN` en `FBS_BEHEERPOORT_TLS` als het magazijn. Leeg = het scherm zegt dat de instellingen niet kloppen (`WACHTRIJ_NIET_INGERICHT` bij de start) |
| `MAGAZIJN_FSC_MANAGER_URL` | leeg | Interne API van de FSC-manager van het eigen magazijn (`https`), waar het magazijnportaal de contracten leest. Vraagt een certificaat van de interne CA (`QUARKUS_TLS_FSCMANAGER_KEY_STORE_PEM_PORTAAL_CERT`, `..._KEY`, `QUARKUS_TLS_FSCMANAGER_TRUST_STORE_PEM_CERTS`), waarmee ook contracten te tekenen en in te trekken zijn: bewust geaccepteerd (`docs/beheerportaal-api.md`), elke start logt `FSC_CERTIFICAAT_KAN_WIJZIGEN`. Leeg = het scherm zegt dat het niet is ingericht |
| `MAGAZIJN_CERTIFICATEN` | leeg | Adressen waarvan het magazijnportaal het certificaat leest, naast het adres in het stelseldocument: `<naam>=<host>:<poort>`, met komma's ertussen (inway, manager) |
| `BEHEERPORTAAL_PROMETHEUS_URL` | leeg | Prometheus met de meetgegevens van het eigen magazijn, waar het magazijnportaal leest of andere diensten bereikbaar zijn en of het wissen loopt. Leeg: de schermen *Afhankelijkheden* en *Controle op wissen* zeggen dat het niet is ingericht. Een adres dat geen volledige URL is of een wachtwoord bevat, houdt de start tegen, net als een client die het certificaat niet controleert. Zonder TLS logt elke start buiten dev en test `PROMETHEUS_ONVERSLEUTELD` |
| `BEHEERPORTAAL_GRAFANA_URL` | leeg | Grafana met de dashboards uit `beheer/`; de schermen *Afhankelijkheden* en *Controle op wissen* linken ernaar. Het is een adres voor de browser van de beheerder. Leeg: geen link. Een adres dat geen volledige URL is, houdt de start tegen, net als een adres met een wachtwoord erin |
| `FBS_MEETGEGEVENS_OMGEVING` | `DEPLOYMENT_NAME`, anders `onbekend` (`lokaal` in dev/test) | Het label `omgeving` op elke reeks; de alertregels in `beheer/` tellen per omgeving en sluiten `pr-*` uit. Zet hem buiten ZAD per omgeving, op het magazijnportaal gelijk aan zijn magazijn: anders vinden *Afhankelijkheden* en *Controle op wissen* geen meetgegevens |

## Plannen

Implementatieplannen worden opgeslagen in `docs/plans/` met oplopend nummer:
- Formaat: `YYYY-MM-DD-korte-beschrijving.md` (bijv. `2026-03-11-monorepo-berichtensessiecache.md`)
- Bevat: context, structuur, stappen, ontwerpkeuzes, verificatie
- Voeg `**Status:**` toe bovenaan (Concept / Uitgevoerd / Verworpen)
- Sla elk plan op bij het afronden, zodat beslissingen traceerbaar blijven

## Git-werkwijze

- **Nooit direct pushen naar `main`.** Alle wijzigingen gaan via een feature branch en een Pull Request.
- Branch naming: `feature/`, `fix/`, `chore/` prefix.
- Bij aanmaken van een pull request **nooit** een reviewer toevoegen.
- **Koppel een PR aan zijn issue, als dat issue er is.** Sluitregel in de PR-body: `Closes MinBZK/MijnOverheidZakelijk#<n>` — mét `owner/repo`, want een kaal `#<n>` wijst naar een PR in déze repo. Cross-repo sluit dat het issue bij het mergen, maar het legt géén development-link: tot die merge staat er op het issue alleen een vermelding. Wil je die link wél vooraf, maak de branch dan aan vanuit het issue — `gh issue develop <n> --repo MinBZK/MijnOverheidZakelijk --branch-repo MinBZK/moza-poc-fbs-berichtenbox --base main --name <branch>` — en open de PR vanaf die branch. Geen issue is geen blokkade: hoort er wel één bij maar bestaat die nog niet, vraag dat dan na bij de opdrachtgever in plaats van er zelf een aan te maken.
- **Een PR die Claude aanmaakt, staat altijd op draft** (`gh pr create --draft`). De opdrachtgever doet eerst zelf een review; pas daarna wordt de PR handmatig ready for review gezet voor de rest van het team. Claude haalt een PR nooit uit draft op eigen initiatief.

## Issues / tickets

Issues staan in `MinBZK/MijnOverheidZakelijk`, niet in deze repo, en hangen onder epic
[#238](https://github.com/MinBZK/MijnOverheidZakelijk/issues/238). Maak er alleen een op verzoek, en
dan met `/nieuw-issue`: die kent de labels, het issue-template, de functionele schrijfwijze voor de
Product Owner en de koppeling als sub-issue aan de juiste groep.

## Teststrategie

Bij elke codewijziging beoordelen of er tests toegevoegd of aangepast moeten worden:

- **Happy én unhappy paths:** Niet alleen het successcenario, maar ook foutgevallen, edge cases en validatiefouten.
- **Creatief denken over inputvariatie:** kies testdata die het gedrag écht uitlokt, niet de makkelijkste die slaagt. Bij collecties/lijsten áltijd minstens leeg, één én meerdere elementen dekken (een lijst van 1 verbergt "geeft eerste/enige terug" i.p.v. "discrimineert per sleutel"); gebruik `@ParameterizedTest` om die cardinaliteiten te bundelen. Denk verder aan grenswaarden, duplicaten, volgorde en null/afwezig.
- **Unit tests** zijn de basis (JUnit 5 + REST-assured).
- **Integratietests** (`@QuarkusTest`) wanneer de wijziging meerdere componenten raakt of externe afhankelijkheden (Redis, REST-clients) betreft.
- **Fuzzing / property-based tests** overwegen bij input-parsing, validatielogica of security-gevoelige code.
- Als integratietests of fuzzing een grote toevoeging vormen, dit eerst voorleggen aan de gebruiker voordat je begint.
- **Coverage:** JaCoCo minimum 90% line coverage (`quarkus-jacoco`), gegenereerde code (`api.**`) uitgesloten. **Let op:** `quarkus-jacoco` telt alleen `@QuarkusTest`-coverage in `jacoco-quarkus.exec` — pure unit-tests (JUnit + MockK zonder Quarkus) dragen NIET bij aan de drempel. Integratietests zijn dus vereist voor code dat alleen via HTTP/CDI bereikbaar is. JaCoCo BUNDLE-exclude pattern MOET `**` gebruiken voor subpackages (`api.**`, niet `api.*` — anders matchen alleen direct kinderen en tellen DTO's in `api.model.*` onbedoeld mee).

## Testlagen

### 1. Spec-driven aan de randen
- OpenAPI-spec is bron van waarheid voor inkomende API en uitgaande clients
- Server-stubs worden gegenereerd uit de spec (`jaxrs-spec`, `interfaceOnly=true`); compilatie faalt bij afwijking
- Responses valideren met `swagger-request-validator-restassured` (`OpenApiContractTest`) — zowel happy paths als foutresponses (400/404/409/500) tegen het Problem-schema
- Externe bronnen (magazijn-clients): WireMock-contracttests voor succes, HTTP-fouten, timeouts en malformed responses

### 2. Unit tests voor deterministische logica
- JUnit 5 + MockK (Kotlin)
- Pure logica: validatie (data class init-blocks), mapping/transformaties, cache-key-opbouw (SHA-256), service-orkestratie
- Geen database of HTTP; buren mocken via MockK
- Fuzzing/property-based tests bij input-parsing en validatielogica

### 3. Component-integratietests tegen echte infrastructuur
- Infrastructuur via Testcontainers (Quarkus Dev Services)
- Test gedrag dat mocks niet vangen: voor Redis bijvoorbeeld serialisatie roundtrip, RediSearch full-text/TAG queries, TTL-expiratie, atomaire lock (SETNX), index drop+recreate
- WireMock voor magazijn-clients: HTTP 500, connection timeout, malformed JSON, lege responses, partial failure
- TestProfiles schakelen per testlaag tussen echte en mock-implementaties (`MockedDependenciesProfile`, `RealRedisTestProfile`, `WireMockTestProfile`)

### 4. End-to-end integratietests
- Volledige keten: HTTP request → service → echte Redis + WireMock magazijnen → SSE response
- Degradatiegedrag: partial failure (1 magazijn OK, 1 FOUT), ophalen-bezig (409), ophalen-mislukt (500)

## Review-aanpak

Bij code reviews classificeren we bevindingen op ernst (Hoog/Medium/Laag) met een samenvattingstabel. Hoge punten worden direct aangepakt, medium in overleg, laag later.

## Tooling

- **ADR-spec-linting:** `npm ci --prefix tools/adr-lint && npm run lint --prefix tools/adr-lint` toetst de specs aan de API Design Rules met de DON Checker (OpenLint, opvolger van Spectral). Versie gepind via lockfile, Dependabot bumpt; per spec `lint:<service>`. Niet terug naar `npx @stoplight/spectral-cli` of `@latest`: ongepind is precies het supply-chain-risico. Alleen errors falen; `nlgov:servers-use-https` is een bewuste afwijking. Geen CI-stap: `tools/adr-lint/` staat in `NIET_CODE` van de wijzigingsfilter.
- **detekt (Kotlin static analysis):** `detekt-maven-plugin` aan `verify` gebonden; rulesets `complexity`, `potential-bugs`, `exceptions`, `empty-blocks` plus een curated set `style`/`naming` (zie `detekt.yml`) — de correctness-/robustness-assen die CodeQL (zwakker voor Kotlin) en JaCoCo niet borgen; overlap met CodeQL bewust geaccepteerd (extra guardrails bij AI-ondersteunde ontwikkeling). De `comments`-ruleset staat uit (botst met "comment het waarom, niet het wat"). Lokaal draaien: `./mvnw detekt:check`. Gate: `maxIssues: 0` ZONDER baseline — élke bevinding faalt de build en wordt écht opgelost; bewuste, onvermijdelijke uitzonderingen krijgen een inline `@Suppress("Rule")` met motivatie-comment (zichtbaar in review, geen verborgen debt). SARIF gaat in CI (`.github/workflows/detekt.yml`) naar het code-scanning-dashboard. Test-sources zijn uitgesloten.
- **Coverage op PR:** `madrapps/jacoco-report` (GitHub-native, SHA-pinned in `test.yml`) plaatst de JaCoCo-coverage-diff als PR-comment uit de bestaande `jacoco.xml`-rapporten. Bewust géén Codecov (externe SaaS + upload-token + supply-chain-oppervlak). De harde 90%-gate blijft de JaCoCo `check` in de build; de comment is informatief. **Lees `target/site/jacoco/jacoco.xml`** (jacoco-maven-plugin, mét `api.**`/`common.**`-excludes — spiegelt de gate), niet `target/jacoco-report/jacoco.xml` (auto-rapport van de `quarkus-jacoco`-extensie: alleen `@QuarkusTest`-data, géén excludes → gegenereerde code drukt het cijfer kunstmatig). Pad globt op `services/*`, `libraries/*` en `demo/*` zodat nieuwe modules automatisch meetellen. `fbs-common` heeft een eigen `jacoco-maven-plugin` (prepare-agent + report + 90%-`check`); het is een pure-JVM-library zonder `@QuarkusTest`, dus de standaard jacoco-agent op Surefire volstaat (geen `quarkus-jacoco`).
- **CI-status volgen:** `gh pr checks <PR#>` en `gh run watch <run-id> --exit-status`. Bij falen: `gh run view <id> --log-failed`.
- **Claude Code-automatisering** (ingecheckt in `.claude/`, dus teambreed). Hooks: vier PreToolUse-guards blokkeren een edit in `target/generated-sources`, een edit in een bestaande Flyway-migratie, een nieuw pad met witruimte erin, en een `git push` waarvan de bestemming `main` is (`FBS_HOOK_MAIN_PUSH=0` zet die laatste uit). Een vijfde houdt een tekst voor GitHub (issue- en PR-body, PR-titel, comment, release notes, commitbericht) één keer per sessie tegen als GitHub er iets onomkeerbaars mee doet: een vermelding bij een kale `#<n>`, een melding bij een `@<naam>`, een sluiting bij een sluitwoord. Precies dezelfde tekst gaat de tweede keer door; faalt de toets zelf, dan houdt hij elke keer tegen (`FBS_HOOK_GITHUB_TEKST=0` bij de start van de sessie zet hem uit; de toets zelf is `.github/scripts/github-verwijzingen.sh`). Een zesde houdt een Bash-commando tegen waarvoor Claude Code ook in bypass-modus om toestemming vraagt, zodat een subagent op de achtergrond niet blijft hangen; welke vormen dat zijn is gemeten met `claude -p`: `))` als einde van een subshell binnen `$(...)`, een `rm`-doel dat met `/` gevolgd door niets of een glob begint als een variabele leeg is (na een pipe, `||`, `&` of subshell kent Claude Code ook letterlijk toegekende variabelen niet meer, en met een functie of een onbekende variabele ergens in het commando helemaal geen), de doelen `*` en `./*`, een `rm` in de tekst van `trap` of `bash -c`, en zo'n `rm` als tekst tussen quotes in een commando met een functie, for-lus, subshell, heredoc of substitutie als argument. De melding zegt hoe het anders moet (`FBS_HOOK_BASH_PROMPT=0` zet hem uit; de lezer is `.claude/hooks/bash-prompt-voorkomen.pl`). Drie PostToolUse-hooks draaien na een Kotlin-edit de tests van de geraakte module, na een edit onder `.github/scripts/` de bijbehorende `test-*.sh`, en melden na een spec-edit welke paden nog geen Bruno-request hebben (`FBS_HOOK_TESTS=0` zet het testdeel uit). Subagents: `taal-en-commentaar-reviewer` (NL/EN-grens en commentaarregels), `pii-log-auditor` (BSN-lekken, en OIN juist níet maskeren), `kotlin-stijl-reviewer` (de lege-regel-conventies, die detekt niet dekt), `migratie-reviewer` (de database-conventies), `ci-workflow-reviewer` (de Actions-valkuilen die groen falen), `openapi-adr-reviewer` (wat Spectral niet dekt), `test-dekkings-reviewer` (inputvariatie en de coverage-gate), `security-reviewer` (OWASP). Skills: `/openapi-wijziging`, `/pr-klaarmaken`, `/pr-reeks` (issues zelfstandig afwerken als draft-PR's met een begrensde reviewloop), `/dev-check`, `/nieuw-issue`, `/nieuwe-afhankelijkheid` (de laatst mogelijke versie opzoeken), `/nieuwe-migratie`, `/zad-debug`, `/demo-starten`, `/warnings-triage`. Hernoem je een module, werk dan de lijst in `.claude/hooks/geraakte-module-test.sh` bij — de vorige hook noemde één hardgecodeerd pad en verstomde stil toen dat pad verdween.
