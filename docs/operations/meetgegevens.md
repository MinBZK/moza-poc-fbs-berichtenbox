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
- Op de applicatiepoort geeft `/q/metrics` een `404`. Er gaat geen route, Service-poort of
  ZAD-ingress naar de beheerpoort, dus van buiten is hij niet te bereiken.
- `/q/health/*` en `/openapi.json` blijven op de applicatiepoort. De probes van ZAD, Kubernetes
  en het statusdashboard vragen ze daar op.
- Overschrijven kan met `QUARKUS_MANAGEMENT_PORT`. Of de beheerpoort er is, ligt bij de build vast
  (`quarkus.management.enabled`); een omgevingsvariabele verandert dat niet. Bouw nooit zonder:
  dan staat `/q/metrics` op de applicatiepoort, en op ZAD is `/q` via het publieke adres
  bereikbaar (het statusdashboard leest daar `/q/health/ready`).
- In de chart (`charts/fbs-dienst`) laat de NetworkPolicy alleen de applicatiepoort toe. Een
  scraper binnen het cluster heeft een eigen regel nodig; dat hoort bij #1473.

## Wie mag lezen

De beheerpoort eist een bearer-token: `Authorization: Bearer <token>`, met het token uit
`METRICS_AUTH_TOKEN` (`fbs.beheerpoort.token`) of uit `BEHEERPOORT_EXTRA_TOKEN`
(`fbs.beheerpoort.extra-token`). Het eerste levert het platform; het tweede is voor een eigen
Prometheus, want het token van het platform is geheim, ook voor het project. Elk van de twee geeft
toegang. Het eigen token is minstens 32 tekens (`openssl rand -hex 32`); korter geldt het buiten
dev/test niet, en logt de start `BEHEERPOORT_TOKEN_TE_KORT`. De log noemt bij de eerste geslaagde
scrape na de start of na een weigering welk token het was, nooit de waarde. Zonder geldig token antwoordt hij met een kale
`401` en `WWW-Authenticate: Bearer`, op elk pad van de poort, ook op een pad dat er niet is.

- **Zonder token geconfigureerd** is de poort alleen in de profielen `dev` en `test` open. In elk
  ander profiel weigert hij dan alles, en logt de dienst bij de start `BEHEERPOORT_ZONDER_TOKEN`.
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
| `fbs_publicatie_aflevering_seconds_*` | magazijn | `doel`, `uitkomst`, `status` | Elke poging om een CloudEvent bij de aanmeldservice of notificatieservice af te leveren. `doel` is de key uit `magazijn.publicatie.downstreams`, of `_onbekend` voor een doel dat niet (meer) geconfigureerd is. `uitkomst`: `geslaagd`, `http_fout`, `timeout`, `netwerkfout`, `configuratiefout`, `serialisatiefout`, `opbouwfout`. `status`: de statusklasse (`2xx`, `4xx`, `5xx`) of `geen`. |
| `fbs_aanmelding_total` | uitvraag | `afzender`, `uitkomst` | Elke aanmelding van een nieuw bericht (`POST /aanmeldingen`), één keer. `afzender`: de OIN uit het magazijnregister, of `onbekend` als de afzender daar niet in staat of niet te lezen was. `uitkomst`: `geaccepteerd`, `geweigerd` (4xx), `mislukt` (5xx, het magazijn biedt opnieuw aan), `afgebroken` (het magazijn wachtte het antwoord niet af). Vanaf de start op 0. |
| `fbs_aanmelding_geaccepteerd_total` | uitvraag | `verwerking` | Wat er met de geaccepteerde aanmeldingen gebeurde: `bijgeschreven`, `geen_lijst` (de ontvanger heeft geen opgehaalde lijst; het normale geval) of `dubbel`. Bewust zonder afzender: een magazijn weet aan wie het wanneer aanmeldde, en zou bij weinig verkeer zien of die ontvanger ingelogd is. Dubbel wordt alleen herkend na `bijgeschreven`: zonder lijst telt een herhaling weer als `geen_lijst`. |
| `fbs_aanmelding_geweigerd_total` | uitvraag | `reden` | De geweigerde aanmeldingen per reden: `onleesbaar`, `te_groot`, `ongeldige_envelop`, `ongeldige_gegevens`, `onbekende_afzender` (staat niet in ons magazijnregister). Zonder afzender, zodat het aantal reeksen per magazijn klein blijft. |
| `fbs_aanmelding_doorgezet_total` | uitvraag | — | Aangemelde berichten die naar een open berichtenbox gingen. Telt per open venster, op de pod waar dat openstaat: het aantal kan dus hoger zijn dan het aantal aanmeldingen. |
| `fbs_stelseldocument_geldig_tot_seconds`, `fbs_stelseldocument_uitgegeven_op_seconds` | stelselregister | — | Einde van de geldigheid en moment van uitgifte van het geldende stelseldocument, in seconden sinds 1970; `0` als er geen geldend exemplaar is. |
| `fbs_stelseldocument_organisaties` | stelselregister | — | Organisaties in het geldende document; `0` als er geen geldend exemplaar is. |
| `fbs_stelseldocument_sleutel_geldig_tot_seconds` | stelselregister | `herkomst` (`keystore`, `wegwerp`) | Het vroegste einde van de certificaatketen van de ondertekensleutel. Een melding hoort te volgen ruim vóór dit moment; de dienst waarschuwt in de log vanaf 30 dagen, alleen bij een sleutel uit een keystore. |
| `fbs_magazijnregister_magazijnen` | stelselregister | — | Ingeschreven magazijnen in het register van de dienst. |
| `fbs_publicatie_achterstand` | magazijn | `status` (`te_publiceren`, `mislukt`), `doel` | Aanmeldingen in de outbox die niet gepubliceerd zijn. `te_publiceren` telt alleen aanmeldingen waarvan het publicatietijdstip voorbij is. `mislukt` is terminaal en blijft staan tot de retentie het bericht wist (de FK cascadeert), dus de waarde kan dalen; meld daarom op de counter `fbs_publicatie_mislukt_total` hieronder, niet op deze gauge. Elke pod telt dezelfde tabel: neem `max()` over de pods, niet `sum()`. |
| `fbs_publicatie_achterstand_oudste_seconds` | magazijn | `status` (alleen `te_publiceren`), `doel` | Hoe lang de oudste aanmelding al had mogen gaan, ook tijdens een retry; `0` = geen. Een stijgende waarde is het teken dat de publicatie stilstaat. |
| `fbs_publicatie_mislukt_total` | magazijn | `doel` | Aanmeldingen die definitief mislukt zijn: alle pogingen op, of een fout die geen retry krijgt. Vanaf de start op 0 per bestemming; meld op `increase(...[15m]) > 0`. |
| `fbs_publicatie_achterstand_gemeten_op_seconds` | magazijn | — | Laatste geslaagde telling (sinds 1970). De telling draait elke `magazijn.publicatie.achterstand.interval` (60s); loopt deze waarde achter, dan zijn de twee hierboven verouderd. |
| `fbs_retentie_laatste_ronde_seconds`, `fbs_retentie_laatste_geslaagde_ronde_seconds` | magazijn | — | Einde van de laatste ronde van het definitief wissen, en van de laatste ronde zonder fouten (sinds 1970; `0` = nog geen sinds de start). Per pod: neem `max()` over de pods. De ronde draait volgens `retentie.hard-delete.cron`; een geslaagde ronde die meer dan twee periodes oud is, betekent dat het wissen stilstaat of steeds faalt. Na een herstart staan beide op `0` tot de eerste ronde: een melding op het uitblijven van de ronde neemt daarom het maximum over enkele dagen (`max_over_time`), zoals `MagazijnWisrondeBlijftUit`; een melding op "het wissen staat stil" hoort op `fbs_retentie_achterstand_oudste_seconds`. Een ronde die de grens van 100.000 haalt, telt als geslaagd: let dan op `fbs_retentie_wachtend`. |
| `fbs_retentie_verwijderd_total` | magazijn | — | Definitief gewiste berichten. |
| `fbs_retentie_fouten_total` | magazijn | `soort` (`wissen`, `logboek`, `ronde`) | `wissen`: een bericht dat niet te wissen was; `logboek`: gewist, maar de registratie in het logboek mislukte; `ronde`: de hele ronde brak af. |
| `fbs_retentie_wachtend` | magazijn | — | Berichten die na de laatste ronde nog aan beide bewaardrempels voldeden. Hoort na een ronde 0 te zijn, tenzij een bericht niet te wissen was of de ronde de grens van 100.000 haalde; blijft het over meerdere rondes boven 0, dan loopt het wissen achter. Draaien twee pods tegelijk een ronde, dan kan één pod rijen tellen die de ander nog wist: neem `min()` over de pods. |
| `fbs_retentie_achterstand_oudste_seconds` | magazijn | — | Hoe lang het oudste bericht dat aan beide bewaardrempels voldoet al gewist had moeten zijn; `0` = geen. Gemeten bij de start van de dienst en na elke ronde, uit de database: anders dan de tijdstippen hierboven begint deze na een herstart niet op 0. Het signaal voor "het wissen staat stil": ouder dan twee cron-periodes, ongeacht hoe vaak de pods herstarten. Neem `min()` over de pods, om dezelfde reden als bij `wachtend`. |
| `fbs_ophaalronde_seconds_*` | uitvraag | `uitkomst` | Ophaalrondes en hun duur, van het verzoek tot het slotevent. `volledig` (elk magazijn leverde zijn berichten; een afgekapte lijst telt hier mee), `gedeeltelijk`, `mislukt` (geen enkel, of gestrand op de Profiel-service, de configuratie of de opslag), `afgebroken` (uitgelogd tijdens de ronde). Een 409 omdat er al een ronde loopt, telt niet. |
| `fbs_magazijn_bevraging_total` | uitvraag | `magazijn` (OIN), `uitkomst` | Bevragingen in ophaalrondes: `geslaagd`, `timeout`, `foutantwoord` (3xx, 4xx, 5xx of een onbruikbare body), `onbereikbaar` (geen verbinding), `interne_fout`, en niet bevraagd: `overgeslagen` (circuit breaker) en `geen_plek` (het maximum aantal gelijktijdige bevragingen bleef bereikt, of een eigen fout brak de bevraging af; zie de log). Een los bericht, een bijlage en beheer tellen niet mee. |
| `fbs_magazijn_bevraging_duur_seconds_*` | uitvraag | `magazijn` | Duur van een bevraging die het magazijn echt aanriep, met alle pagina's. |
| `fbs_magazijn_circuit` | uitvraag | `magazijn` | `0` normaal, `1` op proef, `2` overgeslagen. Per pod: neem `max()`, want een pod die het magazijn niet bevroeg staat op `0`. Zonder verkeer blijft een hersteld magazijn op `1` staan tot de volgende bevraging. |
| `fbs_magazijn_bevraging_wachtend` | uitvraag | `grens` (`ronde`, `totaal`) | Bevragingen die nu wachten: op hun beurt binnen de eigen ronde (`max-parallel-per-ronde`), of op een permit omdat alle rondes samen op `max-concurrent` zitten. |
| `fbs_magazijn_bevraging_wachttijd_seconds_*` | uitvraag | `grens` | Hoe lang bevragingen wachtten, alleen die moesten wachten. Het aantal vangt ook de pieken tussen twee scrapes. |
| `fbs_berichten_opgehaald_total` | uitvraag | `magazijn` (OIN) | Bruikbare berichten die een magazijn in ophaalrondes leverde; ongeldige en afgekapte tellen niet mee. Elke ronde haalt de lijst opnieuw op, dus een bericht telt in elke ronde weer mee. Eén magazijn per organisatie, dus dit is ook het aantal per afzender. |
| `fbs_handeling_seconds_*` | uitvraag | `handeling`, `uitkomst` | Wat ondernemers met een bericht doen, met de duur van het verzoek. `handeling`: `bericht_openen`, `bijlage_downloaden`, `status_wijzigen`, `bericht_verplaatsen` (ook als het verzoek tegelijk de status wijzigt), `bericht_verwijderen`. `uitkomst`: `geslaagd`, `geweigerd` (4xx), `mislukt` (5xx, of een bijlage die halverwege afbrak), `afgebroken` (de afnemer wachtte het antwoord niet af of las een bijlage te lang niet, of de overdracht werd onderbroken). Een wijziging die geweigerd wordt voordat de resource haar verwerkt (geen geldige sessie, of een onleesbare of ongeldige body), telt als `status_wijzigen`, ook als ze een map noemde. Bij een bijlage vanaf 1 MiB loopt de duur tot de laatste byte. |
| `fbs_magazijn_doorsturen_total` | uitvraag | `magazijn` (OIN), `uitkomst` | Handelingen die de uitvraag naar een magazijn doorstuurde: `geslaagd`, `geweigerd` (4xx), `timeout`, `foutantwoord` (3xx, 5xx, of een onleesbare of lege inhoud), `onbereikbaar` (geen verbinding, of die viel weg tijdens het antwoord), `interne_fout`. Ophaalrondes tellen niet mee. |
| `fbs_magazijn_doorsturen_duur_seconds_*` | uitvraag | `magazijn` | Hoe lang het magazijn erover deed, ook bij een fout. Bij een bijlage tot de eerste MiB binnen is: de rest gaat zo snel als de afnemer leest. |
| `fbs_ontvangers_met_sessie` | uitvraag | — | Ontvangers met minstens één lopende sessie. Twee apparaten van dezelfde ontvanger tellen één keer. Wie niet opgeruimd kan worden (`sessie_veger_faalt`), telt ten onrechte mee. Komt uit Redis, dus elke pod meldt hetzelfde totaal: neem `max()`, niet `sum()`. |
| `fbs_berichtenbox_open` | uitvraag | — | Open berichtenboxen (`_volgen`) op deze pod. Telt per venster; neem `sum()` over de pods. |
| `fbs_lijst_opgevraagd_total` | uitvraag | `uitkomst` | Opgevraagde berichtenlijsten, alleen de eerste pagina en geen zoekopdrachten: `geleverd` (stond klaar, ook vlak na een ophaalronde), `niet_opgehaald` (409: er moet eerst een ophaalronde komen), `ophalen_bezig` (409: die loopt nog), `ophalen_mislukt` (de ophaalronde mislukte), `storing` (de tijdelijke opslag antwoordde niet of onleesbaar, of er ging iets onverwachts mis). Wie na het inloggen eerst moet ophalen, telt dus één keer als `niet_opgehaald` en daarna als `geleverd`; vergelijk met `fbs_ophaalronde_seconds_count`. Ligt Redis eruit, dan strandt een verzoek al op de sessiecontrole en telt het hier niet: kijk dan naar `fbs_opslag_bereikbaar`. |
| `fbs_opslag_bereikbaar` | uitvraag | — | `1` als deze pod de tijdelijke opslag (Redis) bereikt, `0` als die niet binnen vijf seconden bruikbaar antwoordt. Een volle Redis antwoordt nog en telt als bereikbaar. Elke 15 seconden gemeten; `NaN` vóór de eerste meting. |
| `fbs_opslag_geheugen_bytes`, `fbs_opslag_geheugen_maximum_bytes` | uitvraag | — | Gebruikt geheugen en `maxmemory` van Redis. Het maximum is `NaN` als er geen is ingesteld. Beide zijn `NaN` zolang de opslag onbereikbaar is, of als het Redis-account `INFO` niet mag gebruiken. |
| `fbs_logboek_geweigerd_total` | magazijn, uitvraag | — | Verzoeken die een 500 kregen omdat het logboek de verwerking niet kon vastleggen (fail-closed), terwijl er niets is gebeurd: een lezend verzoek, of een aanlevering (die schrijft het logboek vóór de opslag). Zo is een logboekstoring te onderscheiden van een storing elders. Een wijzigend verzoek waarvan de wijziging al was doorgevoerd, telt hier niet maar als `LDV_ZONDER_LOGREGEL` hieronder. Alleen HTTP-verzoeken; een publicatie die om die reden niet doorgaat, blijft in de outbox staan (`fbs_publicatie_achterstand`). |
| `fbs_logboek_waarschuwing_total` | magazijn, uitvraag | `code` | Eén per alertregel: het logboek geeft een verwerking mogelijk onjuist weer, of gegevens verdwijnen zonder logregel. Codes: `LDV_UITKOMST_ONTBREEKT`, `LDV_ZONDER_LOGREGEL` (een wijziging doorgevoerd terwijl het logboek faalde), `LDV_OPSLAG_ONZEKER` en `LDV_WISSEN_ONTBREEKT` (magazijn: een definitief gewist bericht zonder logregel), `LDV_OPRUIMEN_ONTBREEKT`, `sessie_veger_faalt` en `opruimen_na_schrijven` (uitvraag: de Redis-TTL wist straks zonder logregel). Wat te doen staat per token in de operator-handleiding van de dienst. |

Een TLS-handshake die faalt, telt als `uitkomst="configuratiefout"`, net als een ontbrekende of
ongeldige configuratie. Een aparte teller per oorzaak volgt met #1488. Een CloudEvent dat niet op
te bouwen is, bereikt `DownstreamClient` niet en telt hier dus niet mee; ook dat hoort bij #1488.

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
- **`afzender` op de aanmeldingen.** Vier reeksen per ingeschreven magazijn, plus vier voor `onbekend`.
  Een OIN is openbaar, maar ook dit aantal groeit met het register. Kiest #1472 anders, dan vervalt
  het label.
- **Aanmeldingen bij heel weinig verkeer.** Ook zonder afzender stijgen `bijgeschreven` en
  `fbs_aanmelding_doorgezet_total` alleen als iemand ingelogd is. Alleen als er in het hele stelsel
  bijna niets gebeurt, is dat aan één aanmelding te koppelen. Of dat mag, beslist #1472.
- **`magazijn` bij de uitvraag.** Elf reeksen per ingeschreven magazijn en per pod. Bij honderden
  magazijnen (de simulator) loopt dat in de duizenden; of dat mag, beslist #1472. Bij weinig verkeer
  laten de reeksen samen zien welke magazijnen in één ronde bevraagd zijn: geef een magazijn daarom
  geen inzage in die van een ander.
- **`magazijn` op de berichtenstroom.** Tien reeksen per ingeschreven magazijn en per pod. Een OIN is
  openbaar, maar het aantal groeit met het register; of dat mag, beslist #1472. Bij weinig verkeer is te
  zien bij welke magazijnen iemand tegelijk iets ophaalde: geef een magazijn daarom geen inzage in de
  reeksen van een ander.
- **Sessies en open berichtenboxen bij heel weinig verkeer.** Alleen totalen, zonder ontvanger. Is er maar
  één ondernemer ingelogd, dan is aan het verloop wel te zien wanneer. Of dat mag, beslist #1472.
- **Waar te kijken.** Op ZAD komt het transport uit de dienst `metrics-scraper` (zie "Op ZAD"). Of
  wij bij de Grafana van ODC-Noord kunnen, of dashboards en alertregels kunnen aanleveren, is
  een vraag aan het ZAD-team; dat beslist de rest van #1473.
