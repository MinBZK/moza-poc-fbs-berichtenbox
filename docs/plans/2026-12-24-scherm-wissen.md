# Scherm Wissen in het magazijnportaal

**Status:** Uitgevoerd

## Context

Een verwijderd bericht wordt na de bewaartermijn definitief gewist, in een ronde die elke nacht draait. Valt die
stil, dan blijven berichten langer staan dan mag. Het magazijn meet dat al en er zijn meldingen voor; een
beheerder kon in het portaal nog niet zien of het loopt.

## Ontwerp

- **Bron:** Prometheus, met dezelfde lezer als [Afhankelijkheden](2026-12-24-scherm-afhankelijkheden.md)
  (`Meetgegevens`). Het magazijn krijgt er geen route bij.
- **Eén vraag voor alle cijfers**, met een label per cijfer, zodat ze bij hetzelfde moment horen.
- **De stand bepaalt het portaal**, in `Wisstand`, met de grenzen van de meldingen `MagazijnWissenStaatStil` (twee
  dagen) en `MagazijnWisrondeBlijftUit` (36 uur). Ging de laatste ronde of het laatste etmaal iets mis, dan zegt
  het scherm dat; een stilstand gaat voor.
- **Een herstart is geen stilstand en geen nul.** De meetwaarden staan in het geheugen van een pod. Het maximum
  over zeven dagen houdt de laatste ronde vast. Wat er wacht, telt een pod pas bij zijn eerste ronde; tot dan
  staat er *Nog niet geteld*.
- **Oude cijfers van een weggevallen magazijn tellen niet:** zonder meting van de laatste twee minuten zegt het
  scherm dat er geen meetgegevens zijn.

## Bewust niet

- Geen knop om een ronde te starten: dat is een handeling die gegevens vernietigt, en daar is niet om gevraagd.
- Geen lijst van wachtende berichten: een meetwaarde zegt hoeveel, niet welke.
- Niet in het stelselportaal: dat hoort niet bij één magazijn.

## Verificatie

Tests van de backend en het scherm, een vaste toets van de vraag met promtool, mutaties op de nieuwe code, een
volledige `verify` van beide portalen, en een proef met een echte Prometheus en een browser.
