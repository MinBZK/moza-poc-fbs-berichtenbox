# Meetgegevens van de stelseldiensten

De berichtenuitvraag, het berichtenmagazijn en het stelselregister leveren meetgegevens in
Prometheus-formaat (Micrometer). Dit bestand beschrijft waar ze staan, wat erin zit en wat nog
openligt. Waar ze op ZAD heen gaan, staat onder "Op ZAD"; welke labels mogen beslist #1472.

## Waar

| Dienst | Applicatiepoort | Beheerpoort | Meetgegevens |
|---|---|---|---|
| berichtenuitvraag | 8086 | 28086 | `http://<pod>:28086/q/metrics` |
| berichtenmagazijn | 8090 (magazijn-b lokaal 8091) | 28090 (28091) | `http://<pod>:28090/q/metrics` |
| stelselregister | 8094 | 28094 | `http://<pod>:28094/q/metrics` |

- De beheerpoort is de applicatiepoort met een `2` ervoor (`quarkus.management.port=2${quarkus.http.port}`).
  Wie `QUARKUS_HTTP_PORT` zet, verschuift de beheerpoort mee. Zo botsen twee instanties in één
  netwerk-namespace (podman-hostnet) niet. De `1` ervoor is al bezet door Toxiproxy. Dit werkt
  voor een applicatiepoort van 1000 tot en met 9999; daarbuiten zet je `QUARKUS_MANAGEMENT_PORT`.
- De beheerpoort luistert op dezelfde interface als de applicatiepoort
  (`quarkus.management.host=${quarkus.http.host}`). Zonder die regel blijft hij in prod op
  `0.0.0.0`, ook waar `QUARKUS_HTTP_HOST` de applicatie op `127.0.0.1` zet.
- Op de applicatiepoort geeft `/q/metrics` een `404`. Er gaat geen route of ZAD-ingress naar de
  beheerpoort, dus van buiten is hij niet te bereiken.
- `/q/health/*` en `/openapi.json` blijven op de applicatiepoort. De probes van ZAD, Kubernetes
  en het statusdashboard vragen ze daar op.
- Overschrijven kan met `QUARKUS_MANAGEMENT_PORT`. Of de beheerpoort er is, ligt bij de build vast
  (`quarkus.management.enabled`); een omgevingsvariabele verandert dat niet. Bouw nooit zonder:
  dan staat `/q/metrics` op de applicatiepoort, en op ZAD is `/q` via het publieke adres
  bereikbaar (het statusdashboard leest daar `/q/health/ready`).
- In de chart (`charts/fbs-dienst`) staat de beheerpoort standaard dicht. Met `beheerpoort.enabled=true`
  staat hij op de Service, en laat de NetworkPolicy pods met het label
  `beheer.fbs.minbzk.nl/<fullname>: "true"` binnen; een scraper in een andere namespace vraagt een
  regel in `networkPolicy.extraIngress`. Een voorbeeld staat in de
  [operatorhandleiding](../operator-handleiding.md#het-magazijnportaal-installeren).

## Wie mag lezen

De beheerpoort eist een bearer-token: `Authorization: Bearer <token>`, met het token uit
`METRICS_AUTH_TOKEN` (`fbs.beheerpoort.token`) of uit `BEHEERPOORT_EXTRA_TOKEN`
(`fbs.beheerpoort.extra-token`). Het eerste levert het platform; het tweede is voor een eigen
Prometheus, want het token van het platform is geheim, ook voor het project. Elk van de twee geeft
toegang. Het eigen token is minstens 32 tekens (`openssl rand -hex 32`); korter geldt het buiten
dev/test niet, en logt de start `BEHEERPOORT_TOKEN_TE_KORT`. De log noemt bij de eerste geslaagde
scrape na de start of na een weigering welk token het was, nooit de waarde. Zonder geldig token antwoordt hij met een kale
`401` en `WWW-Authenticate: Bearer`, op elk pad van de poort, ook op een pad dat er niet is.

- **Zonder token geconfigureerd** zijn de meetgegevens alleen in de profielen `dev` en `test` open. In elk
  ander profiel zijn ze dan dicht, en logt de dienst bij de start `BEHEERPOORT_ZONDER_TOKEN`.
  Een vergeten geheim levert zo geen open endpoint op. Witruimte om het token telt niet mee (een
  geheim dat met `echo` zonder `-n` is gemaakt), en een token van alleen witruimte geldt als geen
  token.
- **Met token** geldt de eis in elk profiel, ook lokaal.
- **Geweigerde verzoeken** logt de dienst als `BEHEERPOORT_GEWEIGERD`, hooguit één regel per tien
  minuten, met het aantal sinds de vorige regel en het adres van het laatste verzoek (een pod-adres:
  de scraper zelf of een buur). Weigeringen binnen tien minuten na een regel tellen mee in de
  volgende; die komt pas bij de eerste weigering na die tien minuten. Een reeks die daarvoor ophoudt,
  blijft tot dan onzichtbaar.
- **Een verzoek mét geldig token** logt hij op INFO ("verzoek met een geldig token ontvangen"): het
  eerste sinds de start, en het eerste na een gemelde weigering. Dat is van buiten het bewijs dat de
  scraper binnenkomt, ook na het herstel van een verkeerd token.

De tokens gelden alleen op `/q/metrics`. De beheerportaal-API op dezelfde poort heeft een eigen token
([beheerportaal-api.md](../beheerportaal-api.md)), en op elk ander pad geldt er geen.

De regel staat in `fbs-common` (`BeheerpoortToegang`), de bedrading per dienst
(`BeheerpoortBeveiliging`). De meetwaarden bevatten geen persoonsgegevens, maar wel de
bedrijfsvoering: welke magazijnen er zijn, wat er wacht, waar het logboek faalt. Het pod-adres is
binnen het cluster bereikbaar voor alles wat het netwerkbeleid doorlaat; dat hoort niet bij elke buur.

## Op ZAD

De ZAD-dienst `metrics-scraper` (`zadctl service describe metrics-scraper`) zet
`prometheus.io/scrape|port|path` op de pod. De Prometheus van
het cluster leest daarna `http://<pod-ip>:<poort><pad>` en stuurt het token mee dat het platform de
dienst ook als `METRICS_AUTH_TOKEN` geeft. Die Prometheus is gedeeld en alleen het platformteam kijkt
erin; ZAD heeft (nog) geen Grafana, dashboards of meldingen per project, en bewaart zeven dagen.
Om zelf te kijken draait er een eigen Prometheus met Grafana in een eigen project; die gebruikt
`BEHEERPOORT_EXTRA_TOKEN`.

- De koppeling en de poort hangen aan het component in het projectbestand, niet aan een deployment.
  `test` en elke preview renderen dus dezelfde annotaties, ook al neemt een preview alleen
  `{reference, image}` over.
- `.github/scripts/meetgegevens-scraper.sh` is de bron: de tabel daarin noemt per project het
  component, de beheerpoort en `/q/metrics`. Een beheerder richt het in met `plan` en `apply`
  (persoonlijk projecttoken); `deploy.yml` draait bij elke run die uitrolt `controle`, naast de
  uitrol, en waarschuwt bij een afwijking zonder de uitrol tegen te houden. Of de koppeling ook is
  uitgerold, toetst hij niet: OM telt opgeslagen wijzigingen als wachtend tot het hele project wordt
  ververst, ook nadat een deploy ze uitrolde, dus dat oordeel zou bij bijna elke run afgaan.
- Zonder poort scrapet de dienst de applicatiepoort, en daar geeft `/q/metrics` een `404`.

## Wat

Standaard uit Quarkus:

- `http_server_requests_seconds_*` per `method`, `uri`, `status` en `outcome`. `uri` is het
  endpoint-template zonder het root-pad `/api/v1`: `GET /api/v1/berichten/<id>` telt als
  `uri="/berichten/{berichtId}"`. Een antwoord zonder template telt onder een vaste waarde, zodat
  een aanroeper met willekeurige paden geen reeksen kan aanmaken: een `404` als `uri="NOT_FOUND"`,
  andere `4xx` en `5xx` (zoals een `405`) als `uri="UNKNOWN"` (`suppress4xx-errors`), en elk
  `OPTIONS`-verzoek, ook een CORS-preflight, als `uri="OPTIONS"` (`Meetfilters`, per dienst).
  `/q/*` telt niet mee.
- `http_client_requests_seconds_*` voor de REST-clients, per `clientName`, `address`, `method`,
  `uri` (template) en `status`. De Profiel-service heet `profiel-service`; de magazijnclients
  bouwen hun client zelf en heten `none`, ze zijn te herkennen aan `address`.
- `agroal_*` (magazijn): connections in gebruik, wachtend, het maximum, wachttijd.
- `redis_*` (uitvraag): commando's en de pool van de tijdelijke opslag.
- `jvm_*`, `process_*`, `system_*`: geheugen, threads, GC, CPU.
- `ft_*`: de circuit breakers, retries en time-outs van SmallRye Fault Tolerance, per methode.

Eigen meetwaarden:

| Meetwaarde | Dienst | Labels | Betekenis |
|---|---|---|---|
| `fbs_publicatie_aflevering_seconds_*` | magazijn | `doel`, `uitkomst`, `status` | Elke poging om een CloudEvent bij de aanmeldservice of notificatieservice af te leveren. `doel` is de key uit `magazijn.publicatie.downstreams`, of `_onbekend` voor een doel dat niet (meer) geconfigureerd is. `uitkomst`: `geslaagd`, `http_fout`, `timeout`, `netwerkfout`, `tls_fout`, `configuratiefout`, `serialisatiefout`, `opbouwfout`. Een verbinding die tijdens de TLS-handshake wegvalt, is een `netwerkfout`. `status`: de statusklasse (`2xx`, `4xx`, `5xx`) of `geen`. |
| `fbs_stelseldocument_geldig_tot_seconds`, `fbs_stelseldocument_uitgegeven_op_seconds` | stelselregister | — | Einde van de geldigheid en moment van uitgifte van het geldende stelseldocument, in seconden sinds 1970; `0` als er geen geldend exemplaar is. |
| `fbs_stelseldocument_organisaties` | stelselregister | — | Organisaties in het geldende document; `0` als er geen geldend exemplaar is. |
| `fbs_stelseldocument_sleutel_geldig_tot_seconds` | stelselregister | `herkomst` (`keystore`, `wegwerp`) | Het vroegste einde van de certificaatketen van de ondertekensleutel. Een melding hoort te volgen ruim vóór dit moment; de dienst waarschuwt in de log vanaf 30 dagen, alleen bij een sleutel uit een keystore. |
| `fbs_magazijnregister_magazijnen` | stelselregister | — | Ingeschreven magazijnen in het register van de dienst. |
| `fbs_publicatie_achterstand` | magazijn | `status` (`te_publiceren`, `mislukt`), `doel` | Aanmeldingen in de outbox die niet gepubliceerd zijn. `te_publiceren` telt alleen aanmeldingen waarvan het publicatietijdstip voorbij is. `mislukt` is terminaal en blijft staan tot iemand de aanmelding opnieuw aanbiedt, of het bericht verwijderd wordt; meld op `> 0`. Gebruik geen `increase()`: de waarde kan dalen. Elke pod telt dezelfde tabel: neem `max()` over de pods, niet `sum()`. |
| `fbs_publicatie_achterstand_oudste_seconds` | magazijn | `status` (alleen `te_publiceren`), `doel` | Hoe lang de oudste aanmelding al had mogen gaan, ook tijdens een retry; na opnieuw aanbieden vanaf de nieuwe beurt, tot die mislukt; `0` = geen. Een stijgende waarde is het teken dat de publicatie stilstaat. |
| `fbs_publicatie_mislukt_total` | magazijn | `doel`, `oorzaak` | Aanmeldingen die definitief mislukt zijn: alle pogingen op, of een fout die geen retry krijgt. `oorzaak` is die van de laatste poging: de mislukte waarden van `uitkomst` hierboven, `bericht_ontbreekt` (verwijderd vóór het afleveren), of `onleesbaar` (de opgeslagen gegevens voldoen niet aan de eisen; er is geen poging gedaan). Vanaf de start op 0 per bestemming en oorzaak; voor het verloop en de oorzaak, zoals een certificaatfout. |
| `fbs_publicatie_opnieuw_gepland_total` | magazijn | `doel`, `oorzaak` | Mislukte pogingen waarna het magazijn de aanmelding opnieuw aanbiedt. Zelfde labels, ook vanaf de start op 0. |
| `fbs_publicatie_opschonen_fouten_total` | magazijn | — | Rondes van `PublicatieDeliveriesOpschoner` die mislukten; de outbox groeit tot een ronde slaagt. |
| `fbs_publicatie_opschonen_laatste_ronde_seconds`, `fbs_publicatie_opschonen_laatste_geslaagde_ronde_seconds` | magazijn | — | Einde van de laatste ronde van het opschonen, en van de laatste geslaagde (sinds 1970; `0` = nog geen sinds de start). Zijn ze ongelijk, dan mislukte de laatste ronde. Per pod: neem `max()` over de pods. |
| `fbs_publicatie_achterstand_gemeten_op_seconds` | magazijn | — | Laatste geslaagde telling (sinds 1970). De telling draait elke `magazijn.publicatie.achterstand.interval` (60s); loopt deze waarde achter, dan zijn de twee hierboven verouderd. |
| `fbs_database_bereikbaar` | magazijn | — | `1` als de laatste meting van deze pod de database bereikte. Zo niet, dan heeft `fbs_database_connections` geen waarde en blijft de rest hieronder op zijn vorige stand staan. De meting draait elke `magazijn.database.meting.interval` (60s). Neem `min()` over de pods. |
| `fbs_database_meting_leeftijd_seconds` | magazijn | — | Hoe lang geleden de laatste meting van deze pod klaar was, geslaagd of niet; telt vanaf de start van de pod. Loopt hij op, dan hangt de meting of draait ze niet, en zegt `fbs_database_bereikbaar` niets. Neem `max()` over de pods. |
| `fbs_database_connections`, `fbs_database_connections_maximum` | magazijn | `grens` (`rol`, `server`) | Open verbindingen volgens de database zelf, en hoeveel er mogen. `rol`: alles wat met dezelfde databaserol inlogt; op ZAD zijn dat ook het andere magazijn, het logboek, het bedieningspaneel en de simulator. `server`: alle rollen samen, zonder de plaatsen die voor de beheerder gereserveerd zijn. Heeft de rol geen eigen limiet, dan is het maximum dat van de server. Neem `max()` over de pods. |
| `fbs_database_pool_maximum` | magazijn | `datasource` | Verbindingen die de pool van deze pod mag openen; deel `agroal_active_count` hierop. |
| `fbs_database_omvang_bytes` | magazijn | `tabel` | Schijfruimte per tabel in het schema van dit magazijn, met indexen en grote velden; een tabel buiten de vaste lijst telt onder `overig`. Staat een tabel op slot, dan blijft de vorige stand staan. Het logboek telt alleen mee als het in hetzelfde schema staat. |
| `fbs_database_rijen` | magazijn | `tabel` (`berichten`, `bijlagen`) | Aantal rijen, geschat door PostgreSQL: de hoogste van de lopende telling en de laatste analyse, omdat de telling na een crash op 0 begint. Na een grote wisronde loopt het aantal dus even achter. Verwijderde berichten tellen mee tot ze definitief gewist zijn. |
| `fbs_database_bewerking_seconds_*` | magazijn | `herkomst` (`verzoek`, `achtergrond`) | Hoe lang een bewerking een verbinding vasthield, van de eerste query tot en met de commit. Bij `achtergrond` telt de tijd mee die de publicatie op haar bestemming wacht. De eigen verbinding van het logboek valt hierbuiten. |
| `fbs_afhankelijkheid_aanroep_seconds_*` | magazijn, uitvraag | `afhankelijkheid`, `kant`, `oorzaak` | Elke aanroep van een andere dienst: bij `profielservice` met alle pogingen van de client, bij het magazijn telt voor `notificatie` en `aanmeld` elke afleverpoging apart. `afhankelijkheid`: `profielservice`, en bij het magazijn ook elke key uit `magazijn.publicatie.downstreams` (`notificatie`, `aanmeld`). `kant` zegt wie het moet oplossen. `geen`: geslaagd, ook een ontvanger zonder profiel. Elk leesbaar JSON-object telt als geslaagd, ook als er geen voorkeuren in staan. `dienst`: `http_fout` (5xx, 408 of 429), `timeout`, `netwerkfout`, `fsc_fout` (de dienst of zijn inway is niet bereikbaar, de inway kent de dienst niet, of een plugin daar faalt) of `onleesbaar` (ook een leeg antwoord). `koppeling`: `http_fout` (een 3xx of een andere 4xx: adres, toegang of contract), `netwerkfout` (geen verbinding met de eigen outway), `tls_fout`, `fsc_fout` (elke andere foutcode van een inway of outway, zoals `UNKNOWN_GRANT_HASH_IN_HEADER`; een enkele, zoals `SERVER_ERROR`, kan ook van de overkant komen), `configuratiefout` of `onverwacht`. Een onvindbare hostnaam telt als `netwerkfout`. Vanaf de start op 0. |
| `fbs_aanlevering_total` | magazijn | `uitkomst` | Elke aanlevering, ook een die de resource niet bereikt. `opgeslagen`; afgekeurd: `technische_controle` (een bijlage met een ander `mimeType` dan `application/pdf`), `geen_toestemming`, `ongeldige_invoer` (de overige `4xx`, ook een inhoud boven 1 MiB) en `te_groot` (het verzoek boven `quarkus.http.limits.max-body-size`); en niet gelukt: `tijdelijk_geweigerd` (een circuit staat open), `toestemming_onbekend` (de Profiel-service gaf geen bruikbaar antwoord), `interne_fout` en `afgebroken` (de aanleveraar haakte af vóór het antwoord). Bij `interne_fout` kan het bericht toch opgeslagen zijn, zie `LDV_OPSLAG_ONZEKER`; bij `afgebroken` ook, want de verwerking loopt door. Vanaf de start op 0. Met de hand aanleveren in het magazijnportaal telt niet mee: die berichten staan onder *Handelingen* in het portaal. |
| `fbs_aanlevering_toestemmingscontrole_seconds_*` | magazijn | `uitkomst` (`toegestaan`, `geweigerd`, `mislukt`) | Duur van de toestemmingscontrole bij de Profiel-service, met alle pogingen van de client. De duur van de hele aanlevering staat in `http_server_requests_seconds_*` met `uri="/aanleveringen"`. |
| `fbs_autorisatie_besluit_total` | magazijn | `uitkomst` (`toegestaan`, `geweigerd`) | Ontvanger-checks bij het openen, wijzigen of verwijderen van een bericht of bijlage: is de vrager de ontvanger? De lijst telt niet mee: die filtert op de ontvanger en kan dus niets weigeren. Een onbekend bericht (`404`) ook niet. Vanaf de start op 0. |
| `fbs_retentie_laatste_ronde_seconds`, `fbs_retentie_laatste_geslaagde_ronde_seconds` | magazijn | — | Einde van de laatste ronde van het definitief wissen, en van de laatste ronde zonder fouten (sinds 1970; `0` = nog geen sinds de start). Per pod: neem `max()` over de pods. De ronde draait volgens `retentie.hard-delete.cron`; een geslaagde ronde die meer dan twee periodes oud is, betekent dat het wissen stilstaat of steeds faalt. Na een herstart staan beide op `0` tot de eerste ronde: een melding op het uitblijven van de ronde neemt daarom het maximum over enkele dagen (`max_over_time`), zoals `MagazijnWisrondeBlijftUit`; een melding op "het wissen staat stil" hoort op `fbs_retentie_achterstand_oudste_seconds`. Een ronde die de grens van 100.000 haalt, telt als geslaagd: let dan op `fbs_retentie_wachtend`. |
| `fbs_retentie_verwijderd_total` | magazijn | — | Definitief gewiste berichten. |
| `fbs_retentie_fouten_total` | magazijn | `soort` (`wissen`, `logboek`, `ronde`) | `wissen`: een bericht dat niet te wissen was; `logboek`: gewist, maar de registratie in het logboek mislukte; `ronde`: de hele ronde brak af. |
| `fbs_retentie_wachtend` | magazijn | — | Berichten die na de laatste ronde nog aan beide bewaardrempels voldeden. Hoort na een ronde 0 te zijn, tenzij een bericht niet te wissen was of de ronde de grens van 100.000 haalde; blijft het over meerdere rondes boven 0, dan loopt het wissen achter. Draaien twee pods tegelijk een ronde, dan kan één pod rijen tellen die de ander nog wist: neem `min()` over de pods. |
| `fbs_retentie_achterstand_oudste_seconds` | magazijn | — | Hoe lang het oudste bericht dat aan beide bewaardrempels voldoet al gewist had moeten zijn; `0` = geen. Gemeten bij de start van de dienst en na elke ronde, uit de database: anders dan de tijdstippen hierboven begint deze na een herstart niet op 0. Het signaal voor "het wissen staat stil": ouder dan twee cron-periodes, ongeacht hoe vaak de pods herstarten. Neem `min()` over de pods, om dezelfde reden als bij `wachtend`. |
| `fbs_logboek_geweigerd_total` | magazijn, uitvraag | — | Verzoeken die een 500 kregen omdat het logboek de verwerking niet kon vastleggen (fail-closed), terwijl er niets is gebeurd: een lezend verzoek, een aanlevering (die schrijft het logboek vóór de opslag), of bij het magazijn een wijziging waarvoor het logboek al faalde voordat ze begon. Kwam alleen de bevestiging van het logboek te laat, dan kan de logregel er toch staan. Zo is een logboekstoring te onderscheiden van een storing elders. Een wijzigend verzoek waarvan de wijziging al was doorgevoerd, telt hier niet maar als `LDV_ZONDER_LOGREGEL` hieronder. Alleen HTTP-verzoeken; een publicatie die om die reden niet doorgaat, blijft in de outbox staan (`fbs_publicatie_achterstand`). |
| `fbs_logboek_waarschuwing_total` | magazijn, uitvraag | `code` | Eén per alertregel: het logboek geeft een verwerking mogelijk onjuist weer, of gegevens verdwijnen zonder logregel. Codes: `LDV_UITKOMST_ONTBREEKT`, `LDV_ZONDER_LOGREGEL` (een wijziging doorgevoerd terwijl het logboek faalde), `LDV_OPSLAG_ONZEKER` en `LDV_WISSEN_ONTBREEKT` (magazijn: een definitief gewist bericht zonder logregel), `LDV_OPRUIMEN_ONTBREEKT`, `sessie_veger_faalt` en `opruimen_na_schrijven` (uitvraag: de Redis-TTL wist straks zonder logregel). Wat te doen staat per token in de operator-handleiding van de dienst. |
| `fbs_logboek_afwijkingen_wachtend` | magazijn | — | Gevallen voor de *Werklijst logboek* die nog in het geheugen van deze pod staan. Het bewaren draait elke tien seconden, dus langer boven 0 betekent dat schrijven naar de database niet lukt. Per pod: neem `max()` of `sum()`. |

Een CloudEvent dat niet op te bouwen is, bereikt `DownstreamClient` niet. Het telt dus niet als
aflevering, maar wel in `fbs_publicatie_mislukt_total`, met `oorzaak="serialisatiefout"`. Loopt het
verkeer door de eigen outway, dan ziet het magazijn alleen het certificaat van die outway: een
certificaatfout verderop in de keten komt terug als `http_fout`.

## Wat het platform van de database bewaakt

Op ZAD draait de database op een server die projecten delen. De dienst `postgresql-database` belooft
daar een database met gebruiker en backups, en een limiet op het aantal verbindingen per rol
(`zadctl service describe postgresql-database`, geraadpleegd op 2026-12-22). Bewaking die een project
kan aflezen, noemt de beschrijving niet.

| Wat | Wie |
|---|---|
| De databaseserver, zijn opslag en de backups | Het platform |
| Bereikbaarheid vanuit het magazijn, verbindingen, omvang, duur van bewerkingen | Het magazijn, met de meetwaarden hierboven en de meldingen in `beheer/` |
| De limiet van de rol passend houden | Wij, zie [zad-gitops.md](zad-gitops.md#de-database-rol-van-een-deployment-de-connection-limit) |
| Backups terugzetten, vrije schijfruimte op de server | Niet te zien voor een project; vraag het bij het platformteam na |

Buiten ZAD verschilt de verdeling per organisatie. De meetwaarden en meldingen van het magazijn zelf
werken op elke PostgreSQL: ze lezen alleen systeemtabellen die elke rol mag lezen.

## Labels van de dienst

Elke reeks draagt `dienst` (`berichtenuitvraag`, `berichtenmagazijn`, `stelselregister`) en
`omgeving`, gezet door `Meetfilters` per dienst. Het magazijn zet daarnaast `magazijn`: zijn eigen
OIN (publiek, één waarde per pod). Zo werken de dashboards en alertregels in
[`beheer/`](../../beheer/README.md) met elke scrape-configuratie, tellen ze per omgeving en per
magazijn, en sluiten de regels previews uit.

- `omgeving` is `DEPLOYMENT_NAME` (op ZAD `test` of `pr-<n>`). Buiten ZAD zet je
  `FBS_MEETGEGEVENS_OMGEVING`; zonder een van beide is het `onbekend`, en in dev en test `lokaal`.
- `BeheerbestandenTest` per dienst toetst dat elke reeks ze draagt, en dat elke meetwaarde die een
  paneel of regel noemt, met de labels en letterlijke labelwaarden waarop gekozen wordt, bestaat.

## Wat er niet in mag

Geen ontvanger (BSN, RSIN), geen bericht-id, geen sessie-id, niets wat daarnaar terug te rekenen
is. Labels hebben alleen begrensde waarden. De tests (`BeheerpoortTest` per dienst en
`UitvraagKetenE2eTest`) toetsen dat een bericht-id en een BSN niet in de uitvoer staan.

## Open punten

- **`address` per magazijn.** De magazijnclients labelen elk magazijn met zijn host. Dat is geen
  persoonsgegeven, maar het aantal reeksen groeit met het aantal aangesloten magazijnen. Of dat
  mag, of het label naar één waarde moet, beslist #1472.
- **Waar te kijken.** Op ZAD komt het transport uit de dienst `metrics-scraper` (zie "Op ZAD"). Of
  wij bij de Grafana van ODC-Noord kunnen, of dashboards en alertregels kunnen aanleveren, is
  een vraag aan het ZAD-team; dat beslist de rest van #1473.
