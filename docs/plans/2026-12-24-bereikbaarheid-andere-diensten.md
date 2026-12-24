# Bereikbaarheid van de profiel- en notificatieservice

**Status:** Uitgevoerd

## Context

De uitvraag en het magazijn hangen af van de Profiel-service, het magazijn ook van de notificatieservice.
Bij een storing was niet te zien of de oorzaak bij die dienst lag of bij onze eigen koppeling
(MinBZK/MijnOverheidZakelijk#1491). Raakt de uitvraagroute en het magazijn, niet de app-route.

## Ontwerpkeuzes

- **Eén meetwaarde voor alle diensten**, `fbs_afhankelijkheid_aanroep_seconds`, met `kant` en `oorzaak`.
  `http_client_requests` kent alleen de status: een `400` van de eigen outway en een `400` van de dienst
  zijn daar gelijk, en de notificatieservice loopt niet via die client. `fbs_publicatie_aflevering` blijft
  voor de outbox.
- **De header `Fsc-Error-Code` scheidt de koppeling van de dienst**, niet de tekst van het antwoord. fsc-core
  eist hem op elke fout van een inway of outway; OpenFSC 2.5.2 zet hem ook. Vier codes wijzen naar de
  overkant, de rest naar onze kant; een paar daarvan kan ook van de overkant komen, en dat zegt de header niet.
- **Een 3xx of 4xx zonder die header telt bij de koppeling:** de dienst werkt, maar neemt ons verzoek niet aan.
- **Geen verbinding telt via de outway bij de koppeling**, want dan is de eigen outway onbereikbaar.
- **Niet in de health checks:** een storing elders mag onze pod niet uit de route halen.
- **Meten door te tellen, niet door te pingen:** zonder verkeer staat er "Geen aanroepen". Een eigen
  controleverzoek zou een verzonnen ontvanger bij de Profiel-service vragen.
- **Melding na een kwartier zonder geslaagde aanroep**, met minstens drie mislukte, verspreid over dat
  kwartier. De kant met de meeste mislukkingen bepaalt welke melding het wordt.

## Verificatie

Tests met de echte REST-client tegen een nagebootste Profiel-service, de readiness tijdens een storing in
beide diensten, `BeheerbestandenTest` per dienst en de promtool-toetsen (uitval, herstel, losse mislukking).
