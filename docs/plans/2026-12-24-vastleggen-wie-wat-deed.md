# Vastleggen wie wat deed in het magazijnportaal

**Status:** Uitgevoerd voor het magazijnportaal; het stelselportaal volgt bij zijn eerste handeling

Issue: MinBZK/MijnOverheidZakelijk#1799. Bouwt op de rollen uit #1798 en de beheerportaal-API uit #1800.

## Besloten door de opdrachtgever, 24 december 2026

- Het spoor blijft **een jaar** staan.
- Inzien mag **iedereen met een rol hoger dan meekijken**: beheerder en logboekinzage.

## Ontwerpkeuzes

**Het magazijn legt vast, niet het portaal.** Daar gebeurt de handeling, daar is een database, en wie het
portaal overslaat, komt er niet omheen.

**Eerst vastleggen, dan doen.** De rij staat er met uitkomst `BEGONNEN` voordat de handeling begint, en wordt
daarna `GESLAAGD` of `MISLUKT`. Lukt het vastleggen niet, dan gaat de handeling niet door. Lukt alleen het
afronden niet, dan blijft de rij op `BEGONNEN` staan en logt het magazijn `BEHEERHANDELING_NIET_AFGEROND`: de
handeling is dan al gedaan, en een fout zou de beheerder hem laten herhalen.

**Het magazijn stelt zelf vast wie het is.** Het portaal geeft het access token van de beheerder door in
`X-Beheerder-Token`. Het magazijn controleert handtekening, `iss`, looptijd, `azp` (de client van het
portaal) en de rol voor zijn eigen OIN. Het token van het portaal alleen is dus niet genoeg om een
willekeurige beheerder op te geven.

**De `sub`, niet het e-mailadres** dat het issue noemt. Het issue ging uit van de inlogmuur; sinds #1798 logt
het portaal zelf in en is er een token. De `sub` is een pseudoniem en verandert niet als iemand een ander
adres krijgt. Wie de gebruikers beheert, zoekt er de naam bij. Verwijdert die een gebruiker, dan is dat niet
meer te doen.

**Geen gegevens van ondernemers in het spoor.** `betreft` wijst naar een bericht-id.

## Wat er nog niet is

- Een handeling die iets vastlegt: de eerste is het aanleveren met de hand (#1916), zie
  [het plan daarvan](2026-12-24-met-de-hand-aanleveren.md).
- Het stelselportaal: dat heeft nog geen handelingen en geen database. Volgt bij #1485.
- Inzage in het logboek die zelf in het logboek komt: volgt bij #1494.
