# Beheer: dashboards en alertregels

Wat de berichtenketen als product meelevert om de diensten te bewaken. Een organisatie met een eigen
magazijn laadt deze bestanden op haar eigen voorziening. De lokale demo-stack laadt ze ook: Prometheus
en Grafana draaien daar mee, zie §9b van [`docs/demo-runbook.md`](../docs/demo-runbook.md).

| Pad | Wat |
|---|---|
| `dashboards/berichtenuitvraag.json` | Grafana-dashboard "Berichtenuitvraag" |
| `dashboards/berichtenmagazijn.json` | Grafana-dashboard "Berichtenmagazijn"; kies bij *Magazijn* welk magazijn je bekijkt (de OIN) |
| `dashboards/stelselregister.json` | Grafana-dashboard "Stelselregister" |
| `meldingen/<dienst>.yml` | Prometheus-alertregels per dienst (`rule_files`, of als Mimir/Grafana-regelgroep) |
| `meldingen/toetsen.yml` | De toetsen van die regels, voor `promtool test rules` |

Elk dashboard heeft verkeer, duur, fouten en beschikbaarheid, en daaronder de meetwaarden van het
domein: de publicatie en het wissen in het magazijn, de aanroepen van de magazijnen in de uitvraag,
de geldigheid van het stelseldocument en de sleutel in het stelselregister, en het logboek en
de bereikbaarheid van andere diensten in uitvraag en magazijn. Wat elke meetwaarde betekent: [`docs/operations/meetgegevens.md`](../docs/operations/meetgegevens.md).

## Aansluiten

- **De labels `dienst`, `omgeving` en `magazijn`** zet de dienst zelf op elke reeks (`Meetfilters`).
  Dashboards en regels kiezen daarop, niet op labels van de scrape. `omgeving` is
  `DEPLOYMENT_NAME` (op ZAD `test` of `pr-<n>`); buiten ZAD zet je `FBS_MEETGEGEVENS_OMGEVING`.
  `magazijn` is de OIN van het magazijn, alleen op de reeksen van het magazijn.
- **Beschikbaarheid** leest het dashboard uit `process_uptime_seconds`: het aantal instanties dat nu
  meetgegevens levert, 0 als er geen enkele is. De regels melden op het ontbreken van meetgegevens:
  van de hele dienst (`absent`), van één omgeving of één magazijn dat de afgelopen zeven dagen wel
  leverde (`…Verdwenen`), en op een pod die steeds herstart (`…HerstartSteeds`). Een `…Verdwenen`
  die na zeven dagen vanzelf oplost, is geen herstel; een bewust opgeheven magazijn of omgeving, of
  een gewijzigde OIN, krijgt die zeven dagen een silence.
- **De scraper moet de beheerpoort bereiken**: de applicatiepoort met een `2` ervoor, pad
  `/q/metrics`. Eist de dienst daar een token, dan stuurt de scraper het mee.
- **Elke pod apart scrapen** (pod- of endpoints-discovery), met een eigen `instance`. Via één
  Service-adres wisselt elke scrape van pod: dan meldt `…HerstartSteeds` steeds, en kiezen de
  regels met `min`/`max` tussen de pods verkeerd.
- **Bewaar minstens zeven dagen** in de Prometheus (of ruler) die de regels evalueert.
  `MagazijnWisrondeBlijftUit` en `MagazijnOpschonenBlijftUit` kijken 36 uur terug en `…Verdwenen` zeven dagen; bij een kortere
  bewaartermijn vallen die twee stil en meldt de laatste korter, zonder foutmelding.
- **Een datasource** kies je bij het openen (variabele *Bron*); de dashboards noemen geen vaste uid.
  De variabele *Omgeving* staat standaard op `test`; bestaat die niet, dan kiest Grafana de eerste.
- **Geen percentielen.** De diensten publiceren geen histogrammen, dus de duur is een gemiddelde en
  een maximum per scrape-interval.

## Meldingen

Elke regel heeft een `severity` (`critical` of `warning`, de gangbare waarden waarop
routeringsregels meestal kiezen), een `summary`, een `description` die zegt wat de beheerder moet
doen, en een `runbook_url` naar de sectie "Meldingen" van de operator-handleiding van de dienst, of naar de sectie met de stappen als die er is.
Previews melden niet: elke selector heeft `omgeving!~"pr-.*"`. Elke regel behalve
`…LevertGeenMeetgegevens` telt per omgeving, en die van het magazijn ook per magazijn, zodat een
gezond magazijn een vastgelopen magazijn niet verbergt.

- **Uitgaande aanroepen tellen per `address`.** Staan alle magazijnen achter één FSC-outway, dan delen
  ze dat adres, en meldt `UitvraagMagazijnFaalt` pas als meer dan de helft van alle magazijnen erachter
  faalt. Een teller per magazijn (OIN) wacht op MinBZK/MijnOverheidZakelijk#1472.

- **Foutpercentage:** meer dan 5% 5xx over vijf minuten, vijf minuten lang. Een melding komt dus
  binnen tien minuten. Een 429 telt in teller noch noemer: begrenzing met een 429 is geen fout, en een
  vloed ervan mag een falende dienst niet verdunnen. Alleen de uitvraag geeft een 429
  (`te-veel-sessies`). Zijn plafonds per instantie (`te-veel-open-berichtenboxen`,
  `te-veel-gelijktijdige-downloads`) antwoorden met een 503 en tellen wél mee.
- **Herstel:** Prometheus stuurt een melding als `resolved` zodra de expressie niet meer waar is;
  het meldkanaal (Alertmanager, Grafana-contactpunt) bepaalt of die tweede melding verstuurd wordt.
  Zet `send_resolved: true`.
- **Drempels** staan in de regel zelf, met de reden in de `description` en hieronder. `increase()` rekent het
  venster iets door, dus bij een aantal kan ook precies de grens al melden. Een wijziging is
  een commit: herleidbaar en terug te draaien.

| Drempel | Waarom |
|---|---|
| Publicatie: oudste aanmelding > 15 min | Met de standaardinstellingen (vijf pogingen, backoff vanaf 1 s, een pollronde per minuut) is een retry-reeks binnen enkele minuten klaar; een `Retry-After` van de bestemming rekt elke wachttijd op tot hooguit een uur (het plafond van de backoff), en de reeks dus tot enkele uren. Een kwartier is ruim langer dan een gewone storing |
| Afkeuringen > 20 in 30 min, en meer dan de helft | Alleen een aandeel meldt bij twee afkeuringen in een rustige nacht, alleen een aantal bij een grote batch met een normaal deel afkeuringen. Een organisatie die veel ontvangers zonder toestemming aanschrijft, kan structureel boven de helft uitkomen; stel de grens dan bij |
| Toestemmingscontrole mislukt > 5 in 15 min, en meer dan de helft | Een korte netwerkstoring vangt de client op met een retry; een foutantwoord telt meteen. Mislukt meer dan de helft, dan ligt het aan de Profiel-service of aan de toegang van het magazijn, niet aan één bericht |
| Andere dienst: 15 min geen geslaagde aanroep, en minstens drie mislukt, waarvan een in de eerste en een in de laatste vijf minuten | Een korte storing of een wankele verbinding met geslaagde aanroepen ertussen meldt niet; drie voorkomt een melding op een losse mislukking. Zonder de eis op begin en eind meldt een storing van enkele minuten alsnog zodra het verkeer stilvalt. Bij heel weinig verkeer komt de melding daardoor later of niet. De kant met de meeste mislukkingen bepaalt welke van de twee meldingen het wordt. Ze blijft tien minuten na, want bij weinig verkeer of een bijna gelijke stand ging ze anders steeds aan en uit |
| Tijdelijk geweigerde aanlevering: elke | Het circuit gaat pas open als minstens de helft van twintig aanleveringen faalt, dus de eerste weigering is al een storing |
| Databaseverbindingen > 80%, vijf minuten | Vol betekent dat elke nieuwe verbinding faalt, dus de melding moet eerder komen; een korte piek mag. Op ZAD ligt de limiet van de rol net boven de som van alle pools, dus 80% haal je alleen als bijna alle pools volgelopen zijn. Ongebruikte verbindingen die nog openstaan, tellen mee |
| Database onbereikbaar, twee minuten | Twee metingen op rij; één gemiste meting kan een failover zijn |
| Databasemeting > 3 min geleden | De meting draait elke minuut en breekt zichzelf zonder ander verkeer binnen ongeveer een halve minuut af. Bij een storing onder last wacht ze langer op een plek in de pool; dan gaat ook de melding over een onbereikbare database af |
| Geweigerde toegang > 10 in 15 min | De uitvraag opent alleen berichten uit de eigen lijst van de ontvanger, dus in gewoon gebruik komt een weigering nauwelijks voor. Een enkele (een wijziging vlak na een wissel van account) is geen melding waard. De grens is een aanname; stel hem bij zodra er productiecijfers zijn |
| Definitief mislukt: zolang er een staat | Het magazijn probeert die aanmelding niet opnieuw, dus de melding hoort te blijven tot iemand haar oplost. Een nieuwe mislukking bij dezelfde bestemming geeft daardoor geen nieuwe melding zolang de eerste loopt |
| Certificaatfout: één in een kwartier | Deze fout krijgt geen retry, dus elke volgende aanmelding naar die bestemming mislukt ook; wachten op meer kost aanmeldingen |
| Opschonen mislukt: de laatste ronde | Eén mislukte ronde is een dag vertraging, en de volgende komt pas een dag later. Zodra er een slaagt, dooft de melding |
| Opschonen > 36 uur geleden | De ronde is dagelijks (`magazijn.publicatie.opschonen.interval`) plus een halve dag marge. Een ronde die niet draait of blijft hangen, telt niet als mislukt. Verhoog je de grens, bewaar metingen dan minstens een dag langer dan die grens |
| Telling verouderd > 10 min | De telling draait elke minuut; de eerste tien minuten na de start geldt nog geen oordeel |
| Wissen: oudste achterstand > 2 dagen | De cron draait dagelijks; twee rondes gemist is een stilstand, geen toeval |
| Wisronde > 36 uur geleden | Dezelfde cron plus een halve dag marge; de achterstand wordt alleen bij een ronde gemeten en bevriest dus als de cron stilvalt. De laatste ronde telt over drie dagen, zodat een herstart (die hem in het geheugen op 0 zet) hem niet wist |
| Drie herstarts in een uur | Een pod die steeds omvalt, levert tussendoor meetgegevens en ontloopt de regels op het ontbreken ervan. Een uur, omdat de backoff van Kubernetes (tot vijf minuten) in een halfuur te weinig herstarts laat passen; een uitrol met nieuwe pods telt niet |
| `…Verdwenen`: zeven dagen | Lang genoeg voor een weekend; daarna lost de melding vanzelf op |
| Stelseldocument < 1 uur geldig | Het document is 24 uur geldig en wordt ruim eerder vernieuwd |
| Sleutelketen < 30 dagen | Gelijk aan de waarschuwing in de log van de dienst |
| Sleutelketen < 7 dagen (critical) | De laatste week |
| Magazijn: > 50% van de aanroepen zonder antwoord of met een 5xx | Eén mislukte aanroep is geen uitval; de helft wel. Een 403, 404 of 410 is een gewoon antwoord |

## Toetsen

- **`BeheerbestandenTest` per dienst** leest het dashboard en de regels van die dienst, en eist:
  - dat elke genoemde meetwaarde met zijn labels en letterlijke labelwaarden in een echte scrape
    staat. Meters die pas bij het eerste geval ontstaan (een uitgaande aanroep, een afleverpoging),
    en waarden die in de test niet ontstaan, staan met de reden in een vrijstellingslijst. Een
    vrijstelling die niemand meer gebruikt, laat de toets ook falen;
  - dat elke meetwaarde als selector (`naam{...}`) genoemd wordt;
  - dat elke selector in de regels `dienst` en `omgeving!~"pr-.*"` kiest;
  - dat elke regel een `severity`, `summary`, `for` en een `runbook_url` naar de handleiding heeft.
- **`meldingen/toetsen.yml`** toetst het gedrag van elke regel met promtool:
  `.github/scripts/test-beheer-meldingen.sh`, in de CI via `ci-scripts`. Dat script eist dat elke
  regel minstens één toets heeft waarin hij afgaat, en dat een handvol mutaties op een kopie een
  toets laat falen.

## Wijzigen

Bewerk een dashboard gerust in Grafana, exporteer het (*Export → Save to file*, zonder "Export for
sharing externally") en vervang het bestand hier. Houd de variabelen `datasource`, `omgeving` en
`instance` (bij het magazijn `magazijn` in plaats van `instance`): de panelen filteren erop. De toets meldt een meetwaarde of
labelwaarde die de dienst niet levert.
