# Aansluiten op het FBS met een eigen berichtenmagazijn

In de pilot van het [Federatief Berichtenstelsel](https://www.logius.nl/onze-dienstverlening/interactie/federatief-berichten-stelsel) (FBS) verkennen overheidsorganisaties samen hoe berichten aan ondernemers via MijnOverheid Zakelijk kunnen lopen zonder centrale opslag. Elke organisatie bewaart haar berichten in een eigen berichtenmagazijn; de ondernemer ziet ze samen in de Berichtenbox. In de pilot sluiten organisaties hun magazijn aan op het stelsel, met verbindingen via FSC en een Logboek Dataverwerkingen over de hele keten. Het stelsel is nog sterk aan verandering onderhevig.

Deze handleiding beschrijft wat een organisatie met een eigen berichtenmagazijn moet regelen om aan de pilot deel te nemen. Hij is bedoeld voor architecten en ontwikkelaars van die organisaties.

Vragen over deze handleiding of over aansluiten: [mijnoverheidzakelijk.nl/contact](https://mijnoverheidzakelijk.nl/contact/).

## Stappenplan: van aanmelden tot aangesloten

Aansluiten gaat in acht stappen; stap 3 tot en met 5 kun je grotendeels parallel doen.

1. **Aanmelden bij de stelselbeheerder** met jullie OIN, de naam voor ontvangers en de keuze voor een eigen magazijn.
2. **Afspraken en gegevens ontvangen:** de stelselafspraken, de adressen van Profiel, Aanmeld en Notificatie per omgeving, en toegang tot de testomgeving en het FSC-testnet.
3. **Berichten-API bouwen of aanpassen** volgens de specificatie (zie *Wat je magazijn moet aanbieden*).
4. **Profielcontrole en meldingen inbouwen** (zie *Diensten die je magazijn zelf aanroept*).
5. **Logboek inrichten en je magazijn neerzetten** achter een FSC-inway, of als terugvaloptie op een `https://`-adres (zie *Logboek Dataverwerkingen*).
6. **Zelf testen** tegen de specificatie en de testdiensten.
7. **Melden dat je klaarstaat**, met het adres. De stelselbeheerder controleert bereikbaarheid en gedrag, en neemt je op in het register.
8. **Ketentest:** een testontvanger kiest in het portaal voor jullie organisatie, jullie leveren een bericht aan, en het bericht verschijnt met melding in de berichtenbox.

## Hoe het FBS werkt en wat je magazijn daarin doet

In het FBS bewaart elke afzendende organisatie haar eigen berichten in één magazijn; het stelsel haalt ze daar op wanneer de ontvanger zijn berichtenbox opent. Berichten worden dus niet centraal opgeslagen. Het stelsel houdt per organisatie één magazijn bij, herkend aan haar OIN.

Je magazijn heeft twee taken in het stelsel:

1. **Berichten uitleveren en beheren** op verzoek van de Berichten Uitvraag: een lijst, één bericht, een bijlage, de leesstatus of map bijwerken, en verwijderen.
2. **Nieuwe berichten melden:** altijd aan de Berichten Uitvraag (zodat een open berichtenbox het meteen toont), en aan de Notificatie Service als de ontvanger volgens de Profiel Service een melding van jullie wil.

```mermaid
flowchart LR
    UIT["Berichten Uitvraag (FBS)"]
    subgraph JULLIE["Jullie omgeving"]
        MAG["Jullie berichtenmagazijn"]
        LDV["Eigen Logboek Dataverwerkingen"]
    end
    PRO["Profiel Service"]
    AAN["Aanmeld Service<br/>(deel van de uitvraag)"]
    NOT["Notificatie Service"]

    UIT -->|"ophalen, status, verwijderen"| MAG
    MAG -->|"melding gewenst?"| PRO
    MAG -->|"nieuw bericht"| AAN
    MAG -->|"melding"| NOT
    MAG -->|"elke verwerking"| LDV
```

Alles binnen "Jullie omgeving" beheer je zelf; de diensten erbuiten levert het stelsel. Hoe berichten in je magazijn komen, regel je intern.

| Wie | Richting | Waarvoor |
| --- | --- | --- |
| Berichten Uitvraag (FBS) | naar je magazijn | Lijst, bericht en bijlagen ophalen; status bijwerken; verwijderen |
| Aanmeld Service (onderdeel van de Berichten Uitvraag) | vanuit je magazijn | Nieuw bericht aanmelden |
| Profiel Service | vanuit je magazijn | Wil de ontvanger een melding van berichten van jullie? |
| Notificatie Service | vanuit je magazijn | Ontvanger een melding laten sturen |
| Stelselbeheerder | eenmalig | Je magazijn opnemen in het register |
| Logboek Dataverwerkingen (eigen) | vanuit je magazijn | Elke verwerking van persoonsgegevens vastleggen |

## Wat je magazijn moet aanbieden: de Berichten-API

Je magazijn biedt de Berichten Uitvraag de operaties onder de tag `Berichten` uit de [OpenAPI-specificatie van het berichtenmagazijn](../services/berichtenmagazijn/src/main/resources/openapi/berichtenmagazijn-api.yaml): berichtenlijst, één bericht, bijlage, status bijwerken en verwijderen. Die specificatie is het contract, inclusief velden, grenzen en foutantwoorden; de uitvraag roept elk magazijn op dezelfde manier aan. Daarnaast volgt de API de [NL API Design Rules](https://gitdocumentatie.logius.nl/publicatie/api/adr/).

Wat niet in de specificatie staat, maar wel van je magazijn verwacht wordt:

- **Vaste sortering:** nieuwste eerst, met een tweede sorteersleutel voor berichten met hetzelfde tijdstip. Anders staat bij doorbladeren een bericht op twee pagina's of op geen. De uitvraag haalt per magazijn maximaal 500 berichten op.
- **Snelheid:** de uitvraag wacht per magazijn 2 seconden op een verbinding en 10 seconden op de lijst. Wie trager is, verschijnt voor de ontvanger als "magazijn niet bereikbaar"; de berichten van andere organisaties blijven zichtbaar.
- **Verwijderen:** het bericht verdwijnt voor de ontvanger, maar je bewaart het zolang je eigen bewaartermijn dat vraagt.

## Diensten die je magazijn zelf aanroept

Je magazijn meldt elk nieuw bericht aan het stelsel. Een bericht staat altijd in je magazijn; de Profiel Service bepaalt alleen of de ontvanger er een melding van krijgt.

| Dienst | Wanneer | Documentatie |
| --- | --- | --- |
| Aanmeld Service (onderdeel van de Berichten Uitvraag) | Altijd, bij elk nieuw bericht | [Specificatie](../services/berichtenuitvraag/src/main/resources/openapi/berichtenuitvraag-api.yaml), operatie `meldBerichtAan` |
| Profiel Service | Voordat je magazijn een melding laat sturen | [Profiel Service](https://github.com/MinBZK/moza-profiel-service) ([specificatie](https://github.com/MinBZK/moza-profiel-service/blob/main/src/main/resources/META-INF/openapi.yaml)) |
| Notificatie Service | Alleen als de ontvanger volgens de Profiel Service een melding wil | Volgt; in de pilot vangt een testdienst de meldingen op |

De melding aan Aanmeld en Notificatie is een CloudEvent volgens het [NL GOV CloudEvents-profiel](https://vng-realisatie.github.io/NL-GOV-profile-for-CloudEvents/); de velden staan in de specificatie van de Aanmeld Service (schema `CloudEvent`).

Wat niet in de specificaties staat, maar wel van je magazijn verwacht wordt:

- **Wanneer de ontvanger een melding wil:** de Profiel Service kent een voorkeur `OntvangViaBerichtenbox` met waarde `true` met jullie OIN in de scope. Zonder profiel of zonder die voorkeur: geen melding, het bericht blijft beschikbaar.
- **Publicatietijdstip:** heeft een bericht een publicatietijdstip in de toekomst, meld het dan pas als dat tijdstip bereikt is.
- **Betrouwbaar afleveren:** herhaal een mislukte aflevering (of een onbereikbare Profiel Service) met oplopende wachttijd. Een herhaalde poging draagt hetzelfde event-`id`, zodat de Aanmeld Service ontdubbelt. Mislukt een aflevering definitief, dan verschijnt het bericht alsnog bij het volgende bezoek aan de berichtenbox, alleen zonder melding.

## Logboek Dataverwerkingen

In de pilot verkennen we het [Logboek Dataverwerkingen](https://logius-standaarden.github.io/logboek-dataverwerkingen/) (LDV) over de hele keten, dus ook in je magazijn. Je magazijn legt elke verwerking van persoonsgegevens vast in een eigen logboek: uitleveren, status wijzigen, verwijderen, de Profiel Service raadplegen en een melding doorgeven.

- **Over organisaties heen:** neem de W3C Trace Context (`traceparent`) van inkomende verzoeken over en geef hem mee bij uitgaande. Zo is een verwerking te volgen van de uitvraag tot in je magazijn.
- **Voorbeeld:** het FBS-magazijn gebruikt hiervoor de [LDV-implementatie in deze repository](../services/berichtenmagazijn); de [operator-handleiding](operator-handleiding.md#uitkomst-van-een-verwerking-in-het-logboek) beschrijft hoe het de uitkomst van een verwerking vastlegt.

## Opname in het register

De stelselbeheerder neemt je organisatie op in het register; daarna bevraagt de Berichten Uitvraag je magazijn voor elke ontvanger die voor jullie gekozen heeft.

| Gegeven | Voorbeeld | Toelichting |
| --- | --- | --- |
| OIN | `00000001234567890000` | Het nummer waarmee de overheid jullie organisatie herkent. Per OIN is er precies één magazijn |
| Naam | `Gemeente Voorbeeld` | De naam die de ontvanger bij elk bericht ziet |
| FSC-dienst van het magazijn | peer `00000001234567890000`, dienst `berichtenmagazijn` | De dienst op je inway. De uitvraag sluit er een contract mee en bereikt je magazijn via haar eigen outway; het adres van je magazijn staat in dat contract, niet in het register |
| Adres van het magazijn (alleen bij de terugvaloptie) | `https://berichten.voorbeeld.nl` | Basisadres; de uitvraag plakt er `/api/v1/berichten` achter. Alleen `https://` wordt geaccepteerd |

Het stelselregister publiceert ook een adres per magazijn in het [stelseldocument](stelseldocument-toepassingsprofiel.md): de door de stelselbeheerder ondertekende lijst van deelnemers (`oin`, `name`, `magazijn_url`). Apps die rechtstreeks bij magazijnen ophalen, lezen daar welke magazijnen er zijn. Of een magazijn dat via FSC aansluit daarvoor ook een publiek adres nodig heeft, ligt nog niet vast.

In de pilot werkt de stelselbeheerder het register bij met een nieuwe uitrol van de uitvraag en het Stelselregister. Reken daarom op een vaste afspraak voor het moment van opname, niet op directe self-service ([#1484](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1484)).

## Verbinding met het stelsel

Je magazijn verbindt via [FSC](https://fsc-standaard.nl/) (Federated Service Connectivity) met het stelsel; de testomgeving van het FBS werkt al zo. Rechtstreeks over HTTPS kan als terugvaloptie.

### Via FSC

Voor elke verbinding staat een contract dat beide kanten ondertekenen. Je organisatie draait daarvoor een eigen FSC-peer en sluit aan op het [FSC-testnet](https://github.com/MinBZK/moza-fsc-testnet), met een gedeelde directory en een certificaat van de test-CA. Voor je magazijn betekent dat:

- een **inway** voor je magazijn, waarlangs de uitvraag binnenkomt;
- een **outway** waarlangs je magazijn de Profiel Service, de Aanmeld Service en de Notificatie Service aanroept;
- een **manager** en een **controller** om contracten af te sluiten met de uitvraag en de andere diensten.

De FSC-opstelling van het FBS-magazijn is een uitgewerkt voorbeeld ([`demo/environment`](../demo/environment), peer `magazijn-a`). Gebruikt je organisatie FSC al voor andere koppelingen, dan is aansluiten vooral een kwestie van contracten.

### Terugvaloptie: rechtstreeks over HTTPS

Lukt FSC (nog) niet, dan kan je magazijn rechtstreeks verbinden. Het stelsel kiest dat per verbinding.

- Je magazijn is vanaf internet bereikbaar op een `https://`-adres met een certificaat van een publiek vertrouwde uitgever.
- Je magazijn kan zelf naar buiten verbinden met de Profiel Service, de Aanmeld Service en de Notificatie Service; de stelselbeheerder geeft je de adressen.

## Open punten in het stelsel

Een paar onderdelen van het stelsel liggen nog niet vast; ze kunnen later werk aan je magazijn vragen.

- **Authenticatie en autorisatie over de keten** (PKIoverheid-certificaten, AuthZEN): nog geen oplossingsrichting gekozen.
- **Notificatie Service:** de definitieve dienst en zijn adres volgen.
- **Stelselafspraken en aansluitvoorwaarden:** de aansluitvoorwaarden van Logius zijn het uitgangspunt, maar moeten voor dit stelsel nog worden vastgelegd. Ook een vaste toets of een magazijn de afspraken volgt, bestaat nog niet.
