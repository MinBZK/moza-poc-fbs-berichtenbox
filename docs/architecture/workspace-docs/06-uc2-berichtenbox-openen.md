# Use case 2: Berichtenbox openen

Een burger of ondernemer (de ontvanger) opent de berichtenbox en ziet de berichten van alle
organisaties bij elkaar.

| | |
|---|---|
| **Actor** | Een ontvanger (burger of ondernemer), in het portaal |
| **Aanleiding** | De ontvanger wil de eigen berichten zien, bijvoorbeeld na een melding uit use case 1 |
| **Resultaat** | De ontvanger ziet één lijst met de berichten van alle organisaties waarvan berichten via de berichtenbox binnenkomen, nieuwste eerst. Leverde een organisatie niet, dan staat erbij welke |

## Verloop

1. De ontvanger logt in op het portaal, met DigiD of eHerkenning. Het portaal start een sessie bij
   de uitvraag. Staan er nog gegevens van een eerdere sessie die niet netjes is afgesloten, dan
   wist de uitvraag die eerst.
2. Het portaal vraagt de uitvraag de berichten op te halen, en toont intussen de voortgang per
   organisatie.
3. De uitvraag vraagt de Profiel Service van welke organisaties de ontvanger berichten via de
   berichtenbox wil ontvangen, en zoekt het magazijn van elk van die organisaties op.
4. De uitvraag bevraagt al die magazijnen tegelijk. Elk magazijn geeft de kopgegevens van de
   berichten van deze ontvanger: afzender, onderwerp, datum, map, en of het bericht gelezen is. De
   tekst en de bijlagen blijven in het magazijn.
5. Als alle magazijnen geantwoord hebben, of te laat zijn, bewaart de uitvraag de samengevoegde
   lijst zolang de ontvanger ingelogd is.
6. Het portaal toont de lijst, nieuwste eerst, en noemt de organisaties die niet leverden.
7. Zolang de ontvanger actief is, blijft de sessie lopen. Logt de ontvanger uit en was dat de
   laatste sessie, dan wist de uitvraag de lijst.

Elke stap waarin persoonsgegevens verwerkt worden, staat in het logboek van de dienst die de stap
uitvoert: het starten en eindigen van de sessie, het ophalen, het verstrekken van de lijst door
elk magazijn, en het wissen.

## Sequence diagram

```mermaid
sequenceDiagram
    autonumber
    actor ONT as Ontvanger
    participant IL as Interactielaag
    participant FBS as Berichten Uitvraag Systeem
    participant PRO as Profiel Service
    participant MAG as Berichtenmagazijn

    ONT->>IL: Logt in en opent de berichtenbox
    IL->>FBS: Start een sessie voor deze ontvanger
    FBS->>FBS: Wis gegevens van een eerdere sessie, als die er nog staan
    FBS-->>IL: Sessie gestart

    IL->>FBS: Haal de berichten op
    FBS->>PRO: Van welke organisaties wil de ontvanger berichten via de berichtenbox?
    PRO-->>FBS: Organisaties
    FBS->>FBS: Zoek het magazijn van elke organisatie op
    loop Per magazijn, allemaal tegelijk
        FBS->>MAG: Berichten van deze ontvanger (kopgegevens, zonder tekst)
        Note over MAG: Legt het verstrekken vast in het logboek
        MAG-->>FBS: Berichten
        FBS-->>IL: Dit magazijn is klaar
    end
    FBS->>FBS: Bewaar de samengevoegde lijst zolang de ontvanger ingelogd is
    FBS-->>IL: Ophalen klaar

    IL->>FBS: Geef de berichtenlijst
    FBS-->>IL: Berichten, nieuwste eerst, en welke organisaties niet leverden
    IL-->>ONT: Toont de berichtenbox

    ONT->>IL: Logt uit
    IL->>FBS: Beëindig de sessie
    FBS->>FBS: Was dit de laatste sessie? Wis dan de berichtenlijst
    FBS-->>IL: Sessie beëindigd
```

## Als het misgaat

| Situatie | Wat het stelsel doet | Wat de ontvanger merkt |
|---|---|---|
| Eén magazijn antwoordt niet, of niet op tijd | De uitvraag gaat door met de andere magazijnen | De berichten van de andere organisaties staan er, plus de melding welke organisatie niet leverde. Dat blijft zo tot het volgende ophalen |
| Een magazijn faalt steeds | De uitvraag slaat dat magazijn telkens even over, zodat de berichtenbox niet blijft wachten | Als hierboven, maar sneller. Zie use case 11 |
| Een magazijn heeft heel veel berichten voor deze ontvanger (meer dan 500) | De uitvraag neemt de eerste 500 | De berichtenbox meldt dat er meer berichten zijn dan getoond |
| De Profiel Service is niet bereikbaar | De uitvraag probeert het een paar keer opnieuw. Lukt het niet, dan mislukt het ophalen | "Probeer het opnieuw." Tot het ophalen lukt, staan er geen berichten |
| De ontvanger heeft niet aangegeven van welke organisaties berichten via de berichtenbox mogen komen | De uitvraag bevraagt geen enkel magazijn | Een lege berichtenbox |
| De ontvanger wil berichten van een organisatie waarvan het magazijn niet bekend is | De uitvraag slaat die organisatie over | Berichten van die organisatie ontbreken |
| Het ophalen loopt al, bijvoorbeeld in een tweede tabblad | De uitvraag start niet nog een keer | Een melding dat het ophalen al bezig is |
| De ontvanger is al op vijf plekken tegelijk ingelogd | De uitvraag start geen nieuwe sessie | "U bent op te veel plekken tegelijk ingelogd" |
| De sessie is verlopen | De uitvraag weigert elk verzoek, en wist kort daarna de berichtenlijst | "Uw sessie is verlopen. Log opnieuw in." Daarna worden de berichten opnieuw opgehaald |
| De ontvanger sluit het venster tijdens het ophalen | Het ophalen loopt door | Bij terugkomen staat de lijst klaar |

## Nog niet gerealiseerd

- Wat in het overzicht voor alle use cases staat: inloggen met DigiD of eHerkenning, pseudoniemen
  per magazijn en machtigingen
  ([#414](https://github.com/MinBZK/MijnOverheidZakelijk/issues/414),
  [#415](https://github.com/MinBZK/MijnOverheidZakelijk/issues/415),
  [#552](https://github.com/MinBZK/MijnOverheidZakelijk/issues/552)).
- Niet elk magazijn wordt via FSC bevraagd. In de vaste testomgeving loopt het ophalen bij één
  magazijn via FSC; bij de andere magazijnen, en in de tijdelijke testomgevingen bij alle, gaat het
  rechtstreeks ([#1328](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1328)).
- Machtigingen bepalen nog niet welke magazijnen bevraagd worden, en dus niet voor wie of namens
  wie de ontvanger berichten ziet; alleen de voorkeuren in de Profiel Service doen dat ([#552](https://github.com/MinBZK/MijnOverheidZakelijk/issues/552)).
- Loopt het ophalen al, dan geeft de uitvraag nu een algemeen conflict terug. Het portaal kan daaruit
  niet opmaken dat het ophalen al bezig is ([#1590](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1590)).
- Een organisatie waarvan het magazijn niet bekend is, wordt stil overgeslagen. De ontvanger ziet
  niet dat er een organisatie ontbreekt ([#1591](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1591)).

## Open vragen

- Wat moet de ontvanger zien als een gekozen organisatie geen bekend magazijn heeft?
