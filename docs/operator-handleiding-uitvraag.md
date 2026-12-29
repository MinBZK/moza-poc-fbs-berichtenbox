# Operator-handleiding — FBS Berichtenuitvraag

Deze handleiding beschrijft de **verplichte productie-overrides** en operationele
aandachtspunten voor de Berichtenuitvraag. De tegenhanger voor het magazijn staat in
[`operator-handleiding.md`](operator-handleiding.md); voor lokaal werk geldt
[`ontwikkelen.md`](ontwikkelen.md).

De uitvraag onderscheidt zich operationeel van het magazijn op drie punten: hij houdt een
sessiecache in Redis, hij bevraagt tijdens één ophaalactie meerdere magazijnen tegelijk, en hij
leunt op de externe Profiel-service om te bepalen wélke magazijnen dat zijn. De meeste knoppen
hieronder gaan over die drie.

## Verplichte productie-overrides

Zonder deze waarden start de service niet, of start hij wél maar zonder de bescherming die het
profiel `%prod` hoort te geven. Waar geen default staat, is dat opzet: fail-closed.

| Property / env var | Doel | Faalwijze |
|---|---|---|
| `REDIS_HOSTS` | Adres van de sessiecache. Buiten dev/test verplicht `rediss://` | Geen default in `%prod`: ontbreekt de var, dan faalt de expressie-expansie bij boot. Een `redis://`-adres laat `RedisVerbindingValidator` de start weigeren |
| `REDIS_PASSWORD` | Wachtwoord op de sessiecache; als losse secret, niet in de hosts-URL, zodat het niet in connection-strings of logs meelekt | Geen prod-default; ontbreekt = start geweigerd door dezelfde validator |
| `FBS_REDIS_UNSAFE_ALLOW_PLAINTEXT` | **BEWUST ONVEILIG.** Zet de transport-eis op de sessiecache uit; de wachtwoord-eis blijft staan. Default `false` | Geen faalwijze — dat is het punt. De validator laat door en logt bij élke boot een WARNING met het stabiele token `REDIS_UNPROTECTED` |
| `HTTP_TLS_TERMINATION` | Waar inkomende TLS termineert: `app` (default, TLS in de Quarkus-laag, vereist keystore) of `mesh` (ingress termineert, container krijgt plain http) | `HttpTlsValidator` weigert de start bij een ontbrekende keystore onder `app`. De default is fail-closed: zonder expliciete keuze boot de service niet onversleuteld |
| `PROFIEL_SERVICE_URL` | Endpoint van de Profiel-service, die bepaalt welke magazijnen een ontvanger heeft | Geen prod-default. `ProfielServiceEndpointValidator` dwingt `https://` af in prod/staging/acceptatie |
| `MAGAZIJN_<X>_URL` | Eén URL per deelnemende organisatie, onder `magazijnen."<OIN>".url` | `ConfigMagazijnregister` valideert bij boot en weigert buiten dev/test een niet-https-adres (via `OutboundTlsValidator`) |
| `MAGAZIJN_<X>_NAAM` | Weergavenaam per deelnemende organisatie, onder `magazijnen."<OIN>".naam`; die naam ziet de ondernemer bij elk bericht in zijn lijst | **Verplicht.** Een ontbrekende naam laat de config-binding al falen, een lege of alleen-whitespace naam wordt door `ConfigMagazijnregister` geweigerd. Beide blokkeren de start — liever dat dan een berichtenlijst met een lege afzenderkolom |
| `MAGAZIJN_<X>_GRANT_HASH` | FSC-grant-hash per magazijn. Aanwezig → `Fsc-Grant-Hash`/`-Transaction-Id` op elke call; leeg → het magazijn wordt zónder outway aangeroepen | Geen. **Let op:** een lege waarde is de veilige uitkomst, een *ontbrekende sleutel* niet — dan meldt de contract-bootstrap wel een hash, maar bindt niets die waarde en gaat het verkeer buiten de FSC-keten om terwijl alles groen meldt |
| `PROFIEL_SERVICE_GRANT_HASH` | Idem voor de Profiel-service | Idem |
| `LDV_DBMS`, `LDV_POSTGRES_URL`, `LDV_POSTGRES_USERNAME`, `LDV_POSTGRES_PASSWORD` | Logboek Dataverwerkingen; buiten dev/test TLS-verplicht op de URL | Zie de [magazijn-handleiding](operator-handleiding.md#verplichte-productie-overrides) — de LDV-configuratie en de bijbehorende `FBS_LDV_UNSAFE_ALLOW_PLAINTEXT_ENDPOINT`-klep zijn voor beide services identiek |

## De onveilige plaintext-override op de sessiecache

`fbs.redis.unsafe-allow-plaintext` (env var `FBS_REDIS_UNSAFE_ALLOW_PLAINTEXT`) schakelt de
transport-eis op de sessiecache uit. De wachtwoord-eis blijft wél staan.

Wat je opgeeft: de sessiecache bevat berichtsamenvattingen gekoppeld aan een identificatienummer
van de ontvanger. Zonder TLS gaan die onversleuteld over het netwerk (BIO 13.2.1 / AVG art. 32).
`rediss://` alleen is trouwens niet genoeg — Quarkus zet standaard géén hostnaam-verificatie aan;
daarom staan `quarkus.redis.tls.hostname-verification-algorithm=HTTPS` en `tls.trust-all=false`
vast in alle drie de deploy-profielen. Versleutelen zonder peer-verificatie bewijst niet dát de
opslag aan de andere kant zit.

Alleen verantwoord wanneer het netwerkpad zelf transport-security levert (mesh-mTLS of een
niet-routeerbaar intern segment binnen één cluster), of wanneer er geen echte persoonsgegevens
stromen. Verplicht bij gebruik: een alert-regel (Loki/SIEM) op `REDIS_UNPROTECTED`. Zonder die
regel scrolt de waarschuwing weg en blijft de klep onopgemerkt aan staan nadat het netwerk wél
TLS kreeg — dezelfde afweging als bij de LDV-klep in de magazijn-handleiding.

## Timeout-budgetten (er gelden twee harde invarianten)

De uitvraag heeft twee ketens waarin een binnenste en een buitenste timeout op elkaar moeten
aansluiten. Beide worden bij het opstarten gecontroleerd; klopt de verhouding niet, dan start de
service niet.

**Magazijn-keten** — `magazijn-client.read-timeout-ms` MOET groter zijn dan
`berichtensessiecache.magazijn-query-timeout-seconds` (×1000). De query-timeout slaat dan als
eerste aan en levert een TIMEOUT-event op; de read-timeout is het vangnet dat de socket alsnog
vrijgeeft. Draai je het om, dan blijft een hangend magazijn de worker-thread bezet houden.

De read-timeout stopt zodra de headers binnen zijn. Valt een magazijn daarna stil, dan sluit de
uitvraag de connection na **twee keer** de read-timeout. Dat geldt ook voor het openen, bijwerken en
verwijderen van een bericht (`magazijn-router.read-timeout`); bijlagen hebben hun eigen grens,
`berichtenuitvraag.bijlage.max-stilstand`. De grens telt vanaf het laatste ontvangen stuk: een
antwoord dat blijft druppelen, breekt de uitvraag niet af.

**Profiel-keten** — `profiel.resolver.outer-await-seconds` MOET groter zijn dan
`profiel.resolver.inner-timeout-seconds`, anders slaat de buitenste als eerste aan en verliest de
aanroeper de timeout-classificatie.

| Property | Env var | Default | Wanneer aanpassen |
|---|---|---|---|
| `magazijn-client.connect-timeout-ms` | `MAGAZIJN_CONNECT_TIMEOUT_MS` | `2000` | Hoger bij magazijnen achter een trage outway |
| `magazijn-client.read-timeout-ms` | `MAGAZIJN_READ_TIMEOUT_MS` | `12000` | Altijd samen met de query-timeout aanpassen; de invariant blijft leidend |
| `berichtensessiecache.magazijn-query-timeout-seconds` | `MAGAZIJN_QUERY_TIMEOUT_SECONDS` | `10` | Verlaag om een traag magazijn eerder als gedegradeerd te melden |
| `magazijn-router.read-timeout` | — | `PT10S` | Hoe lang openen, bijwerken en verwijderen op een magazijn wacht. De service start niet met 0 of minder |
| `profiel.resolver.inner-timeout-seconds` | `PROFIEL_INNER_TIMEOUT` | `18` | Herijken zodra je `PROFIEL_RETRY_JITTER` of de read-timeout verhoogt — de startup-validatie borgt alleen outer > inner, niet inner > retry-budget |
| `profiel.resolver.outer-await-seconds` | `PROFIEL_OUTER_AWAIT` | `25` | Zie de invariant hierboven |
| `berichtensessiecache.cache-await-timeout-seconds` | `CACHE_AWAIT_TIMEOUT_SECONDS` | `5` | Max wachttijd op één Redis-commando tijdens de ophaal-orkestratie |
| `berichtensessiecache.facade-await-timeout-seconds` | `FACADE_AWAIT_TIMEOUT_SECONDS` | `5` | Idem voor élk lees-/schrijfpad door de `Sessiecache`-facade; overschrijding geeft 503 |

## Gelijktijdige magazijn-bevragingen

De uitvraag bevraagt de magazijnen met blokkerende calls op de gedeelde worker-pool. Twee grenzen
houden dat in de hand, en ze doen iets verschillends:

`max-concurrent` is het plafond op het aantal worker-threads dat tegelijk een magazijn bevraagt,
over alle sessies heen. `max-parallel-per-ronde` bepaalt hoeveel bevragingen één ophaalronde
tegelijk onderweg heeft; de rest van de organisaties wacht op zijn beurt zonder een thread of een
permit te bezetten.

**De grens is een wachtrij, geen zeef.** Is er geen vrije permit, dan wacht de bevraging
asynchroon tot `max-wachttijd-ms` en levert ze pas daarna de status `NIET_OPGEHAALD` — een eigen
uitkomst op de SSE-stroom die zegt "dit deel ontbreekt nog" en niet "die organisatie deed het
niet". Daarom hoeft `max-concurrent` **niet** mee te groeien met het aantal organisaties waar een
ondernemer bij aangesloten is: honderd organisaties worden bij vijftig per ronde
(`max-parallel-per-ronde`) in twee golven bevraagd, niet gedeeltelijk overgeslagen.

| Property | Env var | Default | Wanneer aanpassen |
|---|---|---|---|
| `berichtensessiecache.magazijn-bulkhead.max-concurrent` | `BERICHTENSESSIECACHE_MAGAZIJN_BULKHEAD_MAX_CONCURRENT` | `50` | Verhoog bij veel gelijktijdige ophaalrondes; houd het een fractie van de worker-pool (zonder expliciete `quarkus.thread-pool.max-threads` minimaal 200 threads), anders verdwijnt de bescherming die deze grens is |
| `berichtensessiecache.magazijn-bulkhead.max-parallel-per-ronde` | `BERICHTENSESSIECACHE_MAGAZIJN_BULKHEAD_MAX_PARALLEL_PER_RONDE` | `50` | Verlaag om één ondernemer minder van de gedeelde capaciteit te laten pakken. MOET ≤ `max-concurrent` blijven — de service start anders niet, dus verlaag je `max-concurrent`, verlaag dan ook deze. Staat standaard gelijk aan `max-concurrent`: één ondernemer mag de volle capaciteit gebruiken, maar een tweede gelijktijdige ronde wacht dan wel meteen |
| `berichtensessiecache.magazijn-bulkhead.max-wachttijd-ms` | `MAGAZIJN_WACHTBUDGET_MS` | `15000` | MOET ≥ `magazijn-query-timeout-seconds` zijn en ≤ 120000 — buiten die band start de service niet. Draai je aan `MAGAZIJN_QUERY_TIMEOUT_SECONDS`, beweeg dit budget dan mee |

`NIET_OPGEHAALD` in de logs staat als `Aggregatie-bulkhead bleef vol; magazijn … niet bevraagd
(OVERBELAST)` op `WARN` — een capaciteitssignaal, geen storing van het magazijn. Welke knop erbij
hoort hangt af van het patroon: komt het in vlagen tijdens pieken, dan is het wachtbudget te krap
voor die piek; blijft het aanhouden terwijl de magazijnen gezond zijn, dan is `max-concurrent` te
laag voor de gelijktijdige belasting en helpt een groter budget alleen om het uit te stellen.

Het slotevent van de ronde telt deze organisaties in `nietOpgehaald`, apart van `mislukt`, en de
regel `Ophaalronde afgerond in … ms` doet hetzelfde. Zoek je naar storingen, kijk dan naar
`mislukt`; `nietOpgehaald` is een capaciteitscijfer. Om dezelfde reden krijgt de logregel van een
ophaalronde in het Logboek Dataverwerkingen alleen een ERROR-child als `mislukt` groter dan nul is of
de ronde zelf strandde: overgeslagen organisaties zijn een keuze van deze service, geen verwerking
die misging. Een gestarte ronde staat zelf op `UNSET`, want haar logregel is al weggeschreven voordat
de ronde loopt.

Een weigering staat ook op `UNSET`, zonder ERROR-child: een `409` omdat er nog niet of nog steeds
wordt opgehaald, een onbekend bericht, een verzoek dat niet aan de regels voldoet (een `X-Ontvanger`
buiten het patroon, een `paginaGrootte` buiten 1–200). De verwerking is dan correct afgerond, met een
weigering (LDV §3.2.2.3). Op `ERROR` staat alleen een 5xx: daar faalde de verwerking zelf.

**Leesregel: een logregel op `UNSET` zonder ERROR-child is correct afgerond — geslaagd of geweigerd;
het antwoord van de dienst zegt welke.** Een ERROR-child van een ophaalronde heeft als
`exception.type` `…uitvraag.OphaalrondeMislukt`, met in `exception.message` `<n> van <m> organisaties
mislukt` of de soort eindfout (`OphalenMisluktVoorBevraging`, `OphalenMisluktNaBevraging`). Bij een
afgebroken stream is het `…common.LdvFoutSamenvatting`, met de klassenaam van de fout. Kon de
ERROR-child niet worden opgeslagen, dan logt de uitvraag `LDV_UITKOMST_ONTBREEKT` op ERROR met
`ontvanger.type`, en bij een mislukte schrijfactie ook de `trace_id:span_id` van de logregel. Zie
verder de [magazijn-handleiding](operator-handleiding.md#uitkomst-van-een-verwerking-in-het-logboek).

Een wijzigend verzoek (een sessie starten of beëindigen, metadata bijwerken, een bericht verwijderen)
dat een 500 kreeg omdat het logboek niet kon schrijven, is wél doorgevoerd: de uitvraag logt dan
`LDV_ZONDER_LOGREGEL` op ERROR, met methode en pad. Meld de ontbrekende regel. De alerts
`[ALERT sessie_veger_faalt]` en `[ALERT opruimen_na_schrijven]` tellen in dezelfde meetwaarde
(`fbs_logboek_waarschuwing_total`, codes `sessie_veger_faalt` en `opruimen_na_schrijven`): daar wist
de Redis-TTL straks gegevens zonder logregel.

**Let op bij een grote fan-out.** Een ophaalronde duurt in het slechtste geval
`⌈organisaties ÷ max-parallel-per-ronde⌉ × (max-wachttijd-ms ÷ 1000 + magazijn-query-timeout-seconds)`.
De wachttijd hoort erbij omdat een bevraging eerst haar budget kan volmaken en daarna alsnog op de
query-timeout kan lopen; alleen zonder gelijktijdige ophaalrondes valt die term weg en blijft
`⌈organisaties ÷ max-parallel-per-ronde⌉ × query-timeout` over. Bij honderd organisaties, vijftig
per ronde, een budget van 15 s en een timeout van 10 s is dat 2 × 25 = 50 seconden — ruim binnen de
vangnet-TTL van de ophaal-lock (`berichtensessiecache.aggregation-lock-ttl`, `PT2M`). In de praktijk
haalt een ronde dat niet: alleen organisaties die niet antwoorden maken hun timeout vol, en het
wachtbudget komt pas in beeld als meerdere ondernemers tegelijk ophalen (gemeten: 10 seconden bij
honderd organisaties). Maar reken de som na vóór je de fan-out of de timeouts vergroot: verstrijkt
de lock middenin een ronde, dan vervalt de bescherming tegen een tweede gelijktijdige ronde voor
dezelfde ontvanger, en slaat de ronde haar resultaat niet op (de berichtenbox krijgt een fout-event,
de log een `WARN` met de lock-TTL). Verhoog dan `aggregation-lock-ttl` mee, of `max-parallel-per-ronde` (binnen
`max-concurrent`). Er is geen startup-controle op deze verhouding — het aantal organisaties van een
ondernemer is bij het opstarten niet bekend.

### De wachtrij volgen in de log

Per ophaalronde staan er twee regels op `INFO`, en die beantwoorden samen de vraag of iedereen aan
bod kwam:

```
Ophaalronde: 100 bevragingen, 50 tegelijk, 50 in de wachtrij
Ophaalronde afgerond in 2431 ms: 100 van 100 organisaties bevraagd (91 geslaagd, 9 niet)
```

Staat er in de tweede regel een lager eerste getal dan het tweede, dan is een organisatie
verdwenen zonder uitkomst — dat hoort niet te kunnen en is een bevinding, geen capaciteitssignaal.

Zet de categorie op `DEBUG` en je ziet er per organisatie bij wanneer ze aan de beurt kwam en of
ze op een permit heeft gewacht:

```
QUARKUS_LOG_CATEGORY__nl_rijksoverheid_moz_fbs_berichtensessiecache__LEVEL=DEBUG
```

```
Magazijn 00000009000000000001 aan de beurt (1 van 100, 0 ms na de start van de ronde)
...
Magazijn 00000009000000000051 aan de beurt (51 van 100, 118 ms na de start van de ronde)
Magazijn 00000009000000000051 wacht op een vrije permit (0 van 50 vrij, al 0 ms onderweg)
Magazijn 00000009000000000051 kreeg een permit na 84 ms wachten
```

De eerste vijftig staan op ~0 ms, de rest schuift op zodra er een plek vrijkomt: dat is de
ronde-wachtrij. De `wacht op een vrije permit`-regels komen daar pas bij als er meerdere
ophaalrondes tegelijk lopen — binnen één ronde is er per definitie een permit vrij op het moment
dat de wachtrij een organisatie oppakt. In dev staat deze categorie al op `DEBUG`.

**De half-open probe van de circuit breaker kan nu zo lang als het wachtbudget bezet zijn.** Staat
een magazijn op half-open (één proef-call na een open circuit) en moet die proef-call op een permit
wachten, dan krijgen andere ophaalrondes voor dat magazijn in dat venster `CIRCUIT_OPEN`. Het
herstel van een magazijn dat allang weer gezond is, wordt daarmee hooguit één wachtbudget
vertraagd. Bewuste afweging: de probe vóór de permit claimen houdt de bestaande eigenschap in stand
dat een dood magazijn geen permits bezet.

## Hoeveel berichten per organisatie

De uitvraag pagineert per magazijn door tot alles binnen is of de bovengrens bereikt is. Zit een
organisatie boven die grens, dan krijgt de ontvanger de eerste berichten die het magazijn levert mét
het `afgekapt`-signaal in het `magazijn-bevraging-voltooid`-event — het magazijn blijft `status: OK`, want zijn post is er
wel degelijk. Het portaal hoort dat signaal te tonen; een berichtenbox die post weglaat zonder het te
melden, laat de ondernemer in de veronderstelling dat hij alles heeft.

| Property | Env var | Default | Wanneer aanpassen |
|---|---|---|---|
| `berichtensessiecache.magazijn-page-size` | `MAGAZIJN_PAGE_SIZE` | `100` | Zelden. Dit is het spec-maximum van de magazijn-API; lager zetten kost extra round-trips binnen hetzelfde tijdsbudget, hoger laat de service niet meer opstarten |
| `berichtensessiecache.max-berichten-per-magazijn` | `MAX_BERICHTEN_PER_MAGAZIJN` | `500` | Verhoog alleen samen met de query-timeout: elke honderd berichten is een extra sequentiële call binnen datzelfde budget, en een magazijn dat de timeout raakt levert hélemaal niets |

De grens ligt op 500 — vijf pagina's van honderd. Dat dekt jaren post bij dezelfde afzender ruim,
terwijl vijf sequentiële calls per magazijn binnen de query-timeout van tien seconden passen. Het is
een cap op het AANTAL berichten, niet op bytes: `quarkus.http.limits.max-body-size` geldt alleen voor
inkomende requests naar deze service, niet voor wat een magazijn terugstuurt.

`afgekapt` betekent niet altijd "de cap geraakt". Het staat er ook wanneer een magazijn zelf een
hoger totaal meldt dan het uitpagineert, of wanneer een bericht onbruikbaar bleek en is overgeslagen.
De logregel noemt daarom alleen wat vaststaat — "leverde minder dan er beschikbaar is" — en niet de
oorzaak: bij die twee gevallen zou "verhoog de cap" de verkeerde knop zijn.

Een magazijn dat in één pagina méér berichten levert dan gevraagd, is iets anders: dat negeert zijn
eigen paginering en wordt als `FOUT` gemeld ("paginering genegeerd"). Die melding hoort bij de
beheerder van dat magazijn, niet bij de ontvanger. Raakt een magazijn de query-timeout voordat zijn
lijst uit is, dan is dat een `TIMEOUT` — geen half resultaat: een halve lijst als geslaagd tonen zou
opnieuw post weglaten zonder dat de ontvanger het kan zien.

## Hoeveel Redis-commando's tegelijk

Het bewaren van een ophaalronde kost twee Redis-commando's per bericht (de hash zelf en zijn
vervaltermijn). Die commando's gaan in batches naar Redis, zodat er nooit meer tegelijk onderweg
zijn dan de client aankan — ongeacht bij hoeveel organisaties de ondernemer is aangesloten.

| Property | Env var | Default | Wat |
|---|---|---|---|
| `berichtensessiecache.redis-batchgrootte` | `REDIS_BATCHGROOTTE` | 256 | Berichten per batch |
| `quarkus.redis.max-waiting-handlers` | `REDIS_MAX_WAITING_HANDLERS` | 2048 | Commando's per connection waarvan het antwoord nog moet komen |

De invariant:

```
berichtensessiecache.redis-batchgrootte  <  quarkus.redis.max-waiting-handlers
```

HSET en EXPIRE zijn per bericht met `.chain` geregen, dus staan nooit tegelijk in de wachtrij —
de piek per batch is de batchgrootte zelf, niet het dubbele. Bij de defaults is dat 256 tegen 2048.
`RedisBerichtenCache.init()` bewaakt deze invariant bij het opstarten: een configuratie die hem
schendt (bijvoorbeeld `REDIS_BATCHGROOTTE` opgehoogd zonder `REDIS_MAX_WAITING_HANDLERS` mee te
bewegen) laat de service niet starten, met een foutmelding die beide sleutels en hun waarden
noemt.

Een hogere batchgrootte betekent minder round-trips naar Redis: een ronde van 2700 berichten kost
11 batches bij batchgrootte 256, elk twee round-trips (een HSET-golf, dan een EXPIRE-golf) — 22
round-trips in totaal. Er is geen reden om de batchgrootte aan te passen zolang
`max-waiting-handlers` op de default staat.

## Cache-levensduur

De env-var tussen haakjes geldt in de profielen `prod`, `staging` en `acceptatie`. Daarbuiten (dev,
compose) werkt de afgeleide naam van de property, bijvoorbeeld `BERICHTENSESSIECACHE_SESSIE_INACTIVITEIT`.

| Property | Default | Wanneer aanpassen |
|---|---|---|
| `berichtensessiecache.sessie.inactiviteit` (`SESSIE_INACTIVITEIT`) | `PT15M` | Een sessie verloopt na zo lang zonder verzoek of verlenging (`_verlengen`). Een open `_volgen`-verbinding houdt hem niet in leven. Gekoppeld aan een portaal: zie *Koppeling met een portaal* |
| `berichtensessiecache.sessie.max-duur` (`SESSIE_MAX_DUUR`) | `PT12H` | Harde bovengrens vanaf de start van de sessie, ook bij continu gebruik. Geeft het portaal bij de start een eerder plafond mee, dan geldt dat |
| `berichtensessiecache.sessie.vangnet-marge` (`SESSIE_VANGNET_MARGE`) | `PT1H` | De Redis-TTL op berichtgegevens staat op `max-duur` + marge. Hij wordt opnieuw gezet bij elke schrijfactie (ophaalronde, aanmelding, `PATCH`, verwijdering) en opgetrokken door een sessiestart naast een lopende sessie; leesverkeer verlengt hem niet. Gegevens blijven bij een mislukt opruimen dus tot `max-duur` + marge na de laatste schrijfactie staan, niet na de eerste ophaalronde. Het is alleen een vangnet; het actieve opruimen bij de laatste uitlog of het verlopen van de laatste sessie van een ontvanger is leidend. De marge is de tijd die de veegtaak na het plafond krijgt om actief op te ruimen, mét logregel; pas als dat de hele marge blijft mislukken, wist Redis zonder logregel. Een uur geeft na `[ALERT sessie_veger_faalt]` tijd om de storing te verhelpen. Korter beperkt hoe lang gegevens na zo'n storing blijven staan, maar vergroot de kans op een wis zonder logregel |
| `berichtensessiecache.sessie.max-per-ontvanger` (`SESSIE_MAX_PER_ONTVANGER`) | `5` | Maximum aantal gelijktijdige sessies per ontvanger; daarboven weigert `POST /sessies` met 429 |
| `berichtensessiecache.sessie.veeg-interval` (`SESSIE_VEEG_INTERVAL`) | `PT30S` | Hoe vaak de veegtaak verlopen sessies opruimt. Eén ronde haalt batches van 100 op zolang die vol zijn, binnen een budget van een half interval; een ontvanger waarvan het opruimen mislukt, schuift een interval (minstens 30 s) naar achteren |
| `berichtensessiecache.aggregation-lock-ttl` | `PT2M` | Vangnet-TTL voor de aggregatie-lock en de BEZIG-status. Bewust losgekoppeld van de TTL op de gegevens: crasht een pod midden in een aggregatie, dan zelfheelt de status na deze tijd in plaats van de ontvanger uren te blokkeren. Moet ruim boven de normale aggregatieduur liggen: een ronde schrijft alleen zolang ze haar eigen lock nog houdt, dus een ronde die langer duurt slaat niets op. Loopt de sessie dan nog, dan krijgt de berichtenbox een fout-event (haal opnieuw op) en staat er `WARN Ophaalronde was haar lock kwijt terwijl er nog een sessie loopt … aggregation-lock-ttl (<waarde>)` in de log; verhoog dan deze waarde. Eindigde de laatste sessie tijdens de ronde, dan eindigt de stream zonder slotevent en volgt alleen `INFO Ophaalronde was de lock kwijt doordat de laatste sessie eindigde` |
| `berichtensessiecache.volg-hartslag` | `PT20S` | Hartslag op `GET /berichten/_volgen`. Controleert of de inlogsessie nog loopt, zonder hem te verlengen; een verlopen sessie sluit de stream hoogstens een hartslag later. Houdt ook proxies wakker die een stille verbinding afbreken (OpenShift-route: 30 s, nginx: 60 s) |
| `profiel.resolver.cache.ttl-seconds` | `30` | In-JVM Caffeine-cache die burst-load richting de Profiel-service absorbeert voor dezelfde ontvanger |
| `profiel.resolver.cache.max-size` | `10000` | Verhoog bij veel gelijktijdige ontvangers; het is een geheugen-plafond |

Elk actief opruimen van berichtgegevens (uitloggen, verlopen, vegen, een start die resten wist)
komt als verwerkingsactiviteit `urn:nl:moz:fbs:verwerkingsactiviteit:berichtenuitvraag:sessie` in
het Logboek Dataverwerkingen. De laatste uitlog van een bekende sessie levert die regel altijd, ook
als er niets te wissen was: de regel legt vast dat er na die uitlog niets meer van de ontvanger
staat. Ook het opruimen na een schrijfactie die kruiste met het einde van de laatste sessie komt
erin: de opruimcontrole verwijdert dan alles wat er van de ontvanger staat, niet alleen wat die
schrijfactie schreef, en zet de ontvanger in de verloopindex, zodat de veegtaak het vastlegt. Twee
uitzonderingen, en beide geven eerst een alert-token in de log:

- het verlopen van de vangnet-TTL, dat zonder logregel wist. Dat gebeurt alleen als het actief
  opruimen langer dan de vangnet-marge uitbleef: na `[ALERT opruimen_na_schrijven]` of bij een
  veegtaak die blijft falen, als geheel of voor een ontvanger (`[ALERT sessie_veger_faalt]`);
- een opruiming die niet in het logboek kon worden geschreven (`LDV_OPRUIMEN_ONTBREEKT`).

Een start waarop het antwoord wegviel terwijl Redis haar wel uitvoerde, laat een sessie achter
waarvan niemand het id kent. Zolang die loopt, is de uitlog van de echte sessie niet de laatste:
die geeft `beeindigd`, en de gegevens blijven staan tot ook die sessie na `inactiviteit` verloopt
en de veegtaak ze opruimt, met logregel.

Regels die je in de logs kunt zien. De eerste twee komen van de veegtaak (`SessieVeger`); bij een
fout of timeout per ontvanger logt de sessiecache (`BlockingSessiecache`) daarnaast een eigen regel
met de foutklasse:

- `WARN Opruimen verlopen sessie mislukt; volgende ronde probeert opnieuw`: Redis gaf een fout; de
  sessie blijft in de index, maar schuift `veeg-interval` (minstens 30 s) naar achteren, zodat de
  ontvangers erachter niet hoeven te wachten. Daarna probeert de veegtaak het opnieuw. Houdt dit
  aan, dan ruimt uiteindelijk de Redis-TTL op. Ernaast staat `ERROR Opruimen van een verlopen sessie
  mislukt (fout=…); een volgende veegronde probeert het opnieuw`, met de foutklasse.
- `WARN Opruimen verlopen sessie niet bevestigd; de gegevens zijn mogelijk gewist, anders probeert een volgende ronde het opnieuw`:
  geen antwoord van Redis, of de pod stopte tijdens het opruimen; de uitkomst is onzeker. Staat de
  sessie nog in de index, dan schuift hij net als bij een fout naar achteren en volgt een nieuwe poging.
  Ernaast staat `WARN Opruimen van een verlopen sessie niet bevestigd binnen … (fout=…)`, of bij een
  stoppende pod `INFO Opruimen van een verlopen sessie onderbroken (fout=…); de veegronde stopt`.
- `WARN Uitstellen van een mislukte opruiming mislukt (…)`: ook het naar achteren schuiven faalde;
  de volgende veegronde ziet dezelfde ontvanger weer vooraan. Valt samen met een Redis-storing.
- `WARN Veegronde gestopt: … ontvangers kwamen in dezelfde ronde terug`: het naar achteren schuiven
  mislukte (bijvoorbeeld een alleen-lezen Redis tijdens een failover), dus de ronde kreeg dezelfde
  ontvangers opnieuw. Ze stopt dan na die batch in plaats van ze tot het einde van haar budget te
  herhalen; de volgende ronde probeert opnieuw. Houdt het aan, dan volgt het alert per ontvanger
  hieronder.
- `WARN Verlopen sessies opruimen mislukt (…); volgende ronde probeert opnieuw`: de veegtaak kon
  de verlopen sessies niet eens opvragen. Eén keer is een hik; op rij leidt het tot het alert
  hieronder.
- `ERROR [ALERT sessie_veger_faalt]`, in twee vormen, beide per pod. Alert-token: zonder werkende
  veegtaak wist de Redis-TTL de gegevens zonder logregel. Controleer Redis (bereikbaar, niet
  alleen-lezen, rechten op `EVAL`), en bij één vastzittende ontvanger de sleutels van die
  ontvanger (bijvoorbeeld een sleutel van het verkeerde type na handwerk).
  - `… veegrondes op rij mislukt (…)`: drie veegrondes op rij konden de verlopen sessies niet eens
    opvragen. Daarna elke tiende mislukte ronde opnieuw, tot er een slaagt.
  - `… ontvanger(s) konden 3 of meer pogingen op rij niet opgeruimd worden (langste reeks …)`: de
    kandidaten zijn wel op te vragen, maar het opruimen van een of meer ontvangers blijft mislukken,
    bijvoorbeeld op een alleen-lezen Redis. Eén regel voor alle vastzittende ontvangers samen,
    daarna elke tiende ronde opnieuw zolang er een vastzit. De regel noemt alleen aantallen. Na een
    mislukking schuift een ontvanger minstens 30 s op, dus drie pogingen duren een paar minuten.
- `ERROR LDV_OPRUIMEN_ONTBREEKT`: het opruimen is gebeurd maar kon niet in het logboek worden
  vastgelegd. Alert-token. De regel draagt een eigen `foutId`, de aanleiding, de uitkomst, het type
  ontvanger en de klasse van de oorzaak, maar bewust niet de ontvanger, want dat kan een BSN zijn.
  De ontbrekende LDV-regel is dus niet achteraf aan te vullen. Controleer de LDV-verbinding, en
  **meld de ontbrekende regels aan de privacy officer**, met het tijdvenster (eerste en laatste
  regel) en het aantal regels (verschillende `foutId`'s). De verantwoording (AVG art. 5(2)) mist
  dan regels die niet te herstellen zijn; dat hoort vastgelegd te worden. Met
  `ontvanger.type=onbekend` kán er hoe dan ook geen logregel komen: de verloopindex noemt alleen
  een hash van de ontvanger, en de leesbare vorm (`…:ontvanger`, met dezelfde vangnet-TTL als de
  gegevens) was al verlopen, onleesbaar, of hoorde niet bij de index-entry. Dat laatste meldt ook
  `ERROR Leesbare ontvanger hoort niet bij zijn index-entry`: wijst op handwerk of een
  herstelscript in Redis. Een opruiming zonder bekende ontvanger die blijft mislukken, geeft per pod
  één regel bij de eerste mislukte poging en één bij de opruiming die ten slotte lukt, niet bij elk
  uitstel; tel per pod dus hoogstens twee `foutId`'s per gat. Het verlopen gebeurt pas als de
  veegtaak een ontvanger langer dan de vangnet-marge niet kon opruimen; zie dan ook
  `[ALERT sessie_veger_faalt]`.
- `WARN Opruimen zonder lopende sessie mislukt (fout=...); de veegtaak ruimt het op`: een
  ophaalronde, aanmelding of verwijdering kruiste met het einde van de laatste sessie, en het
  opruimen daarna faalde. De ontvanger staat gemarkeerd in de verloopindex; de volgende veegronde
  ruimt op en legt het vast. Geen actie nodig, tenzij het aanhoudt (dan is Redis instabiel).
- `ERROR [ALERT opruimen_na_schrijven]`: een schrijfactie kon de veegtaak niet waarschuwen. De
  regel begint met wat er misging: `Opruimen na een aanmelding mislukt`, `Aanmelding niet
  bevestigd` of `Verwijderen niet bevestigd` (Redis antwoordde niet op het schrijven zelf, dat dus
  toch gelukt kan zijn), of `Opruimen zonder lopende sessie mislukt`; en daarna dat ook het
  markeren voor de veegtaak faalde. Eventueel geschreven gegevens blijven onzichtbaar staan tot de
  Redis-TTL ze wist, en dat wissen komt niet in het logboek. Alert-token; controleer de
  bereikbaarheid van Redis. Tijdens een Redis-storing kan het per mislukte aanmelding verschijnen.
  De regel noemt alleen fouttypes: welke ontvanger het betreft, staat bewust niet in de log.
- Een uitlog of start waarop Redis niet op tijd antwoordt (`503`), of met een antwoord dat de
  dienst niet kent (`500`), komt als opruiming met uitkomst `onbevestigd` in het logboek
  (aanleiding `uitgelogd` of `nieuwe-start`): het wissen kan al gebeurd zijn.
- `WARN Ophaalronde was haar lock kwijt terwijl er nog een sessie loopt`: de ronde duurde langer
  dan `aggregation-lock-ttl` en heeft niets opgeslagen; de berichtenbox kreeg een fout-event met
  dezelfde `errorId` als referentie. Zie de rij `aggregation-lock-ttl` hierboven.

In het logboek zelf:

- De logregel van een start (`uitvraag-sessie-start`) draagt `fbs.sessie.start.uitkomst`:
  `gestart`, of `geweigerd` bij een start boven de grens (`429 te-veel-sessies`) of een ongeldig
  verzoek (`400`, zoals een plafond in het verleden). Een weigering staat zonder status `Error`: het
  is een bedoelde weigering of een fout van de afnemer, geen storing. Bij een storing (`503`)
  ontbreekt het attribuut, want dan is niet bekend of er een sessie begon.
- De logregel van een uitlog (`uitvraag-sessie-einde`) draagt `fbs.sessie.einde.uitkomst`:
  `opgeruimd`, `beeindigd` (er lopen nog andere sessies) of `onbekend` (de sessie bestond niet en
  er is niets gewist). Zolang er geen authenticatie is, kan iedereen een uitlog voor een
  willekeurige ontvanger aanvragen; zo'n regel is aan `onbekend` te herkennen.
- Opvragen (`GET /sessies/huidige`) en verlengen (`_verlengen`) leveren geen eigen logregel, net als
  het verlengen door elk ander verzoek in de sessie.

### Verwerkingsregister en DPIA

De verwerkingsactiviteit `urn:nl:moz:fbs:verwerkingsactiviteit:berichtenuitvraag:sessie` hoort in het
verwerkingsregister en in de DPIA. Leg daar met de privacy officer vast:

- **Doel:** de tijdelijke kopie van de berichtgegevens van een ontvanger alleen bewaren zolang hij een
  lopende inlogsessie heeft, en elk wissen ervan verantwoorden.
- **Bewaartermijnen:** 15 minuten na het laatste verzoek of de laatste verlenging (`inactiviteit`),
  hoogstens 12 uur na de start (`max-duur`, of het eerdere plafond van het portaal); de Redis-TTL van
  13 uur (`max-duur` + `vangnet-marge`) is alleen een vangnet als het actief wissen faalt. Wijk je in
  een omgeving af van de defaults, neem dan die waarden op.
- **Grondslag:** dezelfde als die van de berichtenuitvraag zelf: de sessie-administratie en het
  logboek ervan horen bij het tonen van de berichten, niet bij een eigen doel. Stel met de privacy
  officer de concrete wettelijke grondslag vast (naar verwachting een taak van algemeen belang, AVG
  art. 6(1)(e)).
- **Gegevenscategorieën:** het identificatienummer van de ontvanger (BSN, RSIN, KVK-nummer of OIN;
  voor een BSN geldt UAVG art. 46); de metadata van zijn berichten (afzender, onderwerp,
  publicatietijdstip, leesstatus, map, namen van bijlagen; de berichttekst blijft in het
  magazijn); de sessie-administratie (een hash per sessie-id, met verloop en plafond, en dus
  wanneer iemand van de onderneming actief was); en de verloopindex hieronder.
- **Logregels over in- en uitloggen:** het logboek krijgt per ontvanger, met hem als betrokkene,
  `uitvraag-sessie-start`, `uitvraag-sessie-einde` en `uitvraag-sessie-opruimen`. Daarmee legt het
  vast wanneer er voor die ontvanger werd in- en uitgelogd en wanneer zijn gegevens gewist zijn.
  Die regels volgen de bewaartermijn van het logboek, niet de termijnen hierboven; neem ze zo op in
  het register.
- **Wat de verloopindex bewaart:** één stelselbrede sleutel (`berichtensessiecache:v4:verloop`) met
  per ontvanger zijn kenmerk en het verloopmoment van zijn laatste sessie. Het kenmerk is SHA-256
  zonder geheim over het identificatienummer: een pseudoniem, geen anonimisering. Er zijn zo'n 10⁸
  geldige BSN's, dus wie de index kan lezen, rekent met een woordenboek elk kenmerk in minuten
  terug; behandel de index als persoonsgegeven. De sleutel heeft een TTL van `max-duur` +
  `vangnet-marge` + `max-duur` (standaard 25 uur), die elke bijwerking opnieuw zet. Draait de
  veegtaak niet meer, dan verdwijnt de index dus uiterlijk zo lang na de laatste sessieactiviteit;
  hij verloopt nooit vóór de gegevens waar hij naar wijst. De leesbare ontvanger staat per
  ontvanger apart (`…:ontvanger`), met de vangnet-TTL, en verdwijnt samen met zijn index-entry.

### Koppeling met een portaal

Het portaal is de klok: het bepaalt wanneer de gebruiker inactief of uitgelogd is, voor alle diensten
waarnaar het sessies opent. De inactiviteitstermijn en het plafond van de uitvraag zijn dan alleen
een vangnet, en mogen niet vóór die van het portaal verlopen:

- Zet `berichtensessiecache.sessie.inactiviteit` ruimer dan de inactiviteitstermijn van het portaal
  plus het interval waarmee het portaal verlengt. Voorbeeld: portaal 15 minuten, verlengen hooguit
  eens per minuut, uitvraag `PT20M`. Met de default van `PT15M` kan de uitvraag een sessie laten
  verlopen die het portaal nog als actief ziet.
- Het portaal roept `POST /sessies/huidige/_verlengen` aan bij activiteit van de gebruiker, en stuurt
  `DELETE /sessies/huidige` bij uitloggen en bij zijn eigen time-out. Bij `POST /sessies` geeft het
  zijn eigen plafond mee (`uiterlijkGeldigTot`); de uitvraag neemt het vroegste van dat moment en
  start + `max-duur`.
- Een `401 sessie-ongeldig` terwijl het portaal de gebruiker nog als ingelogd ziet, wijst op een
  `inactiviteit` die te krap staat, of op een portaal dat niet (meer) verlengt.

### Overgang naar sessiegebonden opslag

- **Leeg de berichtenopslag bij de eerste uitrol**, vóór of tijdens het uitrollen: verwijder alle
  sleutels onder `bericht:v4:*` en `berichtensessiecache:*`. Het is alleen een cache; de magazijnen
  blijven de bron, en de berichtenbox haalt na het inloggen alles opnieuw op. Een berichthash van
  vóór de overgang staat niet in de `:sleutels`-set van zijn ontvanger, dus het opruimen bij
  uitloggen of verlopen vindt hem niet en hij blijft staan tot zijn oude TTL afloopt.
- **Volgorde:** de Berichtenbox die sessies start (het portaal, MinBZK/moza-portaal#303) wordt eerst
  gemerged; pas daarna gaat de gepinde Berichtenbox in `compose.yaml` mee. Een berichtenbox zonder sessies krijgt
  `401` op elk pad onder `/berichten`.
- **Redis standalone of Sentinel, geen Cluster.** De sessiescripts wissen sleutels van één
  ontvanger die niet als `KEYS` worden meegegeven en dus over hash-slots heen kunnen liggen.
- **Zet geen entity- of response-body-logging aan op `/sessies`.** Het antwoord van
  `POST /sessies` bevat het sessie-id, en de `toString` van het gegenereerde `Sessie`-model ook; het
  id is een credential.

## Open berichtenboxen (`_volgen`)

Elke open berichtenbox houdt één SSE-verbinding open. Een aanmelding die op de ene pod binnenkomt,
bereikt een berichtenbox op een andere pod via Redis pub/sub (kanaal
`berichtensessiecache:v4:aanmeldingen`); elke pod heeft daar precies één abonnement op, dus één
extra Redis-connection per pod, niet per bezoeker. Hetzelfde kanaal brengt een `PATCH` of `DELETE`
op een bericht naar de andere open berichtenboxen van dezelfde ontvanger. Over het kanaal gaan
alleen de cache-key van de ontvanger, het `berichtId`, de `magazijnId` (de OIN van de organisatie,
geen persoonsgegeven) en bij een wijziging of verwijdering de soort; status en map leest de
ontvangende pod zelf uit de cache. Die sleutel is een SHA-256 zonder geheim over het
identificatienummer en dus een pseudoniem van de ontvanger, geen anonimisering: het kanaal hoort
dezelfde bescherming te krijgen als de rest van Redis (TLS en authenticatie).

| Property | Env-var | Default | Wanneer aanpassen |
|---|---|---|---|
| `berichtenuitvraag.volgen.max-connections` | `VOLGEN_MAX_CONNECTIONS` | `2000` | Plafond op open verbindingen per pod. Daarboven krijgt een berichtenbox een 503 met `Retry-After`; de lijst blijft bruikbaar, alleen het vanzelf binnenkomen valt weg. Verhogen of een replica bijzetten wanneer `Plafond van … gevolgde sessies op deze pod bereikt` in de log verschijnt |
| `berichtenuitvraag.volgen.max-connections-per-ontvanger` | `VOLGEN_MAX_CONNECTIONS_PER_ONTVANGER` | `5` | Plafond per ontvanger **per pod**, zodat één aanroeper het pod-plafond niet voor iedereen opmaakt. Genoeg voor een paar tabbladen en apparaten tegelijk. Met meerdere replica's kan één ontvanger tot dit aantal × het aantal pods streams open hebben: de teller staat in het geheugen van elke pod, niet in Redis. De logregel `Plafond van … open berichtenboxen per ontvanger op deze pod bereikt` noemt dan ook één pod |
| `berichtensessiecache.volg-max-duur` | — | `PT1H` | Maximale duur van één stream; daarna verbindt de berichtenbox opnieuw en gaat de verbinding opnieuw langs het sessiefilter en de plafonds. De stream verlengt de sessie niet: een verlopen sessie sluit hem al bij de eerstvolgende hartslag |
| `berichtensessiecache.volg-lees-timeout` | — | `PT5S` | Hoe lang een stream wacht op het lezen van een gemeld bericht uit de cache. De meldingen van één stream gaan in volgorde, dus een lezing die blijft hangen, houdt de rest op; na deze tijd breekt de stream af (`Gemeld bericht niet te lezen; gevolgde sessie afgebroken`) en verbindt de berichtenbox opnieuw. Alleen verhogen als Redis structureel trager antwoordt |
| `berichtensessiecache.aanmeldingen-controle` | — | `PT30S` | Hoe vaak het abonnement op aanmeldingen zich opnieuw bewijst. Komen twee probes op rij niet terug, dan verbinden alle open berichtenboxen op die pod opnieuw en bouwt de pod een nieuw abonnement; één gemiste probe logt alleen `Probe op het aanmeldkanaal gemist` op INFO. Korter = sneller herstel na een stil weggevallen verbinding, ten koste van een extra `PUBLISH` per pod per tussenpoos |

- **Beide plafonds op `_volgen` tellen per pod.** Het totaal beschermt het geheugen van die pod;
  het plafond per ontvanger voorkomt dat één aanroeper die pod voor iedereen vult. Over pods heen
  wordt niet geteld: dat zou een Redis-aanroep per verbinding kosten, en plekken van een pod die
  wegvalt, zouden blijven staan. Schaal je op, dan groeit de ruimte per ontvanger dus mee.
- **`No handler waiting for message: [subscribe, …]` van `RedisStandaloneConnection` is te
  verwachten.** De Vert.x-client meldt de abonnementsbevestiging soms zo; het abonnement werkt wél.
  De pod bewijst dat zelf met een probe over het kanaal voordat een berichtenbox gaat volgen, en
  daarna periodiek. Pas `Abonneren op aanmeldingen mislukt` of `Abonnement op aanmeldingen
  weggevallen` is een echte storing.
- **Een pod die stopt, logt `Pod stopt; N open streams verbinden opnieuw`** op INFO en sluit
  de streams zonder foutmelding. Bij een rolling update is dat het verwachte beeld, geen storing.
- **`WARN Nieuw bericht|Bijgewerkt bericht|Verwijderd bericht niet doorgegeven aan gevolgde
  sessies (fout=…)`**: de aanmelding, `PATCH` of `DELETE` is in de cache gelukt en het verzoek
  slaagt, maar het kanaal nam de melding niet aan. Open berichtenboxen zien het pas als ze de lijst
  opnieuw lezen. Alleen de foutklasse staat erbij, geen ontvanger. Komt het vaak voor, kijk dan naar
  de bereikbaarheid van Redis; het abonnement van de pods zelf kan dan nog gewoon werken.
- **`WARN Onleesbaar bericht op het aanmeldkanaal genegeerd` tijdens een uitrol** van deze versie is
  te verwachten: een pod op de vorige versie kent de wijzigingen en verwijderingen die de nieuwe pods
  publiceren nog niet en slaat ze over. Nieuwe berichten verstaan beide versies. Buiten een uitrol
  wijst de regel op een defect.
- **Een proxy vóór de uitvraag mag `_volgen` niet bufferen** (nginx: `proxy_buffering off`), anders
  komen de berichten pas bij het sluiten van de verbinding aan.

## Meldingen

De alertregels staan in [`beheer/meldingen/berichtenuitvraag.yml`](../beheer/meldingen/berichtenuitvraag.yml) en horen bij
het product; een organisatie laadt ze op haar eigen Prometheus, Mimir of Grafana. Elke regel noemt
deze sectie als `runbook_url`. Previews melden niet (`omgeving=~"pr-.*"` valt erbuiten), en elke
regel behalve `…LevertGeenMeetgegevens` telt per omgeving. De ernst staat als label `severity`: `critical` of `warning`, de
gangbare waarden waarop routeringsregels meestal kiezen. Een `…Verdwenen` die na zeven dagen vanzelf
oplost, is geen herstel; zet bij een bewust opgeheven of hernoemde omgeving een silence. Drempels en de reden ervoor:
[`beheer/README.md`](../beheer/README.md).

| Melding | Ernst | Wat het betekent | Wat te doen |
|---|---|---|---|
| `UitvraagLevertGeenMeetgegevens` | critical | Vijf minuten lang levert geen instantie meetgegevens | Draait de dienst (`/q/health`, logs)? Bereikt de scrape de beheerpoort? |
| `UitvraagVerdwenen` | critical | De uitvraag in één omgeving leverde de afgelopen zeven dagen wel meetgegevens, nu niet meer | Zelfde als hierboven, voor die omgeving |
| `UitvraagHerstartSteeds` | warning | Drie of meer herstarts in een uur | De log vlak voor elke herstart, en of het geheugen op is (OOM) |
| `UitvraagFoutpercentageHoog` | critical | Meer dan 5% van de verzoeken eindigt in een 5xx. Een 429 (`te-veel-sessies`: meer gelijktijdige sessies voor één ontvanger dan `max-per-ontvanger`) telt in teller noch noemer. Een 503 `te-veel-open-berichtenboxen` of `te-veel-gelijktijdige-downloads` (een plafond per instantie) telt wél mee | Gaat `UitvraagLogboekWeigert` of `UitvraagMagazijnFaalt` ook af? Staat het verkeer op een piek, dan is een plafond de oorzaak. Anders de log op `errorId` en Redis |
| `UitvraagMagazijnFaalt` | warning | Meer dan de helft van de aanroepen van één magazijn (label `address`) eindigt zonder antwoord (`UNKNOWN`, bijvoorbeeld een geweigerde verbinding) of in een 5xx. Een 403, 404 of 410 is een gewoon antwoord en telt niet | Ondernemers zien de berichten van dat magazijn niet; de andere gaan door. Bereikbaarheid van het magazijn, en de FSC-outway als die ertussen zit. Via een outway is `address` die outway, voor alle magazijnen erachter: dan meldt de regel pas als meer dan de helft faalt (een teller per magazijn wacht op MinBZK/MijnOverheidZakelijk#1472) |
| `UitvraagDienstOnbereikbaar` | critical | Een kwartier lang lukte geen enkele aanroep van de genoemde dienst (label `afhankelijkheid`), en de storing ligt waarschijnlijk daar. Ondernemers kunnen hun berichten niet ophalen | Meld het bij de beheerder van die dienst. Het dashboard toont de oorzaak (rij *Bereikbaarheid van andere diensten*). Alleen `netwerkfout`? Controleer ook of het ingestelde adres nog klopt. `fsc_fout`? Zoek `FSC-foutcode` in de log. `COULD_NOT_SETUP_CONN_TO_INWAY` of `ERROR_CODE_SERVICE_UNREACHABLE`: de inway of de dienst erachter is niet bereikbaar; dat kan ook ons eigen certificaat zijn dat de inway weigert. `ERROR_CODE_SERVICE_NOT_FOUND` of `ERROR_EXECUTING_PLUGIN_CHAIN`: het ligt in de inway van de ander; geef de code door. Onze eigen dienst blijft gereed en herstelt vanzelf. Bij minder dan ongeveer één aanroep per vijf minuten kan de melding uitblijven. Ze blijft na herstel nog tien minuten staan; bij een bijna gelijke stand kunnen deze melding en die over de koppeling tegelijk aan staan. |
| `UitvraagKoppelingStuk` | critical | Zelfde, maar de oorzaak ligt waarschijnlijk aan onze kant: adres, certificaat, FSC-contract of eigen outway. Ondernemers kunnen hun berichten niet ophalen | Kijk in het dashboard naar de oorzaak. `fsc_fout`: zoek `FSC-foutcode` in de log en controleer grant-hash, contract en outway; `SERVER_ERROR`, `TRANSACTION_LOG_WRITE_ERROR`, `ERROR_WHILE_AUTHORIZING_REQUEST` en `UNABLE_TO_GET_TOKEN_FOR_GRANT_HASH` kunnen ook van de inway of manager van de ander komen. `http_fout`: adres en toegang. `netwerkfout`: de eigen outway is niet bereikbaar. `tls_fout`: het certificaat van de andere kant (verlopen, verkeerde naam) of onze trust-store. `onverwacht`: een fout in onze eigen code, meld het met de logregel bij het ontwikkelteam |
| `UitvraagLogboekWeigert` | critical | Het logboek kon een verwerking niet vastleggen; de uitvraag faalt dicht | De database van het logboek (`LDV_POSTGRES_URL`), en de log op `Onverwachte exception` met `type=…LogboekWriteException` of `type=…SpanStorageException` |
| `UitvraagLogboekWaarschuwing` | warning | Een alert-token van het logboek of de sessiecache (label `code`), zoals `sessie_veger_faalt` | Per token in deze handleiding. Bij `sessie_veger_faalt` en `opruimen_na_schrijven` wist de Redis-TTL zonder logregel als het opruimen binnen de vangnet-marge niet alsnog lukt |

## Aandachtspunten in bedrijf

- **Persoonsgegevens in de applicatielog.** BSN, RSIN en KvK horen er niet in (AVG art. 5 lid 1c,
  BIO 12.4.1). DEBUG op `nl.rijksoverheid.moz` mag: de eigen code logt een exceptie als `Foutspoor`
  (types en stack, geen meldingen) en een veld als `Veldpad`. Bibliotheken citeren de invoer wel.
  Deze categorieën staan daarom vast, met `level` én `min-level` in `application.properties`, zodat
  ook een lager niveau op precies die categorie niets opent:
  `org.jboss.resteasy.reactive.server.handlers.RequestDeserializeHandler`,
  `org.jboss.resteasy.reactive.server.handlers.ParameterHandler`,
  `org.jboss.resteasy.reactive.common.core.AbstractResteasyReactiveContext` en `WebApplicationException`
  op INFO, en `org.jboss.resteasy.reactive.client.logging` op WARN: de REST-client logt verzoek en
  antwoord met body op INFO, en de Profiel-aanvraag draagt het BSN. Het verkeer van de client is
  daardoor niet in de log te krijgen, ook niet met `quarkus.rest-client.logging.scope`.
  `io.vertx.core.net.impl.ConnectionBase` staat uit: die citeert een antwoord dat geen geldige HTTP is. De
  dienst meldt zo'n antwoord zelf, zonder de inhoud. Stuurt een bron een te kleine `Content-Length`, dan is het
  antwoord afgekapt en staat daar niets over in de log. Zet de root niet op DEBUG: andere bibliotheken zijn niet nagelopen. Een `415`
  noemt de reden niet: die staat op DEBUG in `RequestDeserializeHandler`, en die categorie is bewust
  niet open te zetten.
- **Meetgegevens** staan op de beheerpoort (28086), niet via het publieke adres:
  [`operations/meetgegevens.md`](operations/meetgegevens.md).
  De poort eist het bearer-token uit `METRICS_AUTH_TOKEN` of uit `BEHEERPOORT_EXTRA_TOKEN` (een eigen Prometheus). Zonder dat token weigert hij buiten
  dev/test elk verzoek (`BEHEERPOORT_ZONDER_TOKEN` bij de start); een ontbrekend of verkeerd token
  logt `BEHEERPOORT_GEWEIGERD`. Controleer dan het token dat het platform levert (op ZAD de dienst
  `metrics-scraper`).
- **Een 404 van de Profiel-service** heeft een eigen runbook:
  [`operations/profiel-404-alert.md`](operations/profiel-404-alert.md).
- **Een RediSearch-schemawijziging** vraagt een gecontroleerde index-herbouw:
  [`operations/redisearch-schema-bump.md`](operations/redisearch-schema-bump.md).
- **`Content-Disposition` op een bijlage-download kan persoonsgegevens dragen.** De header draagt
  sinds de inline-weergave de bestandsnaam, en die is door de aanleveraar gekozen
  (`aanslag-de-vries.pdf`). De keten logt hem nergens, maar response-header-logging op een ingress
  of outway zou hem alsnog in een log zetten: laat die uit staan voor dit endpoint.
- **Een bijlage-download streamt vanaf 1 MiB.** Een kleinere bijlage leest de uitvraag helemaal in
  en geeft ze daarna in één keer door, zoals altijd. Een grotere geeft ze door terwijl ze uit het
  magazijn komt, zodat ze niet in haar geheel door de heap gaat.
  - **Wat een gestreamde download vasthoudt:** zolang de afnemer leest, één worker-thread en één
    connection naar het magazijn. Bijlagen hebben per magazijn een eigen client met een eigen
    connection pool, zodat downloads het openen, bijwerken en verwijderen van berichten niet
    verdringen.
  - **`berichtenuitvraag.bijlage.max-streams` (20) en `…max-streams-per-ontvanger` (3)** begrenzen
    hoeveel gestreamde downloads er op een pod tegelijk lopen. Daarboven krijgt de afnemer een 503
    met `te-veel-gelijktijdige-downloads` en `Retry-After`, en logt de uitvraag het plafond (warn
    voor de pod, info per ontvanger). Houd `max-streams` ruim onder de worker-pool
    (`quarkus.thread-pool.max-threads`) en onder de pool van 50 connections per magazijn.
  - **`berichtenuitvraag.bijlage.max-stilstand` (60 s)** begrenst een overdracht die stilligt:
    - aan de kant van het magazijn sluit de bijlage-client een connection die zo lang niets
      ontvangt (de read-timeout stopt zodra de headers binnen zijn);
    - aan de kant van de afnemer reset de uitvraag een download waarvan één write zo lang wacht. Ze
      logt dan `afnemer las langer dan … niet; download afgebroken` op warn.
    - Een afnemer die heel traag maar wel steeds leest, valt hier niet onder; die houdt zijn plek
      zolang de download duurt.
  - **Breekt het magazijn halverwege af**, dan verbreekt de uitvraag de connection met de afnemer.
    Ze logt dan `magazijn-bijlage: overdracht afgebroken nadat het antwoord begonnen was` op error,
    met `berichtId`, `magazijnId` en de `trace_id:span_id` van de logregel.
  - **In het logboek** blijft de logregel van `uitvraag-bijlage` dan op `UNSET`, zonder ERROR-child:
    de afnemer kreeg al een deel van de bijlage, en een verstrekking staat er liever te veel dan te
    weinig in. Dezelfde regel als bij het magazijn, zie
    [Uitkomst van een verwerking in het logboek](operator-handleiding.md#uitkomst-van-een-verwerking-in-het-logboek).
    Breekt het magazijn al af voordat het antwoord begint, dan krijgt de afnemer een 502 en staat de
    logregel zelf op `ERROR`.
  - **Een afnemer die een download annuleert**, is geen fout van de verwerking: dat staat op debug
    in de log, en de logregel blijft zonder ERROR-child.
  - **Een proxy tussen afnemer en uitvraag moet HTTP/1.1 spreken naar de uitvraag** (bij nginx
    `proxy_http_version 1.1`; de standaard is 1.0). Bij HTTP/1.0 eindigt een antwoord zonder
    `Content-Length` met het sluiten van de connection, en dan is een afgebroken overdracht niet van
    een volledige te onderscheiden.
- **Gedeeltelijke storing is normaal gedrag.** Valt één magazijn uit, dan levert de uitvraag de
  overige berichten mét een degradatie-melding; dat is geen fout die je moet wegconfigureren.
- **`quarkus.http.limits.max-body-size` staat op `2M`** als vangnet tegen geheugen-DoS op de
  aanmeld-webhook, de enige request met een noemenswaardige body. Eén CloudEvent draagt maximaal
  één bericht van 1 MiB; de rest is envelope-overhead.
- **Certificaat-validatie richting de Profiel-service** leunt nu op de JVM-default trust-store.
  Een expliciete trust-store voor PKIoverheid-validatie staat nog open als `TODO(#552)`.
- **Uitgaand verkeer door de eigen FSC-outway heeft een eigen trust anchor nodig.** De outway
  serveert zijn poort met een certificaat uit de interne PKI van de peer, en die CA staat niet in
  de JVM-default trust-store. Wijs `MAGAZIJN_A_URL` of `PROFIEL_SERVICE_URL` naar de
  cluster-interne outway, dan horen daar deze variabelen bij. Op ZAD `test` is dat zo ingericht
  voor magazijn-a en de Profiel-service, met de outway `logius-fscoutway` in deployment
  `fsc-logius`; de previews roepen beide rechtstreeks aan:

  | Variabele | Waarde | Effect |
  |-----------|--------|--------|
  | `QUARKUS_TLS_OUTWAY_TRUST_STORE_PEM_CERTS` | het mount-pad van de interne CA, bv. `/etc/fsc/internal/logius/ca/root.pem` | maakt de TLS-configuratie `outway`; de magazijn-clients pakken 'm automatisch op |
  | `QUARKUS_REST_CLIENT_PROFIEL_SERVICE_TLS_CONFIGURATION_NAME` | `outway` | koppelt de profiel-service-client aan datzelfde anchor |

  Zet de tweede variabele **niet** zonder de eerste: een `tls-configuration-name` die naar een
  niet-bestaande configuratie wijst laat de client falen. Zijn beide leeg, dan geldt de
  JVM-default trust-store — het juiste gedrag zolang de outway via een publiek vertrouwde
  ingress bereikt wordt. Een mislukt anchor herken je aan een TLS-handshake-fout richting het
  outway-adres, niet aan een FSC-foutcode: de outway komt er dan niet eens aan te pas.

  **Het anchor geldt alleen voor magazijnen die door de outway lopen** — dat wil zeggen: met een
  `grantHash` in de configuratie. Een magazijn zonder grant-hash wordt rechtstreeks aangeroepen,
  presenteert een publiek certificaat en houdt de JVM-default trust-store. Dat onderscheid zit in
  de code en hoeft dus niet per omgeving geregeld te worden; een named TLS-configuratie vervángt
  de default trust-store namelijk en vult die niet aan.

  **Bij elke boot staat in het log welke modus geldt**, met de gevonden configuratienamen erbij.
  Dat is de plek om te kijken als de handshake faalt: een verkeerd gespelde variabele levert een
  volledig geldige, maar ongebruikte TLS-configuratie op, en die zie je hier terug naast de naam
  die de applicatie zoekt.

  | Variabele | Waarde | Effect |
  |-----------|--------|--------|
  | `FBS_OUTWAY_UNSAFE_ALLOW_UNVERIFIED_TLS` | `false` (default) | Weigert bij boot een `outway`-configuratie met `trust-all` of hostnaam-verificatie `NONE`. Op `true` mag het, en logt elke boot `OUTWAY_TLS_UNVERIFIED` voor alert-routing. |
