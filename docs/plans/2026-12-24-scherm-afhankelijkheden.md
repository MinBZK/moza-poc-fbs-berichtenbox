# Scherm Afhankelijkheden in het magazijnportaal

**Status:** Uitgevoerd

## Context

Een beheerder van een magazijn moet kunnen zien of de diensten waar het magazijn van afhangt bereikbaar zijn.
Het magazijn telt sinds [de meting](2026-12-24-bereikbaarheid-andere-diensten.md) elke aanroep, met wie een
mislukking moet oplossen. Dashboards en meldingen gebruiken die tellingen al; het portaal nog niet.

## Ontwerp

- **Bron:** Prometheus, zoals [`docs/beheerportaal-api.md`](../beheerportaal-api.md) hoofdstuk 3 voorschrijft.
  Eén instant query telt per dienst, kant en oorzaak de aanroepen van het laatste kwartier. Hij eist een meting
  van de laatste twee minuten: anders lijkt een weggevallen magazijn nog een kwartier bereikbaar.
- **De stand bepaalt het portaal**, in `Bereikbaarheid`, met dezelfde regel als de dashboardtegel. Zo is de
  regel met gewone tests te bewaken, en kan het scherm ook de oorzaak en het mislukte deel tonen.
- **Geen antwoord is geen stand.** Is Prometheus onbereikbaar of klopt zijn antwoord niet, dan volgt een 502 en
  zegt het scherm dat. Geen reeksen, geen verkeer en niet ingericht zijn drie andere teksten.
- **Eén magazijn, één omgeving.** De vraag filtert op de eigen OIN en op `omgeving`, met dezelfde standaard als
  het magazijn. Dat is een filter en geen afscherming.
- **Doorlinken** naar het dashboard van het magazijn, als `BEHEERPORTAAL_GRAFANA_URL` is ingesteld. Een test
  leest de `uid` en de variabelen uit het dashboardbestand.

## Bewust niet

- Geen token of clientcertificaat voor Prometheus: de Prometheus van de demo en van `test` vraagt er geen.
- Geen verloop in de tijd: daarvoor is het dashboard.
- Niet in het stelselportaal: dat hoort niet bij één magazijn.

## Verificatie

Tests van de backend en het scherm, mutaties op de nieuwe code, een volledige `verify` van beide portalen, en
een proef met een echte Prometheus en een browser.
