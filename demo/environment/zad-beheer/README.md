# Beheer van `test` op ZAD: Prometheus, Grafana en Alertmanager

De dashboards en alertregels uit [`beheer/`](../../../beheer/README.md) draaien voor de testomgeving
in een eigen ZAD-project: `fb-bva` ("FBS Beheer"). Meldingen gaan naar de beheerconsole
(`fb-m6c`), onder "Meldingen". De lokale demo-stack doet hetzelfde, met dezelfde hartslag en route
(`demo/beheer/`, [`docs/demo-runbook.md`](../../../docs/demo-runbook.md), §5c).

## Waarom een eigen project

ZAD leest de beheerpoort van elke dienst al (de dienst `metrics-scraper`, zie
[`docs/operations/meetgegevens.md`](../../../docs/operations/meetgegevens.md#op-zad)), maar in die
Prometheus kan alleen het platformteam kijken. Grafana, dashboards en meldingen per project heeft ZAD
nog niet; het ZAD-team raadde aan het zelf te draaien (2026-11-30). Een eigen project, omdat de
inlogmuur van ZAD voor een heel project geldt en de stelseldiensten zelf publiek horen te blijven.

## Hoe Prometheus de diensten bereikt

Drie dingen, en zonder één ervan komt er niets binnen:

1. **De beheerpoort is een tweede poort van het component** (`--ports 8086 --ports 28086`). De
   Service van het component publiceert dan beide; de ingress routeert alleen de eerste, dus de
   beheerpoort blijft binnen het cluster. Zonder tweede poort is hij alleen via het pod-adres te
   bereiken, en dat kent Prometheus niet.
2. **Een cross-domain-access-regel per project**: inbound bij de dienst, outbound bij `fb-bva`, en
   voor `test` ingevuld met `.github/scripts/cross-domain-preview.sh`.
3. **Het eigen token** (`BEHEERPOORT_EXTRA_TOKEN` bij de diensten, `beheerpoort-token` bij
   Prometheus). Het token van ZAD is geheim, ook voor het project, dus Prometheus kan dat niet
   meesturen.

Prometheus leest via de Service, niet per pod: `test` draait één pod per component. Komt er een
tweede bij, dan meldt `…HerstartSteeds` onterecht (zie "Aansluiten" in `beheer/README.md`).

## Wat er staat

| Component | Poort | Wat |
|---|---|---|
| `prometheus` | 9090 | Leest de vier beheerpoorten en evalueert de regels uit `beheer/meldingen/` |
| `alertmanager` | 9093 | Stuurt elke melding, ook het herstel, als webhook naar de beheerconsole; lopende meldingen elke 5 minuten opnieuw, de hartslag elke minuut |
| `grafana` | 3000 | De dashboards uit `beheer/dashboards/`, achter de inlogmuur, daarna anoniem alleen-lezen |

ZAD staat geen startargumenten toe, dus elk component start met de command van zijn image. De
configuratie komt als attachment-bestand op het standaardpad: `prometheus.yml`,
`alertmanager.yml`, de provisioning van Grafana, de regels en de dashboards. De twee tokens zijn ook
attachments, op het pad dat de config noemt.

Grafana staat achter de `authorization-wall` met `restrict-access.enabled=false`: iedereen met een
rijksaccount komt binnen. Dat is een keuze voor het hele project. Prometheus en Alertmanager hebben
geen publiek adres. Met de muur publiceert de Service van een component alleen de poort van de
oauth2-proxy (4180); stond Prometheus achter de muur, dan bereikte Grafana `test-prometheus:9090`
niet meer. Of een target bereikbaar is, zie je in Grafana aan `up`.

**De hartslag.** `hartslag.yml` laadt een regel `Watchdog` die altijd afgaat. Alertmanager stuurt hem
elke minuut naar de console, die hem niet als melding toont maar onthoudt wanneer hij kwam; blijft
hij langer dan tien minuten uit, dan meldt de console dat de monitoring zwijgt. Zonder hartslag zou
een stilgevallen Prometheus of Alertmanager zelf geen melding geven, en dan geen enkele regel meer.

De TSDB staat op een volume (`persistent-storage`, 1 GiB op `/prometheus`). Zonder volume start
Prometheus niet: de image schrijft `/prometheus` als `nobody`, en op ZAD draait de pod met een andere
UID (`open /prometheus/queries.active: permission denied`). Het volume houdt de meetgegevens ook over
een herstart heen vast, zodat de regels met een venster van dagen blijven werken. De bewaartermijn is
de standaard van 15 dagen: die is alleen als startargument in te stellen, en ZAD kent die niet. Of 1
GiB genoeg is, hangt aan het aantal reeksen: zodra er data binnenkomt, toont
`prometheus_tsdb_head_series` het aantal. Bij 30 s per scrape kost een reeks over 15 dagen ongeveer
60 kB; boven de 12.000 reeksen wordt het krap. Een volume kan groeien maar niet krimpen; zadctl kent
alleen toevoegen en verwijderen, dus groter maken is het volume vervangen.

## Inrichten

Nodig: zadctl, gh en een sleutel per project in `<basis>/<project>/.env.zadctl`: voor `fb-bva` de
projectsleutel die `zadctl project create` gaf, of een persoonlijk projecttoken, en voor de andere
een persoonlijk projecttoken (`zad-token.sh uitgeven`). `diensten` en `uitrol` weigeren terwijl er een
"Deploy ZAD" of "Cleanup ZAD preview" loopt.

```bash
demo/environment/zad-beheer/inrichten.sh <basis> beheer     # fb-bva zelf
demo/environment/zad-beheer/inrichten.sh <basis> diensten   # tweede poort, token, regel naar binnen
demo/environment/zad-beheer/inrichten.sh <basis> uitrol     # deployment test, regels invullen, uitrollen
```

Elke stap is opnieuw te draaien en zet dan dezelfde toestand: env, geheugen, bestanden en images
worden overschreven, wat er al staat wordt niet dubbel toegevoegd. De images zijn de pins uit
`compose.yaml`, die Dependabot bijwerkt, met de spiegel `rcr.rijksapps.nl/dockerhub-rig` als
register: na een gemergde bump zet `uitrol` de nieuwe versie neer. Een gewijzigde bijlage of env
komt pas binnen als de pod herstart (ZAD mount bijlagen met subPath); daarvoor zet `beheer` per
component een revisie-bijlage met de hash van alle invoer in het mount-pad. `beheer` maakt de twee geheimen
aan als ze er nog niet zijn, in `<basis>/fbs-beheer-geheimen/` (`GEHEIMEN`); ze komen nooit op het
scherm. Een gewijzigd dashboard of een gewijzigde regel zet je met `beheer` opnieuw, en daarna
`uitrol`. `uitrol` rolt `fb-bva` helemaal uit en van de diensten alleen `test`: een projectrefresh
zou elke preview opnieuw uitrollen.

De console-kant (het `MELDINGEN_TOKEN` met de waarde van `meldingen-token`, en de inbound-regel
`meldingen-naar-beheerconsole` op `fb-m6c`) staat in
[`../zad-demo/beheerconsole.md`](../zad-demo/beheerconsole.md).

## Controleren

```bash
Z=rig.prd1.gn2.quattro.rijksapps.nl
curl -s -o /dev/null -w '%{http_code}\n' https://grafana-test-fb-bva.$Z/       # 403: de muur staat
```

In Grafana (na inloggen): de map "Federatief Berichtenstelsel" met drie dashboards, met data van
`omgeving=test`. Geen data, kijk dan in deze volgorde:

1. In Grafana (Explore): `up{job="fbs"}` per target. 0 betekent dat Prometheus de beheerpoort niet
   kon lezen; de reden toont alleen `/targets` van Prometheus, en dat heeft geen publiek adres.
2. De log van de dienst: `BEHEERPOORT_GEWEIGERD` met het adres van de Prometheus is het token.
3. Het gerenderde manifest in `rig-cluster-application-test`: `test-<component>-service.yaml` hoort
   de beheerpoort als tweede poort te noemen, en er hoort een
   `test-cross-domain-access-<regel>-network-policy.yaml` te staan.

**Verwijderen is handwerk.** Een dashboard of regelbestand dat uit `beheer/` verdwijnt, of een naam
die uit `grafana.env` verdwijnt, blijft gekoppeld: ontkoppel het met `zadctl service attachments`
of `zadctl env`. **Het token roteren** (het bestand in `GEHEIMEN` weggooien en `beheer` en
`diensten` opnieuw) herstart Prometheus vanzelf, de diensten niet: rol `test` van de drie projecten
daarna opnieuw uit, anders gaan de `…LevertGeenMeetgegevens` af.

## Wat er nog niet is

- **Meetgegevens op `test`.** De beheerpoort en de meetwaarden komen met #494 en de PR's daarop
  (#509, #510, #513). Tot die op `main` staan, heeft `test` geen beheerpoort: `up` is dan 0 voor elke
  target, en de drie `…LevertGeenMeetgegevens` gaan af.
- **Meldingen in de console.** Alertmanager stuurt al, maar de console staat nog niet op ZAD (#497)
  en heeft het onderdeel "Meldingen" nog niet. Tot dan logt Alertmanager `Notify attempt failed`.
- **Previews.** Alleen `test`. Een preview krijgt geen eigen Prometheus.
