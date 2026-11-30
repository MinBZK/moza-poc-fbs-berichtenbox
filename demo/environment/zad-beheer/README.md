# Beheer van `test` op ZAD: Prometheus, Grafana en Alertmanager

De dashboards en alertregels uit [`beheer/`](../../../beheer/README.md) draaien voor de testomgeving
in een eigen ZAD-project: `fb-bva` ("FBS Beheer"). Meldingen gaan naar de beheerconsole
(`fb-m6c`), onder "Meldingen".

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
| `alertmanager` | 9093 | Stuurt elke melding, ook het herstel, als webhook naar de beheerconsole |
| `grafana` | 3000 | De dashboards uit `beheer/dashboards/`, achter de inlogmuur, daarna anoniem alleen-lezen |

ZAD staat geen startargumenten toe, dus elk component start met de command van zijn image. De
configuratie komt als attachment-bestand op het standaardpad: `prometheus.yml`,
`alertmanager.yml`, de provisioning van Grafana, de regels en de dashboards. De twee tokens zijn ook
attachments, op het pad dat de config noemt.

Grafana en Prometheus staan achter de `authorization-wall` met `restrict-access.enabled=false`:
iedereen met een rijksaccount komt binnen. Dat is een keuze voor het hele project. Prometheus is er
voor `/targets` en `/alerts`; Alertmanager heeft geen publiek adres.

De TSDB staat op een volume (`persistent-storage`, 1 GiB op `/prometheus`). Zonder volume start
Prometheus niet: de image schrijft `/prometheus` als `nobody`, en op ZAD draait de pod met een andere
UID (`open /prometheus/queries.active: permission denied`). Het volume houdt de meetgegevens ook over
een herstart heen vast, zodat de regels met een venster van dagen blijven werken.

## Inrichten

Nodig: zadctl, een sleutel per project in `<basis>/<project>/.env.zadctl` (voor `fb-bva` in
`<basis>/fbs-beheer`, de projectsleutel die `zadctl project create` gaf; voor de andere een
persoonlijk projecttoken). Geen uitrol bezig (`gh run list --workflow "Deploy ZAD"`).

```bash
demo/environment/zad-beheer/inrichten.sh <basis> beheer     # fb-bva zelf
demo/environment/zad-beheer/inrichten.sh <basis> diensten   # tweede poort, token, regel naar binnen
demo/environment/zad-beheer/inrichten.sh <basis> uitrol     # deployment test, regels invullen, uitrollen
```

Elke stap is opnieuw te draaien. `beheer` maakt de twee geheimen aan als ze er nog niet zijn,
in `<basis>/fbs-beheer/`; ze komen nooit op het scherm. Een gewijzigd dashboard of een gewijzigde
regel zet je met `beheer` opnieuw, en daarna `uitrol`.

## Controleren

```bash
Z=rig.prd1.gn2.quattro.rijksapps.nl
curl -s -o /dev/null -w '%{http_code}\n' https://grafana-test-fb-bva.$Z/       # 403: de muur staat
curl -s -o /dev/null -w '%{http_code}\n' https://prometheus-test-fb-bva.$Z/    # 403: idem
```

In Grafana (na inloggen): de map "Federatief Berichtenstelsel" met drie dashboards, met data van
`omgeving=test`. Geen data, kijk dan in deze volgorde:

1. De log van `prometheus` (`zadctl logs test -c prometheus`): `connection refused` of een timeout
   is de netwerkregel of de tweede poort, `401` is het token.
2. De log van de dienst: `BEHEERPOORT_GEWEIGERD` met het adres van de Prometheus is het token.
3. Het gerenderde manifest in `rig-cluster-application-test`: `test-<component>-service.yaml` hoort
   de beheerpoort als tweede poort te noemen, en er hoort een
   `test-cross-domain-access-<regel>-network-policy.yaml` te staan.

## Wat er nog niet is

- **Meetgegevens op `test`.** De beheerpoort en de meetwaarden komen met #494 en de PR's daarop
  (#509, #510, #513). Tot die op `main` staan, heeft `test` geen beheerpoort: `/targets` toont dan
  `connection refused` (de route werkt, de poort is er nog niet), en de drie
  `…LevertGeenMeetgegevens` gaan af. Een timeout in plaats van `connection refused` betekent dat de
  netwerkregel ontbreekt.
- **Meldingen in de console.** Alertmanager stuurt al, maar de console staat nog niet op ZAD (#497)
  en heeft het onderdeel "Meldingen" nog niet. Tot dan logt Alertmanager `Notify attempt failed`.
- **Previews.** Alleen `test`. Een preview krijgt geen eigen Prometheus.
