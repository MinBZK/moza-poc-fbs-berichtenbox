# Met de hand aanleveren in het magazijnportaal

**Status:** Uitgevoerd

Issue: MinBZK/MijnOverheidZakelijk#1916. Bouwt op de rollen (#1798), het spoor van beheerhandelingen (#1799) en de
beheerportaal-API (#1800). Route: gedeeld; het bericht is daarna voor beide routes hetzelfde.

## Ontwerpkeuzes

**Eén weg naar de opslag.** De logica achter de aanlever-API staat nu in `Berichtaanlevering`. De aanlever-API en de
nieuwe route op de beheerpoort roepen die allebei aan, dus controles, toestemming en logboek zijn hetzelfde.

**Een route op de beheerpoort, niet de aanlever-API.** De aanlever-API kent geen beheerder. Op de beheerpoort stelt
het magazijn zelf vast wie het is, en legt het de handeling vast vóór het bericht wordt opgeslagen.

**De afzender komt uit de configuratie van het magazijn.** Het verzoek heeft er geen veld voor.

**Zeker niet, of niet bekend.** Alleen als het magazijn zelf weigert (400, 409, 413, 503 met een `type`), zegt het
portaal dat er niets is aangeleverd. Bij elk ander antwoord, of geen antwoord, zegt het scherm dat het niet bekend is
en verwijst het naar *Handelingen*. Opnieuw versturen geeft een tweede bericht: de route is niet idempotent, net als de
aanlever-API.

**Bescherming tegen verzoeken van een andere site.** Het portaal werkt met een sessiecookie en had tot nu toe alleen
`GET`. `Herkomstcontrole` geldt voor elk volgend verzoek dat iets verandert, dus ook voor de volgende handeling.

**Een eigen REST-client met een langere wachttijd** (60 s). De bestaande client geeft na enkele seconden op; bij het
aanleveren zou dat onnodig "niet bekend" opleveren.

## Bewust zo gelaten

- Met `FBS_BEHEERPOORT_TLS=podnetwerk` gaan ontvanger en berichttekst zonder TLS over het netwerk tussen de pods.
  De start logt het, en de operator-handleiding raadt `app` aan bij echte berichten.
- Met de hand aangeleverde berichten tellen niet mee in `fbs_aanlevering_total`: die telt de aanlever-API.
- Alleen pdf als bijlage in het scherm, omdat het magazijn andere soorten afkeurt.
