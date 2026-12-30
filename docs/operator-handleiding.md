# Operator-handleiding — FBS Berichtenmagazijn

Deze handleiding beschrijft de **verplichte productie-overrides** en
operationele aandachtspunten voor het Berichtenmagazijn. Ontwikkelaars die
lokaal of in tests draaien hebben deze niet allemaal nodig — defaults zijn
veilig voor dev/CI maar **niet** voor productie; voor het lokale werk geldt
[`ontwikkelen.md`](ontwikkelen.md). De Berichtenuitvraag heeft een eigen
handleiding: [`operator-handleiding-uitvraag.md`](operator-handleiding-uitvraag.md).

## Verplichte productie-overrides

Onderstaande properties **moeten** vóór productie-deploy gezet worden. De
meeste hebben een `example.com`/`localhost`-default zodat het missen ervan
direct opvalt; enkele hebben geen default en laten de service falen-te-starten
(fail-closed).

| Property | Bron | Doel | Faalwijze |
|---|---|---|---|
| `magazijn.publicatie.organisatie.oin` | `application.properties` | OIN (20 cijfers) van de eigen organisatie; gaat als CloudEvent `source` (URN-notatie) mee | Bean Validation faalt bij start; `^[0-9]{20}$` + non-zero |
| `magazijn.publicatie.verwerkingsregister-publiceren` | `application.properties` | AVG art. 30-register-URI voor publicatie-activiteit; wordt aan elke LDV-context gekoppeld | Bean Validation `@URL` + `@NotBlank` |
| `magazijn.publicatie.verwerkingsregister-aanleveren` | `application.properties` | AVG art. 30-register-URI voor aanlever-activiteit | Bean Validation `@URL` + `@NotBlank` |
| `magazijn.publicatie.downstreams.<key>.url` | `application.properties` | Eén entry per downstream (Aanmeld, Notificatie, ...). Service faalt-te-starten zonder ≥1 downstream | `PublicatieOutbox.valideerStartConfiguratie` |
| `magazijn.publicatie.downstreams.<key>.grant-hash` | env var (bv. `NOTIFICATIE_GRANT_HASH`) | FSC-grant-hash voor een downstream die door de eigen outway loopt; gezet ⇒ de call krijgt `Fsc-Grant-Hash` + `Fsc-Transaction-Id` mee. Leeg of afwezig ⇒ rechtstreeks verkeer | Geen boot-faalwijze; een hash die niet in een HTTP-header past of alleen witruimte bevat maakt de aflevering terminal MISLUKT met de reden in de outbox |
| `magazijn.publicatie.outway.host` | env var `OUTWAY_HOST` | Hostnaam van de eigen FSC-outway. Hoort bij de grant-hash hierboven: alleen een downstream-URL met exact deze host mag de SSRF-blocklist passeren | Geen boot-faalwijze; ontbreekt hij terwijl er een grant-hash staat, dan faalt elke aflevering van die downstream met een configuratiefout |
| `LDV_DBMS` | env var | Backend voor het logboek: `postgresql` (default) of `clickhouse` | Onbekende waarde = startup-fout |
| `LDV_POSTGRES_URL` | env var | JDBC-URL van het logboek; buiten dev/test verplicht `ssl=true` of `sslmode=require`/`verify-ca`/`verify-full` conform BIO 13.2.1 | Geen default in `%prod`: ontbreekt de env var, dan faalt de expressie-expansie bij boot. Versleutelt de URL niet, dan gooit `LdvEndpointValidator` — **tenzij `fbs.ldv.unsafe-allow-plaintext-endpoint=true`** staat (zie hieronder); dan start de service wél en gaat het BSN in `dpl.core.data_subject_id` plaintext over de lijn |
| `LDV_POSTGRES_USERNAME`, `LDV_POSTGRES_PASSWORD` | env var | LDV-credentials; geen prod-defaults | Ontbreekt = de wrapper faalt bij de eerste logregel (hij leest de credentials pas bij gebruik), en fail-closed maakt van die verwerking een 500 |
| `LDV_CLICKHOUSE_ENDPOINT`, `CLICKHOUSE_USERNAME`, `CLICKHOUSE_PASSWORD` | env var | Alleen nodig bij `LDV_DBMS=clickhouse`; endpoint is dan `https://`-only | Endpoint leeg of zonder `https://` = startup-fout via `LdvEndpointValidator` — **tenzij `fbs.ldv.unsafe-allow-plaintext-endpoint=true`** (zie hieronder); dan start de service ook met een leeg of plaintext endpoint. De credentials hebben een lege default en worden pas bij de eerste logregel gecontroleerd, niet bij boot |
| `FBS_LDV_UNSAFE_ALLOW_PLAINTEXT_ENDPOINT` | env var | **BEWUST ONVEILIG.** Zet de TLS-eis op het LDV-endpoint uit. Default `false` | Geen faalwijze — dat is precies het punt: de guard laat een plaintext endpoint door en logt alleen een WARNING met het token `OUTBOUND_TLS_DISABLED` |
| `logboekdataverwerking.span-processor` / `.write-failure-policy` | `application.properties` | Staan vast op `simple` + `fail-closed`. Niet overschrijven: `batch` exporteert op een achtergrondthread (de applicatie ziet dan nooit of de logregel is opgeslagen) en `fail-open` slikt schrijffouten door — beide zetten fail-closed stil uit, en een env var wint van `application.properties` | Elke andere waarde = startup-fout via `LdvFailClosedValidator` (buiten `dev`/`test`) |
| `quarkus.datasource.jdbc.url`, `quarkus.datasource.username`, `quarkus.datasource.password` | env var | Postgres-connectie | Quarkus datasource-init faalt zonder |

## De onveilige plaintext-override

`fbs.ldv.unsafe-allow-plaintext-endpoint` (env var
`FBS_LDV_UNSAFE_ALLOW_PLAINTEXT_ENDPOINT`) schakelt de TLS-eis op het LDV-endpoint uit.
Default `false`; **op ZAD staat hij aan**, want de platformdatabase is daar alleen intern
en zonder TLS bereikbaar.

Wat je opgeeft: het `dataSubjectId` in een logregel kan een BSN bevatten, en dat gaat dan
onversleuteld over het netwerk (BIO 13.2.1 / AVG art. 32). De guard blokkeert niet meer,
maar logt bij élke boot een WARNING die begint met het stabiele token
`OUTBOUND_TLS_DISABLED`.

Alleen verantwoord wanneer aan één van deze voorwaarden is voldaan:

1. het netwerkpad levert zelf transport-security (mesh-mTLS, of een niet-routeerbaar
   intern segment binnen één cluster), of
2. er stromen geen echte persoonsgegevens (test-/demodata).

Verplicht bij gebruik: een alert-regel (Loki/SIEM) op `OUTBOUND_TLS_DISABLED`. Zonder die
regel scrolt de waarschuwing weg en blijft een onbedoeld onversleuteld endpoint
onopgemerkt — precies het scenario waarin de vlag per ongeluk aan blijft staan nadat het
netwerk wél TLS kreeg.

**Let op de wisselwerking met de tabel hierboven:** met deze vlag aan is de boot-guard
géén garantie meer, voor geen van beide backends. Een plaintext `LDV_POSTGRES_URL` start
gewoon op, en zo ook een leeg of `http://`-`LDV_CLICKHOUSE_ENDPOINT`. Dat laatste is niet
theoretisch: bij een rollback naar ClickHouse blijft deze vlag volgens het ontwerp
aanstaan.

## Tuning-properties (defaults zijn safe maar context-afhankelijk)

| Property | Default | Wanneer aanpassen |
|---|---|---|
| `magazijn.publicatie.polling.interval` | `60s` | Lager bij latency-gevoelige downstreams (let op DB-load); hoger bij idle-cluster om CPU/IO te sparen |
| `magazijn.publicatie.polling.max-opeenvolgende-fouten` | `3` | Poison-pill drempel: na N mislukte pollrondes één ronde cooldown. Verhoog bij flaky-maar-herstelbare omgeving; verlaag om sneller te pauzeren bij aanhoudende fouten |
| `magazijn.publicatie.batch-grootte` | `50` | Lager bij trage downstreams om transactie-duur te beperken; verhogen alleen bij hoge throughput + snelle downstreams (langere transactie verhoogt kans op `idle_in_transaction_session_timeout`) |
| `magazijn.publicatie.downstreams.<key>.max-pogingen` | `5` | Per downstream; verhoog bij een doel met lange recovery |
| `magazijn.publicatie.downstreams.<key>.backoff.basis` / `plafond` | `PT1S` / `PT1H` | Per downstream; plafond voorkomt runaway-backoff |
| `magazijn.publicatie.opschonen.interval` | `24h` | Verlaag interval (bv. `1h`) bij hoog volume voor frequenter opruimen; verhoog (bv. `7d`) bij lage throughput. Pas de 36 uur in `MagazijnOpschonenBlijftUit` dan mee aan, en bewaar metingen minstens een dag langer dan die nieuwe grens; anders meldt de regel nooit |
| `magazijn.publicatie.achterstand.interval` | `60s` | Hoe vaak de outbox geteld wordt voor de meetwaarden (`fbs_publicatie_achterstand`). Eén query per pod per ronde over de hele outbox; lager maakt de meetwaarde actueler, hoger spaart de database |
| `magazijn.database.meting.interval` | `60s` | Hoe vaak elke pod de verbindingen en de omvang van de database meet (`fbs_database_*`). Twee korte queries op systeemtabellen. Boven `60s`: verhoog ook de grens van `MagazijnDatabasemetingStaatStil` en de `for` van `MagazijnDatabaseOnbereikbaar` |
| `quarkus.datasource.jdbc.max-size` | `20` | Verbindingen met de database per pod. Hoger als `MagazijnPoolBijnaOp` afgaat zonder trage queries; verhoog dan ook de limiet van de databaserol, want pods en andere onderdelen delen die |
| `quarkus.datasource.jdbc.network-timeout` | `75s` | Hoe lang het magazijn op antwoord van de database wacht. Daarna faalt het verzoek en komt de verbinding vrij. Houd hem iets boven `quarkus.transaction-manager.default-transaction-timeout` (60 s) en wijzig ze samen: is hij lager, dan lopen afgebroken queries op de server door. Geldt niet voor migraties en niet voor het verzenden: een grote bijlage kan bij een stilgevallen database langer blijven hangen |
| `socketTimeout` en `loginTimeout` in `LDV_POSTGRES_URL` | `15` en `10` (s) | De grenzen op de verbinding met het logboek. Ze gelden vanzelf; zet ze alleen in de URL om af te wijken |
| `options` in `QUARKUS_DATASOURCE_JDBC_URL` en `LDV_POSTGRES_URL` | `-c client_connection_check_interval=5s` | Laat PostgreSQL (vanaf versie 14) een query stoppen als het magazijn weg is. Geldt vanzelf voor elke verbinding. Zet je zelf `options` in de URL, neem deze instelling dan over. Weigert een tussenliggende PgBouncer startopties, zet dan `options=` (leeg) in de URL |

## Downstream-URL conventies

De Publicatie Stream stript userinfo en query-string uit downstream-URLs
voordat ze als span-attribute naar centrale tracing reizen
(`PublicatieClaimVerwerker.stripUrlGeheimen`). **Path-segmenten worden NIET
gestript** — wie path-tokens (`/secret-xyz/events`) als geheim gebruikt
schendt de aanbeveling om credentials uit URL-paths te houden.

**Regels voor downstream-URLs:**

1. **TLS verplicht buiten loopback**: alleen `https://` in productie. Plain
   `http://localhost`, `127.0.0.1` of `[::1]` is voor dev/test toegestaan.
   Andere `127.x.x.x`-adressen (bv. `127.0.0.2`) vallen niet onder de
   loopback-uitzondering.
2. **Geen tokens in URL-paden**: gebruik HTTP-headers (toekomstige uitbreiding)
   of mTLS via PKIoverheid voor downstream-authenticatie. Tokens in paths
   lekken via tracing.
3. **Geen interne IP's**: SSRF-blocklist weert RFC1918, IPv6 link-local,
   IPv6 ULA (`fc00::/7`) en cloud-metadata-IPs (`169.254.169.254`,
   `fd00:ec2::254`). Hosts die naar deze ranges resolven worden bij
   request-tijd geweigerd — met één uitzondering: een downstream met een
   grant-hash die de eigen FSC-outway aanwijst (zie hieronder).
4. **DNS-rebinding caveat**: SSRF-check resolveert de naam, `http.send()`
   resolveert hem opnieuw. Een korte-TTL DNS-record kan tussen de twee
   resoluties van extern naar intern wisselen. Mitigatie zou DNS-pinning
   vereisen; voor de PoC accepteren we dit risico omdat downstream-URLs
   uit gefixeerde config komen en niet user-supplied zijn. Bij het
   productiseren overwegen: zelf socket openen op gevalideerd IP +
   `Host`-header zetten.
5. **Verkeer door de eigen outway**: een downstream met
   `magazijn.publicatie.downstreams.<key>.grant-hash` gaat door de eigen
   FSC-outway, en dáár bepaalt het FSC-contract achter die hash de
   bestemming — niet onze URL. Voor die downstream vervalt regel 3, want
   een outway-ClusterIP resolveert naar RFC1918. De uitzondering geldt
   alleen als de URL-host exact gelijk is aan
   `magazijn.publicatie.outway.host` (env var `OUTWAY_HOST`); zonder die
   host, of bij een andere host, faalt de aflevering met een
   configuratiefout in plaats van dat de blocklist stilzwijgend opengaat.
   **Regel 1 (TLS) blijft onverkort gelden.** Bij boot logt elke actieve
   uitzondering een WARNING met het stabiele token `DOWNSTREAM_VIA_OUTWAY`
   en de betrokken downstreams en outway-host; hang daar een alert-regel
   aan, zoals bij `OUTBOUND_TLS_DISABLED`.

## Outbox-monitoring

De meetwaarden staan in [operations/meetgegevens.md](operations/meetgegevens.md): de achterstand
per status en bestemming, en de leeftijd van de oudste aanmelding die al had mogen gaan.

* **`fbs_publicatie_achterstand_oudste_seconds` loopt op**, met als oorzaken, in volgorde van
  waarschijnlijkheid:
  1. De bestemming weigert of is onbereikbaar, en de aanmelding wacht in de backoff. Zie
     `fbs_publicatie_aflevering_seconds_count{uitkomst!="geslaagd"}` per `doel`, en
     `fbs_publicatie_opnieuw_gepland_total` per `oorzaak`; in de log staan WARN-regels `Bericht-publicatie mislukt; retry gepland`.
  2. Een poison-pill of database-uitval in de poller. In de log kan dan
     `Onverwachte fout in pollronde (opeenvolgendeFouten=…)` (ERROR) staan, en na
     `magazijn.publicatie.polling.max-opeenvolgende-fouten` keer op rij
     `Pollronde overgeslagen na … opeenvolgende fouten` (WARN).
  3. De poller draait niet (geen pod, een hangende scheduler). Daar hoort geen logregel bij.
* **`status = MISLUKT`** (`fbs_publicatie_achterstand{status="mislukt"}`): definitief mislukt, na
  `max-pogingen` retries of door een niet-herstelbare fout zoals een 4xx. `laatste_fout`,
  `laatste_oorzaak`, `laatste_http_status` en `pogingen` tonen de laatste poging. De logregel noemt de
  status en, als het verzoek door de outway ging, de `Fsc-Transaction-Id`; wat de bestemming antwoordde
  staat alleen in `laatste_fout`, want daar kan een naam of e-mailadres in staan. Keurt het magazijn zijn
  eigen instellingen al vóór het versturen af (`categorie=ConfiguratieFout`), dan staat de reden wel
  volledig in de log. Wijst de outway of de inway het verzoek af, dan noemt de logregel de foutcode,
  zoals `UNKNOWN_GRANT_HASH_IN_HEADER`. In het magazijnportaal
  staan deze aanmeldingen onder *Wachtrij*, met de oorzaak, de HTTP-status en het aantal pogingen; het
  nummer daar is `id` in `publicatie_deliveries`. `laatste_fout` staat er bewust niet: die kan een stuk
  van het antwoord van de bestemming bevatten. Tijdens een uitrol vanaf een versie zonder
  `laatste_oorzaak` kan een oude pod een poging doen zonder die kolom bij te werken; `laatste_fout` is
  dan leidend.
  Bij `laatste_oorzaak = ONLEESBAAR` voldoet de outbox-rij of het bericht zelf niet aan de eisen,
  bijvoorbeeld na een handmatige wijziging in de database. Het magazijn heeft dan niets verstuurd en
  gaat door met de rest van de wachtrij. De log noemt vlak ervoor welke rij het is (`Outbox-rij
  niet-conform` of `DB-rij corrupt of niet-conform`), zonder de waarden.
  Na herstel van de bestemming biedt een beheerder de aanmeldingen in het beheerportaal opnieuw aan:
  *Wachtrij*, *Definitief mislukt*, en dan de knop voor die bestemming. Dat geldt voor alle mislukte
  aanmeldingen voor die bestemming, en komt in het spoor van beheerhandelingen. Zijn het er veel, dan
  gaan ze in porties van een halve pollronde (`magazijn.publicatie.batch-grootte`, standaard dus 25 per
  minuut), zodat nieuwe berichten er tussendoor kunnen. Zonder portaal, of
  voor één aanmelding, kan het in de database: `UPDATE publicatie_deliveries SET status = 'TE_PUBLICEREN', pogingen = 0, volgende_poging = now() WHERE id =
  <nummer> AND status = 'MISLUKT'`. Zonder die laatste voorwaarde gaat bij een verkeerd nummer een al
  gepubliceerde aanmelding nog eens de deur uit. De ontvanger kan door het opnieuw aanbieden alsnog een
  melding krijgen over een ouder bericht. Wil je dat niet, dan loopt `MagazijnPublicatieMislukt` door
  zolang de rij er staat. Zet je de melding in Alertmanager op stil (silence), doe dat dan op `omgeving`,
  `magazijn` én `doel`, met een korte einddatum: ook elke nieuwe mislukking bij die bestemming is dan
  stil. In het beheerportaal blijft de melding staan, want Alertmanager stuurt tijdens een silence niets
  door.
  Forensisch onderzoek vereist behoud: de opschoner verwijdert deze rijen niet. Ze verdwijnen pas
  met het bericht zelf, als de retentie dat definitief wist (de FK cascadeert). Bied je ze opnieuw aan, dan
  vervalt dat: na een geslaagde poging zijn `laatste_fout`, `laatste_oorzaak` en `laatste_http_status`
  gewist, en ruimt de opschoner de rij na dertig dagen op. Stel `laatste_fout` vooraf veilig als je hem nog
  nodig hebt.
* **`status = GEPUBLICEERD` ouder dan retentie-interval**: `PublicatieDeliveriesOpschoner`
  ruimt deze elke `magazijn.publicatie.opschonen.interval`. Bij DB-uitval
  ziet de operator `ERROR Outbox-opschoning faalde (persistence|transactie)
  — outbox kan groeien tot volgende ronde slaagt`. Grep-anchor:
  een `ERROR` met `Outbox-opschoning` matcht deze varianten en ook een ISE buiten het shutdown-window; een
  onverwachte fout logt alleen de scheduler, op `PublicatieDeliveriesOpschoner`. Volgende ronde retried
  automatisch. Elke mislukte ronde telt in `fbs_publicatie_opschonen_fouten_total`. Is de laatste
  ronde mislukt, dan meldt `MagazijnOpschonenFaalt` dat tot er een slaagt; wordt er helemaal geen
  ronde afgerond, dan meldt `MagazijnOpschonenBlijftUit` dat.

## Logging & observability

* **PII**: persoonsgegevens (BSN, RSIN, KvK) horen **niet** in de reguliere
  applicatielog (AVG art. 5 lid 1c, BIO 12.4.1). LDV is de enige plek voor
  `dataSubjectId`; de service forceert dit via `LogboekContextDefaultFilter`.
* **DEBUG op `nl.rijksoverheid.moz` mag; elders let je op.** De exception mappers loggen een
  exceptie als `Foutspoor` (types en stack, geen meldingen) en een veld als `Veldpad`. `FoutBeschrijving.saneer()`
  haalt alleen lange cijferreeksen weg en is geen garantie. Bibliotheken citeren de invoer wel. Deze
  categorieën staan daarom vast, met `level` én `min-level` in `application.properties`, zodat ook
  een lager niveau op precies die categorie niets opent:
  `org.jboss.resteasy.reactive.server.handlers.RequestDeserializeHandler`,
  `org.jboss.resteasy.reactive.server.handlers.ParameterHandler`,
  `org.jboss.resteasy.reactive.common.core.AbstractResteasyReactiveContext` en `WebApplicationException`
  op INFO, en `org.jboss.resteasy.reactive.client.logging` op WARN: de REST-client logt verzoek en
  antwoord met body op INFO, en de Profiel-aanvraag draagt het BSN. Het verkeer van de client is
  daardoor niet in de log te krijgen, ook niet met `quarkus.rest-client.logging.scope`.
  `io.vertx.core.net.impl.ConnectionBase` staat uit: die citeert een antwoord dat geen geldige HTTP is. De
  dienst meldt zo'n antwoord zelf, zonder de inhoud. Stuurt een bron een te kleine `Content-Length`, dan is het
  antwoord afgekapt en staat daar niets over in de log. Ook
  `org.hibernate.orm.core`, `org.hibernate.orm.jdbc.bind`, `org.hibernate.orm.jdbc.extract` en
  `org.postgresql.core.v3.QueryExecutorImpl` staan vast op INFO: die loggen de rijen zelf, met
  ontvanger en berichttekst. Voor onderzoek aan query's is er `org.hibernate.SQL` op DEBUG, die de
  waarden weglaat. De database-driver laat de rij uit zijn foutmelding
  (`logServerErrorDetail=false`). Zet de root niet op DEBUG: andere bibliotheken zijn niet
  nagelopen. Een `415` noemt de reden niet: die staat op DEBUG in
  `RequestDeserializeHandler`, en die categorie is bewust niet open te zetten.
* **Categorie-logs**: zoek op `categorie=` in MISLUKT/retry-logs voor
  programmatische aggregatie van foutsoorten.
* **`Content-Disposition` op een bijlage-download kan persoonsgegevens dragen.** De header
  draagt sinds de inline-weergave de bestandsnaam, en die is door de aanleveraar gekozen
  (`aanslag-de-vries.pdf`). De keten logt hem nergens, maar response-header-logging op een
  ingress of outway zou hem alsnog in een log zetten: laat die uit staan voor dit endpoint.

### Uitkomst van een verwerking in het logboek

Aanleveren en publiceren schrijven hun logregel vóór de verwerking (fail-closed). Staat bij het
schrijven al vast dat de verwerking niet doorgaat (een afgewezen aanlevering, een onbekend
publicatiedoel), dan staat die logregel zelf op `ERROR`. Anders staat hij op `UNSET`, en mislukt
de verwerking daarna aantoonbaar, dan krijgt hij een ERROR-child met dezelfde naam, betrokkene en
verwerkingsactiviteit en het attribuut `moza.ldv.uitkomst=mislukt`.

**Leesregel: een logregel op `UNSET` zonder ERROR-child is geslaagd; een logregel die zelf op
`ERROR` staat, is mislukt.** Dit is een afspraak binnen MOZa; de standaard kent deze leesregel nog
niet (Logius-standaarden/logboek-dataverwerkingen#314).

* **Liever te veel dan te weinig.** Een ERROR-child komt er alleen als vaststaat dat de
  verwerking niet plaatsvond. Bij publiceren: een fout bij het opbouwen van het bericht of het
  verzoek, een configuratiefout (URL-validatie, grant-hash, TLS-handshake) of een fout bij het
  opzetten van de verbinding (geweigerd, onbekende host, connect-timeout, verbroken tijdens de TLS-handshake). Bij een read-timeout, een verbroken
  antwoord of een HTTP-foutantwoord kan de afnemer het bericht wél hebben; die poging blijft als
  verstrekking staan. Bij aanleveren blijft de ERROR-child ook weg als de database de opslag
  mogelijk toch vastlegde: de commit was verstuurd maar de bevestiging bleef uit. Een fout
  vóór de commit krijgt de ERROR-child wel, ook bij een verbroken verbinding; alleen als daarna
  ook het terugdraaien mislukt, is dat niet meer te onderscheiden en blijft hij weg.
* **Pogingen:** elke leverpoging heeft een eigen logregel met `publicatie.poging`, en deelt
  `publicatie.bericht_id` en `publicatie.doel` met de andere pogingen voor dezelfde verstrekking.
  Het nummer is het aantal geregistreerde mislukte pogingen + 1; na een teruggedraaide verwerking
  kan een nummer terugkomen. Meerdere regels zonder ERROR-child voor hetzelfde bericht en doel
  betekenen dat er *mogelijk* meer dan eens is verstrekt: meestal een onzekere poging gevolgd
  door een retry, zeldzamer het duplicate-send-venster na een 2xx. Het foutbeeld per poging
  staat in de applicatielog en de claim-status.
* **Foutattributen:** `exception.type` op een ERROR-child is een vaste samenvattingsklasse
  (`…common.LdvFoutSamenvatting` of `…publicatie.LeveringMislukt`), nooit het echte fouttype.
  Filter daarom op `exception.message`: bij aanleveren de volledige klassenaam van de fout, bij
  publiceren een categorie (`NetwerkFout`, `Timeout`, `SerialisatieFout`, `ConfiguratieFout`
  (ook een mislukte TLS-handshake, in de meetwaarden `tls_fout`), `OpbouwFout`). De foutmelding zelf staat er nooit in,
  want die rijen gaan bij een inzageverzoek naar buiten; het foutbeeld staat, gesaneerd, in de
  applicatielog.
* **De werklijst.** Elk geval met een van de vier codes hieronder komt ook in de tabel `logboekafwijkingen` van
  het magazijn, en staat in het magazijnportaal onder *Werklijst logboek*. Het blijft daar staan, ook na een
  herstart, tot een beheerder het als afgehandeld markeert. Dat verandert niets aan het logboek zelf: herstel het
  geval eerst. Wie het afhandelde, staat bij *Handelingen* (`LOGBOEKAFWIJKING_AFGEHANDELD`),
  zolang de bewaartermijn daarvan loopt. Een jaar na het afhandelen verwijdert het magazijn het geval
  (`RETENTIE_LOGBOEKAFWIJKINGEN_BEWAARTERMIJN`, standaard `P1Y`; een wijziging geldt ook voor wat er al staat). Met
  een ongeldige termijn start het magazijn niet. Elke nacht zegt de log hoeveel gevallen er verdwenen, ook als dat er
  nul zijn. Een open geval verdwijnt nooit vanzelf. *Handelingen* noemt het bericht-id van het geval ook, tot
  `RETENTIE_BEHEERHANDELINGEN_BEWAARTERMIJN` afloopt: verkort je de ene termijn, verkort dan ook de andere. Het magazijn bewaart een nieuw geval binnen tien seconden. Is de database
  weg, dan wacht het in het geheugen tot die er weer is. Stopt de pod voor die tijd, dan staat het geval alleen in
  de applicatielog. Bij een gewone stop zegt `LOGBOEKAFWIJKING_NIET_BEWAARD` (ERROR) hoeveel gevallen er ontbreken,
  en bij een volle wachtrij (10.000 gevallen) om welk geval het gaat. Stopt de pod hard, of antwoordt de database niet voordat het platform de pod
  afbreekt, dan ontbreekt die regel.
  Zoek na een databasestoring daarom ook in de log op de vier codes.
* **`LDV_UITKOMST_ONTBREEKT`** (ERROR, met soort verwerking, `berichtId`, bij publiceren ook doel
  en `claimId`, en de `trace_id:span_id` van de betrokken logregels): de ERROR-child kon niet
  worden opgeslagen. De verwerking is mislukt, maar het logboek toont haar als geslaagd. Dat is
  onder-rapportage en vraagt om een alert; herstel is handmatig. Het token werkt alleen met
  `logboekdataverwerking.span-processor=simple`, dat fail-closed toch al vereist.
* **`LDV_OPSLAG_ONZEKER`** (WARN, met het fouttype, de SQLState en `berichtId`): bij een
  aanlevering faalde de commit zonder dat vaststaat of de database het bericht vastlegde. De
  aanleveraar kreeg een fout, het logboek toont de verwerking als geslaagd. Ga met het
  `berichtId` na of het bericht er staat; staat het er niet, dan is dit over-rapportage. Staat het
  er wel, dan geeft een herhaalde aanlevering een dubbel bericht. Bij beheren (status bijwerken,
  verwijderen) is het omgekeerd: het logboek toont de verwerking als mislukt. Is de wijziging niet
  doorgevoerd, dan klopt dat; is ze toch doorgevoerd, dan is het onder-rapportage. Kijk ook of de
  logregel er staat: lag het logboek er tegelijk uit, dan ontbreekt hij, zonder eigen melding.
* **`LDV_ZONDER_LOGREGEL`** (ERROR, met de soort wijziging en `berichtId`): een wijzigend verzoek (status bijwerken,
  verwijderen) kreeg een 500 omdat het logboek niet kon schrijven, maar de wijziging was al
  doorgevoerd: de wrapper schrijft pas ná de methode. Zoek eerst in het logboek op de
  `trace_id:span_id` uit de regel `Failed to export` van de wrapper: was de database alleen traag
  (meer dan 15 seconden), dan kan de logregel er toch staan. Ontbreekt hij, meld dat dan en herstel
  hem handmatig. Faalde het logboek al vóór de wijziging, bijvoorbeeld omdat zijn schema
  ontbreekt, dan is er niets gewijzigd en telt het verzoek als geweigerd. Een aanlevering valt hier niet onder: die schrijft
  het logboek vóór de opslag, en telt als geweigerd. Ook daar kan de logregel er toch staan, zonder
  dat er een bericht is opgeslagen; dat is over-rapportage.
* **`LDV_WISSEN_ONTBREEKT`** (ERROR, met `berichtId` en type ontvanger): het definitief wissen
  slaagde, de logregel daarvan niet. Het bericht is weg en het logboek toont het nog. Meld de
  ontbrekende regel; de rest van de ronde gaat door. Zegt de regel `onbekend of het bericht gewist
  is`, ga dan eerst na of het bericht er nog staat; zo ja, dan wist een volgende ronde het alsnog.
  Staat het er niet meer, zoek dan op `berichtId` in de log van alle pods: een andere pod kan het
  gewist en vastgelegd hebben.

### W3C Trace Context (outbound)
* Alleen `traceparent` wordt naar downstream gestuurd; `tracestate`
  (vendor-data) wordt expliciet gefilterd om vendor-data-leak
  cross-organisatie te voorkomen.

### W3C Trace Context (inbound naar Aanlever-endpoint)
* Een inkomende `traceparent` wordt als parent overgenomen (ook bij ophalen en beheren), zodat een
  aanlevering over organisaties heen te volgen is in het Logboek Dataverwerkingen. Dat vertrouwt op authenticatie aan de clusterrand
  (mTLS met PKIoverheid, of OAuth): zonder die rand kiest elke aanroeper zelf de trace-id.
* Stuurt de aanroeper ook `traceparent-processor`, dan komt die in de logregel als
  `dpl.core.foreign_operation.processor`, ontdaan van controltekens en afgekapt.
  Een reeks van zeven of meer cijfers wordt `[REDACTED]`, dus ook een OIN (`FoutBeschrijving.saneer`). Een waarde wordt niet geweigerd, dus er is ook geen teller voor.

## Meetgegevens

Op de beheerpoort (28090, de applicatiepoort met een `2` ervoor) staat `/q/metrics` in
Prometheus-formaat, niet via het publieke adres. Wat erin zit, en de eigen meetwaarde
`fbs_publicatie_aflevering_seconds_*` per downstream: [operations/meetgegevens.md](operations/meetgegevens.md).

De poort eist het bearer-token uit `METRICS_AUTH_TOKEN` of uit `BEHEERPOORT_EXTRA_TOKEN` (een eigen Prometheus); zonder dat token geeft hij buiten
dev/test geen meetgegevens en logt de dienst bij de start `BEHEERPOORT_ZONDER_TOKEN`, en een verzoek met
een ontbrekend of verkeerd token logt `BEHEERPOORT_GEWEIGERD`. Wat te doen: het token controleren
dat het platform levert (op ZAD de dienst `metrics-scraper`), zie
[operations/meetgegevens.md](operations/meetgegevens.md#wie-mag-lezen).

## Het magazijnportaal installeren

Het magazijnportaal draait naast het magazijn. Op Kubernetes installeert u het met dezelfde Helm-chart, in
dezelfde namespace als het magazijn. Het magazijn zelf installeert u eerst, volgens
[charts/README.md](../charts/README.md#installeren); de verplichte instellingen staan bovenaan
[`diensten/berichtenmagazijn.yaml`](../charts/fbs-dienst/diensten/berichtenmagazijn.yaml). Hieronder heet de
release van het magazijn `berichtenmagazijn`.

1. **Identity provider.** Maak in Keycloak een vertrouwelijke client `magazijnportaal`, met als terugkeeradres
   `https://<hostnaam van het portaal>/` en na uitloggen `https://<hostnaam van het portaal>/uitgelogd.html`.
   Maak deze realmrollen, met de OIN van uw organisatie, en geef ze aan de gebruikers:
   - `magazijn-<OIN>-meekijker` ziet alle schermen behalve *Handelingen* en *Bericht aanleveren*;
   - `magazijn-<OIN>-beheerder` mag alles in het portaal;
   - `magazijn-<OIN>-logboekinzage` ziet alleen *Handelingen*.
2. **Het magazijn instellen.** Zet in het values-bestand van het magazijn `beheerpoort.enabled: true` en onder
   `dienst.env` de instellingen `FBS_BEHEERPOORT_TLS`, `BEHEERPORTAAL_OIDC_ISSUER`,
   `BEHEERPORTAAL_OIDC_CLIENT_ID` (zie [Beheerportaal-API](#beheerportaal-api)) en
   `FBS_MEETGEGEVENS_OMGEVING` (een naam voor deze omgeving, straks gelijk bij het portaal). Rol dat uit met
   hetzelfde `helm upgrade`-commando als bij de installatie van het magazijn.

   Met deze chart is `FBS_BEHEERPOORT_TLS=podnetwerk` de waarde, en dan moet het netwerk tussen de pods
   versleuteld zijn. Dat is dezelfde voorwaarde als bij `dienst.tlsTermination=mesh`. TLS op de beheerpoort
   zelf (`app`) levert de chart niet.
3. **Eén token.** Maak met `openssl rand -base64 32` een `BEHEERPORTAAL_TOKEN` en zet het in twee Secrets: dat
   van het magazijn, en dat van het portaal. In het Secret van het portaal komt ook `OIDC_CLIENT_SECRET`.
   Herstart daarna het magazijn, want een pod leest een Secret alleen bij de start:
   `kubectl -n <namespace> rollout restart deployment/berichtenmagazijn`. Doe dit na stap 2: met een token
   en zonder `FBS_BEHEERPOORT_TLS` start het magazijn niet.
4. **Het portaal.** Begin met
   [`charts/voorbeelden/magazijnportaal.yaml`](../charts/voorbeelden/magazijnportaal.yaml), vul uw eigen
   waarden in, en installeer:

   ```bash
   helm upgrade --install magazijnportaal charts/fbs-dienst --namespace <namespace> \
     -f charts/fbs-dienst/diensten/magazijnportaal.yaml \
     -f mijn-omgeving/magazijnportaal.yaml \
     --set dienst.image.tag=main-<sha7>
   ```

5. **Controleren.** Log in op de hostnaam van het portaal. *Wachtrij* toont de aanmeldingen van uw magazijn.
   Lukt dat niet, zoek dan in de tabel hieronder.

Gebruik voor portaal en magazijn dezelfde image-tag, zodat ze dezelfde API spreken.

| Op het scherm | In de log | Wat er meestal aan de hand is |
|---|---|---|
| "het portaal heeft geen toegang tot het magazijn; de instellingen kloppen niet" | Portaal, bij de start: `WACHTRIJ_NIET_INGERICHT` | `MAGAZIJN_BEHEERPOORT_URL` ontbreekt bij het portaal |
| Dezelfde tekst | Magazijn: `BEHEERPOORT_GEWEIGERD` of `BEHEERPOORT_TOKEN_TE_KORT` | `BEHEERPORTAAL_TOKEN` verschilt tussen portaal en magazijn, is korter dan 32 tekens, of het magazijn is na stap 3 niet herstart |
| "het magazijn gaf geen bruikbaar antwoord" | Portaal: `Wachtrij niet gelezen` | Het portaal mist het label `beheer.fbs.minbzk.nl/<naam>: "true"`, of `beheerpoort.enabled` staat uit bij het magazijn |
| *Aansluiting* toont geen inschrijving | Portaal, bij de start: `STELSELREGISTER_NIET_INGERICHT` | `STELSELREGISTER_URL` ontbreekt |
| *Handelingen* en *Bericht aanleveren* werken niet | Magazijn, bij de start: `BEHEERDER_NIET_VAST_TE_STELLEN` | `BEHEERPORTAAL_OIDC_ISSUER` en `BEHEERPORTAAL_OIDC_CLIENT_ID` ontbreken bij het magazijn |
| Hetzelfde | Magazijn: `Beheerder niet vastgesteld`, met de reden | De issuer of de client bij het magazijn is een andere dan die waar het portaal mee inlogt |
| "Geen toegang" na het inloggen | | De gebruiker heeft geen rol met de OIN uit `MAGAZIJN_OIN`, of alleen `logboekinzage` |

`<naam>` in het label is de naam van de Service van het magazijn. Heet de release anders, bijvoorbeeld
`mag-a`, dan is dat `mag-a-berichtenmagazijn`; `helm status <release>` toont het label. Pas dan ook
`MAGAZIJN_BEHEERPOORT_URL` aan.

**Prometheus of een FSC-manager in het cluster.** De chart laat het portaal alleen naar poort 443 en 28090.
Voor een andere poort voegt u een regel toe, met alleen die bestemming:

```yaml
networkPolicy:
  extraEgress:
    - to:
        - namespaceSelector: {matchLabels: {kubernetes.io/metadata.name: monitoring}}
          podSelector: {matchLabels: {app.kubernetes.io/name: prometheus}}
      ports: [{port: 9090, protocol: TCP}]
```

**Prometheus leest het magazijn** op `/q/metrics` van poort 28090. Dat vraagt twee dingen bij het magazijn:

- een token: zet `BEHEERPOORT_EXTRA_TOKEN` (minstens 32 tekens) in het Secret, en hetzelfde token als
  bearer-token in Prometheus;
- een netwerkpad. Staat Prometheus in dezelfde namespace, geef zijn pods dan het label
  `beheer.fbs.minbzk.nl/berichtenmagazijn: "true"`. Staat hij elders, voeg dan een regel toe, altijd met
  `ports`: zonder staat ook de API van het magazijn voor hem open, en die vraagt niet om in te loggen.

```yaml
networkPolicy:
  extraIngress:
    - from:
        - namespaceSelector: {matchLabels: {kubernetes.io/metadata.name: monitoring}}
          podSelector: {matchLabels: {app.kubernetes.io/name: prometheus}}
      ports: [{port: 28090, protocol: TCP}]
```

**Alertmanager stuurt meldingen naar het portaal** op
`http://magazijnportaal.<namespace>.svc:28093/q/meldingen`. Zet daarvoor bij het portaal
`beheerpoort.enabled: true`, en `MELDINGEN_TOKEN` (`openssl rand -base64 32`) in het Secret. Alertmanager stuurt dat
token mee als bearer-token. Het netwerkpad gaat zoals bij Prometheus, met het label
`beheer.fbs.minbzk.nl/magazijnportaal: "true"` of een regel in `extraIngress` met poort 28093. Ook dit verkeer gaat
zonder TLS over het netwerk tussen de pods.

## Beheerportaal-API

Op dezelfde poort staat onder `/q/beheerportaal/v1/` de API voor het magazijnportaal. Hij toont
de wachtende en definitief mislukte aanmeldingen zonder gegevens van ontvangers, welke beveiligingen van
het magazijn uit staan, en wie welke beheerhandeling deed. Een beheerder kan er ook met de hand een bericht
mee aanleveren ([beheerportaal-api.md](beheerportaal-api.md)).

* `BEHEERPORTAAL_TOKEN`: het token van dit magazijn, minstens 32 tekens (`openssl rand -base64 32`). Zonder
  token weigert de API buiten dev/test elk verzoek; de start logt dan `BEHEERPORTAAL_ZONDER_TOKEN`. Dit
  token opent de meetgegevens niet, en andersom.
* `BEHEERPORTAAL_TOKEN_VOLGEND`: om zonder onderbreking te wisselen. Zet het nieuwe token eerst hier, dan
  in het portaal, en daarna als `BEHEERPORTAAL_TOKEN`.
* `FBS_BEHEERPOORT_TLS`: verplicht zodra er een token is; zonder geldige waarde start het magazijn niet.
  `app` als de beheerpoort zelf TLS heeft (`quarkus.management.ssl.certificate.*` of
  `quarkus.management.tls-configuration-name`), `podnetwerk` als u bewust op het netwerk tussen de pods
  vertrouwt. Dat laatste logt bij elke start `BEHEERPOORT_ONVERSLEUTELD`: ook de ontvanger en de tekst van
  een met de hand aangeleverd bericht gaan dan zonder TLS over dat netwerk. Kies met echte berichten `app`, of
  `podnetwerk` als het netwerk tussen de pods zelf versleuteld is.

Het magazijnportaal leest de API met `MAGAZIJN_BEHEERPOORT_URL` (de beheerpoort van dit magazijn), hetzelfde
`BEHEERPORTAAL_TOKEN` en, bij een `http://`-adres, `FBS_BEHEERPOORT_TLS=podnetwerk`. Zonder adres logt het
portaal bij de start `WACHTRIJ_NIET_INGERICHT`.

Onder *Bericht aanleveren* levert een gebruiker met de rol beheerder met de hand een bericht aan. De ingress
van het portaal moet de header `Host` ongewijzigd doorgeven en verzoeken tot 40 MB toelaten; bij een andere `Host`
weigert het portaal elke aanlevering met een 403. Het magazijn neemt op de beheerpoort ook hoogstens 40 MB aan
(`quarkus.management.limits.max-body-size`).

Het portaal leest een bericht met zijn bijlagen in het geheugen. Met 384 MiB geheugen kan het stoppen als
drie beheerders tegelijk 25 MB aan bijlagen versturen. Geef het meer geheugen als dat bij jullie voorkomt.

Onder *Handelingen* staat wie iets veranderde in het portaal. Het magazijn controleert zelf het token van de
beheerder, met dezelfde identity provider als het portaal:

| Instelling van het magazijn | Waarde |
|---|---|
| `BEHEERPORTAAL_OIDC_ISSUER` | De `iss` van de tokens, bijvoorbeeld `https://keycloak.example/realms/beheer` |
| `BEHEERPORTAAL_OIDC_CLIENT_ID` | De client van het magazijnportaal; een token van een andere client telt niet |
| `BEHEERPORTAAL_OIDC_JWKS_URL` | Alleen als de sleutels niet op `<issuer>/protocol/openid-connect/certs` staan. Buiten dev/test `https` |
| `RETENTIE_BEHEERHANDELINGEN_BEWAARTERMIJN` | Hoe lang het spoor blijft staan; standaard `P1Y`, een jaar. Een wijziging geldt ook voor wat er al staat. Met een ongeldige termijn start het magazijn niet |

Zet de eerste twee samen; met één ervan start het magazijn niet. Zonder beide logt de start
`BEHEERDER_NIET_VAST_TE_STELLEN` en weigert het magazijn alles wat een beheerder vraagt. In de log van het
magazijn zegt `Beheerder niet vastgesteld` waarom een token niet telde. Staat er
`BEHEERHANDELING_NIET_AFGEROND`, dan bleef de uitkomst van een handeling in het spoor op "niet bekend"
staan. De regel noemt het nummer van de handeling. Staat de echte uitkomst erbij, dan geldt die. Staat er
"niet zeker", dan bevestigde de database de opslag niet: zoek in het magazijn of het bericht er staat voordat
iemand het opnieuw aanlevert. Het `berichtId` staat in de regel `LDV_OPSLAG_ONZEKER` vlak ervoor. Dat geldt
voor een aanlevering (`BERICHT_AANGELEVERD`). Bij `LOGBOEKAFWIJKING_AFGEHANDELD` en `AANMELDINGEN_OPNIEUW_AANGEBODEN` kan de beheerder het zonder
risico nog eens doen; welk geval of welke bestemming het was, staat bij *Handelingen*.

Onder *Aansluiting* toont het portaal de instellingen die aandacht vragen. Elke melding draagt het token
waarmee het magazijn haar bij de start logt:

| Token | Instelling | Betekenis |
|---|---|---|
| `OUTBOUND_TLS_DISABLED` | `FBS_LDV_UNSAFE_ALLOW_PLAINTEXT_ENDPOINT` | Het logboek gaat onversleuteld over het netwerk |
| `OUTWAY_TLS_UNVERIFIED` | `FBS_OUTWAY_UNSAFE_ALLOW_UNVERIFIED_TLS` | Het certificaat van de outway wordt niet gecontroleerd |
| `BEHEERPOORT_ONVERSLEUTELD` | `FBS_BEHEERPOORT_TLS=podnetwerk` | Het token van het portaal, en berichten die met de hand worden aangeleverd, gaan onversleuteld over het netwerk |
| `DOWNSTREAM_URL_VALIDATIE_UIT` | `QUARKUS_PROFILE=dev` | Ontwikkelinstellingen: geen controle op de adressen van bestemmingen |
| `BEHEERPOORT_ZONDER_TOKEN` | `METRICS_AUTH_TOKEN` | Niet onveilig: de meetgegevens blijven dicht |
| `BEHEERPOORT_TOKEN_TE_KORT` | het genoemde token | Niet onveilig: het token geldt niet |

Gebruikt het magazijn FSC, dan toont het scherm ook de contracten. Het portaal leest ze bij de interne API
van de FSC-manager, met een eigen clientcertificaat van de interne CA:

| Instelling van het portaal | Waarde |
|---|---|
| `MAGAZIJN_FSC_MANAGER_URL` | Adres van de interne API, bijvoorbeeld `https://manager.example:9443` |
| `QUARKUS_TLS_FSCMANAGER_KEY_STORE_PEM_PORTAAL_CERT` | Bestand met het certificaat van het portaal |
| `QUARKUS_TLS_FSCMANAGER_KEY_STORE_PEM_PORTAAL_KEY` | Bestand met de sleutel daarvan |
| `QUARKUS_TLS_FSCMANAGER_TRUST_STORE_PEM_CERTS` | Bestand met de interne CA |

**Let op het risico.** De manager kent geen rol die alleen mag lezen. Het portaal leest alleen, maar wie het
certificaat of de pod van het portaal in handen krijgt, kan contracten tekenen en intrekken. Elke start logt
daarom `FSC_CERTIFICAAT_KAN_WIJZIGEN`. Wat jullie doen om het risico klein te houden:

- geef het portaal een eigen certificaat, niet dat van de manager of de controller, met een korte looptijd;
- bewaar de sleutel als secret, alleen leesbaar voor het portaal;
- let in de log van de manager op wijzigingen aan contracten die niet van de controller komen;
- vermoed je misbruik, maak dan het certificaat van het portaal onbruikbaar en loop de contracten na.

Wil je dit risico niet, laat `MAGAZIJN_FSC_MANAGER_URL` dan leeg. Het scherm zegt dan dat de contracten hier
niet te zien zijn; de rest van het portaal werkt.

Daar staat ook wanneer de certificaten van het magazijn verlopen. Het portaal leest dat van het adres in
het stelseldocument, en van elk adres in `MAGAZIJN_CERTIFICATEN`, bijvoorbeeld
`inway=inway.example:443,manager=manager.example:443`. Vanaf 28 dagen voor het einde waarschuwt het
scherm; er gaat geen melding uit. Het certificaat waarmee de outway zich bij een ander meldt, is zo niet te
lezen: houd die datum zelf bij.

Onder *Afhankelijkheden* staat of het magazijn de diensten bereikt die het aanroept. Het portaal leest dat in
jullie eigen Prometheus:

| Instelling van het portaal | Waarde |
|---|---|
| `BEHEERPORTAAL_PROMETHEUS_URL` | Adres van Prometheus, bij voorkeur met TLS, bijvoorbeeld `https://prometheus.example` |
| `BEHEERPORTAAL_GRAFANA_URL` | Adres van Grafana in de browser van de beheerder, voor de link naar het dashboard; mag leeg |
| `FBS_MEETGEGEVENS_OMGEVING` | Dezelfde waarde als bij het magazijn |

Met dezelfde instellingen toont *Controle op wissen* of verwijderde berichten op tijd definitief gewist worden: wanneer de
laatste ronde was, wat er gewist is en wat nog wacht. Het scherm gebruikt de grenzen van de meldingen
`MagazijnWissenStaatStil` en `MagazijnWisrondeBlijftUit`. Het gaat uit van een ronde per dag; draait
`retentie.hard-delete.cron` bij jullie minder vaak, dan staat er ten onrechte dat het wissen stilstaat. Bewaart
Prometheus korter dan zeven dagen, dan tellen de cijfers over die kortere tijd.

Het portaal logt niet in bij Prometheus. Sta met een netwerkregel dus alleen het portaal, Grafana en de rest van
de monitoring toe, en geef Prometheus geen publiek adres. Met een `http`-adres kan wie op het netwerk zit de
getoonde stand vervalsen; de start logt dan `PROMETHEUS_ONVERSLEUTELD`. Bij `MEETGEGEVENS_OMGEVING_ONBEKEND`
ontbreekt de omgeving, en kunnen cijfers van twee omgevingen door elkaar lopen.

Heeft Prometheus een certificaat van een eigen CA, zet dan samen
`QUARKUS_REST_CLIENT_PROMETHEUS_TLS_CONFIGURATION_NAME=monitoring` en
`QUARKUS_TLS_MONITORING_TRUST_STORE_PEM_CERTS=<bestand>`. Buiten dev en test start het portaal niet als de
controle van het certificaat uit staat, en nergens met een gebruikersnaam of wachtwoord in een van beide adressen.

Het scherm toont een storing al na één mislukte aanroep zonder geslaagde. De meldingen gaan pas af bij minstens
drie mislukkingen die het hele kwartier duren, dus een storing op het scherm zonder melding kan kloppen.

Zegt het scherm dat er geen meetgegevens zijn, controleer dan of `FBS_MEETGEGEVENS_OMGEVING` gelijk is aan
die van het magazijn, en of Prometheus het magazijn
minstens elke minuut leest: het scherm eist een meting van de laatste twee minuten.

Een uitzondering onder *Instellingen* die pas na de start verandert, ziet het scherm na de volgende start: het magazijn
beoordeelt zijn instellingen dan.

## Meldingen

De alertregels staan in [`beheer/meldingen/berichtenmagazijn.yml`](../beheer/meldingen/berichtenmagazijn.yml) en horen bij
het product; een organisatie laadt ze op haar eigen Prometheus, Mimir of Grafana. Elke regel noemt
deze sectie als `runbook_url`; die over de werklijst van het logboek noemen
[Uitkomst van een verwerking in het logboek](#uitkomst-van-een-verwerking-in-het-logboek). Previews melden niet (`omgeving=~"pr-.*"` valt erbuiten), en elke
regel behalve `…LevertGeenMeetgegevens` telt per omgeving en per magazijn (het label `magazijn`, de OIN): twee magazijnen in één omgeving verbergen elkaar dan niet. De ernst staat als label `severity`: `critical` of `warning`, de
gangbare waarden waarop routeringsregels meestal kiezen. Een `…Verdwenen` die na zeven dagen vanzelf
oplost, is geen herstel; zet bij een bewust opgeheven magazijn of omgeving, of een gewijzigde OIN, een
silence. Drempels en de reden ervoor:
[`beheer/README.md`](../beheer/README.md).

| Melding | Ernst | Wat het betekent | Wat te doen |
|---|---|---|---|
| `MagazijnLevertGeenMeetgegevens` | critical | Vijf minuten lang levert geen enkel magazijn meetgegevens | Draait de dienst (`/q/health`, logs)? Bereikt de scrape de beheerpoort? Zonder meetgegevens zijn de andere regels blind |
| `MagazijnVerdwenen` | critical | Eén magazijn leverde de afgelopen zeven dagen wel meetgegevens, nu niet meer | Zelfde als hierboven, voor dat ene magazijn |
| `MagazijnHerstartSteeds` | warning | Drie of meer herstarts in een uur | De log vlak voor elke herstart, en of het geheugen op is (OOM) |
| `MagazijnFoutpercentageHoog` | critical | Meer dan 5% van de verzoeken eindigt in een 5xx; een open circuit breaker (503) telt mee | Gaat `MagazijnLogboekWeigert` ook af, dan is het logboek de oorzaak. Anders de log op `errorId` en de database (databaseverbindingen in het dashboard) |
| `MagazijnKeurtVeelAf` | warning | In een halfuur zijn meer dan twintig aanleveringen afgekeurd, en meer dan de helft van het totaal | Kijk in het dashboard (rij Aanleveren) welke reden stijgt, en neem contact op met de aanleverende organisatie; zij kreeg bij elke afkeuring de reden terug |
| `MagazijnToestemmingOnbekend` | critical | Meer dan de helft van de toestemmingscontroles bij de Profiel-service mislukt, en meer dan vijf in een kwartier. Aanleveringen aan burgers en bedrijven komen er dan niet door | Zoek in de log `Client error 401` of `403` met `type=ClientWebApplicationException` (toegang van het magazijn: credential, grant), `Profiel-service 404 die geen` (adres of koppeling, zie [profiel-404-alert](operations/profiel-404-alert.md)), `Server error` met datzelfde type of `ProcessingException` (storing of netwerk). De organisatie moet de berichten opnieuw aanbieden |
| `MagazijnWeigertAanleveringen` | critical | De database of de Profiel-service faalde zo vaak dat het magazijn aanleveringen direct weigert (`503`); de organisatie moet ze opnieuw aanbieden | Zoek `Circuit breaker open` in de log: bij `valideerAanlevering` is het de Profiel-service, bij `slaBerichtOp` de database. Na vijf seconden laat het magazijn weer aanleveringen door; slagen die, dan gaat de melding over. Geweigerde berichten komen niet vanzelf terug |
| `MagazijnDienstOnbereikbaar` | critical | Een kwartier lang lukte geen enkele aanroep van de genoemde dienst (label `afhankelijkheid`), en de storing ligt waarschijnlijk daar. Bij `profielservice` komen aanleveringen aan burgers en bedrijven er niet door; bij `notificatie` en `aanmeld` mislukt een aanmelding definitief, meteen als de inway een 4xx geeft en anders na enkele minuten (zie `MagazijnPublicatieMislukt`) | Meld het bij de beheerder van die dienst. Het dashboard toont de oorzaak (rij *Bereikbaarheid van andere diensten*). Alleen `netwerkfout`? Controleer ook of het ingestelde adres nog klopt. `fsc_fout`? Zoek `FSC-foutcode` of `Bericht-publicatie definitief mislukt` in de log. `COULD_NOT_SETUP_CONN_TO_INWAY` of `ERROR_CODE_SERVICE_UNREACHABLE`: de inway of de dienst erachter is niet bereikbaar; dat kan ook ons eigen certificaat zijn dat de inway weigert. `ERROR_CODE_SERVICE_NOT_FOUND` of `ERROR_EXECUTING_PLUGIN_CHAIN`: het ligt in de inway van de ander; geef de code door. Onze eigen dienst blijft gereed; nieuwe aanleveringen en aanmeldingen lukken weer zodra de ander terug is, definitief mislukte aanmeldingen gaan niet vanzelf alsnog. Bij minder dan ongeveer één aanroep per vijf minuten kan de melding uitblijven. Ze blijft na herstel nog tien minuten staan; bij een bijna gelijke stand kunnen deze melding en die over de koppeling tegelijk aan staan. |
| `MagazijnKoppelingStuk` | critical | Zelfde, maar de oorzaak ligt waarschijnlijk aan onze kant: adres, certificaat, FSC-contract of eigen outway. Een aanmelding mislukt meteen definitief na een 3xx of 4xx, een TLS-fout, een configuratiefout of een bericht dat niet op te bouwen is, en anders na enkele pogingen | Kijk in het dashboard naar de oorzaak. `fsc_fout`: zoek `FSC-foutcode` of `Bericht-publicatie definitief mislukt` in de log en controleer grant-hash, contract en outway; `SERVER_ERROR`, `TRANSACTION_LOG_WRITE_ERROR`, `ERROR_WHILE_AUTHORIZING_REQUEST` en `UNABLE_TO_GET_TOKEN_FOR_GRANT_HASH` kunnen ook van de inway of manager van de ander komen. `http_fout`: adres en toegang. `netwerkfout`: de eigen outway is niet bereikbaar. `tls_fout`: het certificaat van de andere kant (verlopen, verkeerde naam) of onze trust-store. `onverwacht`: een fout in onze eigen code, meld het met de logregel bij het ontwikkelteam. `configuratiefout`: de reden staat in de log bij `categorie=ConfiguratieFout` |
| `MagazijnToegangGeweigerd` | warning | Zo'n tien keer of vaker in een kwartier vroeg iemand een bericht op, of wijzigde of verwijderde het, dat van een andere ontvanger is: misbruik, of een afnemer die de verkeerde ontvanger meestuurt. Deze melding ziet niet alles: een onbekend bericht-id geeft een `404` en telt niet mee, en wie de ontvanger van een ander opgeeft, krijgt diens berichten zonder weigering | Zoek `Autorisatie geweigerd` in de log (`berichtId`, type ontvanger en `[trace_id:span_id]`). Welke afnemer het was, zoek je op tijdstip in het transactielog van de FSC-inway; verkeer dat niet via de inway kwam, staat daar niet in. Is ook de opgegeven ontvanger nodig, laat dan iemand met inzage in het logboek de regel opzoeken en alleen melden of het steeds dezelfde is. `trace_id` en `span_id` wijzen samen één regel aan; de `trace_id` alleen kan bij meer verzoeken horen, want de aanroeper kan hem meesturen. Meldt het zich vlak na een uitrol van een afnemer, denk dan eerst aan een fout daar |
| `MagazijnPublicatieStaatStil` | warning | Een aanmelding wacht al meer dan een kwartier op publicatie | Meestal de bestemming: kijk naar de afleverpogingen per uitkomst; zie [Outbox-monitoring](#outbox-monitoring) |
| `MagazijnPublicatieMislukt` | warning | Er staan definitief mislukte aanmeldingen; het magazijn probeert ze niet opnieuw. Die van een verwijderd bericht tellen niet mee. Bij `notificatie` krijgt de ontvanger geen melding, bij `aanmeld` ziet hij het bericht pas bij zijn volgende ophaalronde. De melding stopt twintig minuten nadat er geen meer staan. Ze stopt ook als het magazijn zo lang niets meet; dat is geen herstel, en dan gaat `MagazijnVerdwenen` of `MagazijnTellingVerouderd` af | Zoek `Bericht-publicatie definitief mislukt` in de log (met `berichtId`, `doel` en `reden`) en herstel de bestemming. Wat de bestemming antwoordde, staat alleen in `laatste_fout`. Bied de aanmeldingen daarna opnieuw aan, in het beheerportaal onder *Wachtrij* ([Outbox-monitoring](#outbox-monitoring)) |
| `MagazijnPublicatieTlsFout` | critical | De TLS-handshake met een bestemming faalt. Zo'n aanmelding krijgt geen retry: elke nieuwe aanmelding naar die bestemming mislukt meteen definitief (`MagazijnPublicatieMislukt` gaat ook af) | Zoek `TLS-handshake faalt bij downstream-aflevering` in de log; controleer het certificaat van de bestemming (verlopen, verkeerde naam) en de trust-store van het magazijn. Lost de melding vanzelf op, dan is dat nog geen herstel: misschien was er een kwartier geen aanmelding |
| `MagazijnOpschonenFaalt` | warning | De laatste ronde van het opschonen van de outbox mislukte; oude, gepubliceerde aanmeldingen blijven staan | Zoek een `ERROR` met `Outbox-opschoning` in de log (staat die er niet, dan `PublicatieDeliveriesOpschoner`), en controleer de database. De volgende ronde komt een dag later, of vijf minuten na een herstart. De melding dooft zodra een ronde slaagt ([Outbox-monitoring](#outbox-monitoring)) |
| `MagazijnOpschonenBlijftUit` | warning | Er is al meer dan anderhalve dag geen ronde van het opschonen van de outbox afgerond, ook geen mislukte: hij draait niet, of hij hangt | Zoek in de log op `PublicatieDeliveriesOpschoner` en op meldingen van de scheduler. Een herstart van de pod start na vijf minuten een nieuwe ronde |
| `MagazijnDatabaseOnbereikbaar` | critical | Minstens één pod krijgt twee minuten lang geen verbinding met de database; aanleveren, ophalen en publiceren falen | Zoek `niet bereikbaar` in de log en neem de laatste regel. SQLState `08…`: draait de database? `57P…`: hij start of stopt. `57014`: hij antwoordt te traag. `53300`: het maximum van de rol of de server is bereikt. `28…`: inloggen mislukt. Geen SQLState: de pool van de pod was op. Antwoordt de database weer, dan herstelt de pod binnen enkele minuten; blijft de melding daarna staan, herstart dan de pod. |
| `MagazijnDatabasemetingStaatStil` | critical | Minstens één pod rondde drie minuten lang geen databasemeting af. Meestal antwoordt de database of het netwerk niet meer, en dan hangen verzoeken ook | Gaat `MagazijnDatabaseOnbereikbaar` ook af, volg dan eerst die. Kijk anders of de database draait en vanuit de pod te bereiken is. Is dat in orde, herstart dan de pod |
| `MagazijnVerbindingenBijnaOp` | warning | Meer dan 80% van de verbindingen van de rol of de server is in gebruik; bij 100% weigert de database elke nieuwe | Bij `rol`: welke onderdelen delen hem, en past de limiet nog bij de som van hun pools (op ZAD: [zad-gitops.md](operations/zad-gitops.md#de-database-rol-van-een-deployment-de-connection-limit))? Bij `server`: de beheerder van de databaseserver |
| `MagazijnPoolBijnaOp` | warning | Een pod gebruikt al vijf minuten meer dan 80% van zijn eigen pool; is die vol, dan wachten verzoeken en falen ze | Gaat `MagazijnDatabaseOnbereikbaar` ook af, volg dan eerst die. Duren bewerkingen langer dan normaal (dashboard, rij Database)? Zoek dan de trage query of de vastgehouden transactie; anders is er meer verkeer dan de pool aankan |
| `MagazijnTellingVerouderd` | warning | De telling van de achterstand loopt meer dan tien minuten achter, of slaagde sinds de start nooit | De log op `Telling van de publicatie-achterstand mislukt`, en de database. Zolang dat zo is, zeggen `MagazijnPublicatieStaatStil` en `MagazijnPublicatieMislukt` niets: een nieuwe mislukking geeft geen melding, en een opgeloste melding is geen herstel. `fbs_publicatie_mislukt_total` telt wel door |
| `MagazijnWissenStaatStil` | warning | Het definitief wissen loopt meer dan twee dagen achter | `fbs_retentie_fouten_total` per soort, en de log van `HardDeleteJob` |
| `MagazijnWisrondeBlijftUit` | warning | Er is al meer dan anderhalve dag geen wisronde gedraaid, terwijl het magazijn er toen al was (ook als de pods intussen herstartten) | De log van `HardDeleteJob` en de scheduler (`retentie.hard-delete.cron`). De achterstand hierboven wordt alleen bij een start en na een ronde gemeten, dus die regel ziet dit mogelijk niet |
| `MagazijnWissenFouten` | warning | Fouten bij het wissen: een bericht niet te wissen (of dat is onbekend), gewist zonder logregel, of een afgebroken ronde. Mislukt een hele batch, dan stopt de ronde | De log van `HardDeleteService`; bij `logboek`, en bij `wissen` met onbekende uitkomst, ook `LDV_WISSEN_ONTBREEKT` |
| `MagazijnLogboekWeigert` | critical | Het logboek kon een verwerking niet vastleggen; het magazijn faalt dicht | De database van het logboek, en de log op `Onverwachte exception` met `type=…LogboekWriteException` of `type=…SpanStorageException` |
| `MagazijnLogboekWaarschuwing` | warning | Een alert-token van het logboek (label `code`) | Elk geval staat in het magazijnportaal onder *Werklijst logboek*; wat te doen staat per token in [Uitkomst van een verwerking in het logboek](#uitkomst-van-een-verwerking-in-het-logboek) |
| `MagazijnWerklijstNietBewaard` | warning | Een pod heeft al vijf minuten gevallen voor de werklijst van het logboek die niet in de database komen; de werklijst in het portaal is dan niet volledig, ook als die zegt dat er niets openstaat | Zoek `logboekafwijkingen nog niet bewaard` in de log voor de oorzaak (database weg, schijf vol, rechten). Herstart de pod niet voordat de database weer schrijft: dan staan de gevallen alleen nog in de log |

## Pre-existing aandachtspunten

* **Aanlever-endpoint heeft geen authenticatie**. PoC-scope. Vóór
  productie: mTLS via PKIoverheid + OIN-binding op client-cert valideren
  vóór `opslaanBericht`, conform Digikoppeling/FSC.
