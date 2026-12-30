# Aansluiten op het Federatief Berichtenstelsel

In de pilot van het [Federatief Berichtenstelsel](https://www.logius.nl/onze-dienstverlening/interactie/federatief-berichten-stelsel) (FBS) verkennen overheidsorganisaties samen hoe berichten aan ondernemers via MijnOverheid Zakelijk kunnen lopen zonder centrale opslag. Elke organisatie bewaart haar berichten in een eigen berichtenmagazijn; de ondernemer ziet ze samen in de Berichtenbox. Het stelsel is nog sterk aan verandering onderhevig.

Deze handleiding beschrijft wat een organisatie moet regelen om met een magazijn aan de pilot deel te nemen: de stappen, de eisen, de inspanning en wat nog open ligt. Dat kan op drie manieren: met een eigen magazijn, of met het FBS-magazijn van het MOZa-team, zelf gehost of door het MOZa-team gehost. De handleiding is bedoeld voor wie een voorstel voor deelname voorbereidt of beoordeelt, zoals beleid, management en architecten. Wat ontwikkelaars nodig hebben, staat onder [Een eigen magazijn bouwen](#een-eigen-magazijn-bouwen) en [Technische verwijzingen](#technische-verwijzingen).

Vragen over deze handleiding of over aansluiten: [mijnoverheidzakelijk.nl/contact](https://mijnoverheidzakelijk.nl/contact/).

## De pilot

De ondernemer opent de Berichtenbox in het portaal van MijnOverheid Zakelijk. De Berichten Uitvraag haalt dan bij elk magazijn de berichten op van de organisaties die de ondernemer heeft gekozen, en toont ze samen. Een nieuw bericht meldt het magazijn aan de Berichten Uitvraag; wil de ondernemer een melding, dan stuurt de Notificatie Service die. Welke melding de ondernemer wil, houdt de Profiel Service bij. Het MOZa-team houdt een register bij met per organisatie één magazijn, herkend aan haar OIN. De verbindingen tussen de organisaties lopen via [FSC](https://fsc-standaard.nl/), en elke verwerking van persoonsgegevens komt in een Logboek Dataverwerkingen.

De pilot draait op de testomgeving van het FBS en op het [FSC-testnet](https://github.com/MinBZK/moza-fsc-testnet), met certificaten van een test-CA. Er gaan alleen testgegevens door de keten: geen echte berichten, en geen echte BSN's of andere persoonsgegevens.

Wat deelname oplevert:

- **Voor jullie ondernemers:** jullie berichten staan in de Berichtenbox naast die van andere organisaties, met een melding als ze dat willen.
- **Voor jullie organisatie:** ervaring met een berichtenstelsel zonder centrale opslag, voordat de afspraken in het stelsel vastliggen. Jullie berichten blijven in een magazijn dat alleen voor jullie organisatie is.

## Drie manieren om mee te doen

| | Eigen magazijn | FBS-magazijn, zelf gehost | FBS-magazijn, door het MOZa-team gehost |
| --- | --- | --- | --- |
| Wie bouwt het magazijn | Jullie | Het MOZa-team | Het MOZa-team |
| Wie draait en beheert het | Jullie | Jullie | Het MOZa-team |
| Waar staan de berichten | Bij jullie | Bij jullie | Bij het MOZa-team, in een magazijn alleen voor jullie |
| Wat jullie zelf doen | Bouwen, draaien, beheren, berichten aanleveren | Installeren, draaien, beheren, berichten aanleveren | Berichten aanleveren, beheer via het magazijnportaal |
| Eigen FSC-aansluiting | Ja | Ja | [Ligt nog open](#open-punten) |
| Past als | jullie al een berichtensysteem hebben dat jullie willen aansluiten | jullie de berichten bij jullie zelf willen houden en een eigen platform voor containers hebben | jullie met weinig eigen techniek willen meedoen |

Bij alle drie blijven jullie verantwoordelijk voor de berichten. Jullie bepalen wat erin staat, wanneer ze verstuurd worden en hoe lang ze bewaard blijven, en jullie leveren ze aan bij het magazijn.

Bij het FBS-magazijn hoort een beheerportaal, het magazijnportaal. Het draait naast het magazijn en toont alleen gegevens van de eigen organisatie. Een beheerder kan er ook [met de hand een bericht aanleveren](#met-de-hand-aanleveren). Het is nog in ontwikkeling (zie [Open punten](#open-punten)).

### Met de hand aanleveren

Normaal levert jullie eigen systeem de berichten aan bij het magazijn. Kan dat een keer niet, of gaat het om een enkel bericht, dan doet een beheerder het in het magazijnportaal, onder *Bericht aanleveren*:

- **Invullen:** het nummer van de ontvanger (BSN, RSIN, KVK-nummer of OIN), het onderwerp en de tekst. Daarnaast, als dat nodig is, bijlagen (pdf, samen hoogstens 25 MB) en het moment waarop de ontvanger het bericht krijgt.
- **Afzender:** altijd jullie eigen organisatie.
- **Controles:** dezelfde als bij aanleveren door een systeem. Klopt er iets niet, zoals een ongeldig BSN, of ontvangt de ontvanger geen berichten van jullie, dan zegt het portaal waarom het bericht niet is aangeleverd.
- **Daarna:** het bericht staat in de Berichtenbox zoals elk ander bericht. Terughalen kan niet.
- **Wie:** alleen wie de rol beheerder heeft bij jullie magazijn. Onder *Handelingen* staat een jaar lang wie wanneer welk bericht aanleverde, zonder de ontvanger.

Voor grotere aantallen is het niet bedoeld: het gaat per bericht.

## Wat een magazijn doet in het stelsel

Een magazijn heeft twee taken in het stelsel:

1. **Berichten uitleveren en beheren** op verzoek van de Berichten Uitvraag: een lijst, één bericht, een bijlage, de leesstatus of map bijwerken, en verwijderen.
2. **Nieuwe berichten melden:** altijd aan de Berichten Uitvraag (zodat een open berichtenbox het meteen toont), en aan de Notificatie Service als de ontvanger volgens de Profiel Service een melding van jullie wil.

```mermaid
flowchart LR
    UIT["Berichten Uitvraag (FBS)"]
    subgraph ORG["Het magazijn van jullie organisatie"]
        MAG["Berichtenmagazijn"]
        LDV["Logboek Dataverwerkingen"]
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

| Wie | Richting | Waarvoor |
| --- | --- | --- |
| Berichten Uitvraag (FBS) | naar het magazijn | Lijst, bericht en bijlagen ophalen; status bijwerken; verwijderen |
| Aanmeld Service (onderdeel van de Berichten Uitvraag) | vanuit het magazijn | Nieuw bericht aanmelden |
| Profiel Service | vanuit het magazijn | Wil de ontvanger een melding van berichten van jullie? |
| Notificatie Service | vanuit het magazijn | Ontvanger een melding laten sturen |
| MOZa-team | eenmalig | Het magazijn opnemen in het register |
| Logboek Dataverwerkingen | vanuit het magazijn | Elke verwerking van persoonsgegevens vastleggen |

Het FBS-magazijn doet dit al. Een eigen magazijn moet het zelf kunnen; zie [Een eigen magazijn bouwen](#een-eigen-magazijn-bouwen).

## Wie wat doet

| Wat | Eigen magazijn | FBS-magazijn, zelf gehost | FBS-magazijn, door het MOZa-team gehost |
| --- | --- | --- | --- |
| De software van het magazijn | Jullie | MOZa-team, met nieuwe versies | MOZa-team, met nieuwe versies |
| Een handleiding voor installatie en beheer | Niet van toepassing | MOZa-team | Niet nodig |
| Een platform en een database | Jullie | Jullie | MOZa-team |
| Het magazijn installeren en instellen | Jullie | Jullie | MOZa-team, met jullie gegevens |
| Het magazijnportaal installeren en instellen | Niet van toepassing | Jullie | MOZa-team |
| Bewaken, storingen oplossen, back-ups maken, nieuwe versies doorvoeren | Jullie | Jullie | MOZa-team |
| Beheer via het magazijnportaal | Niet beschikbaar | Jullie | Jullie |
| De FSC-aansluiting van het magazijn | Jullie | Jullie | [Ligt nog open](#open-punten) |
| Het magazijn opnemen in het register | MOZa-team | MOZa-team | MOZa-team |
| Berichten aanleveren | Jullie | Jullie | Jullie |
| De inhoud van de berichten en de bewaartermijn | Jullie | Jullie | Jullie |
| De verwerkingen opnemen in jullie verwerkingsregister | Jullie | Jullie | Jullie |
| Een inzageverzoek beantwoorden met het logboek | Jullie | Jullie | Jullie, met gegevens van het MOZa-team |
| De ketentest | Samen | Samen | Samen |

## Stappenplan

### Eigen magazijn

Stap 3 tot en met 6 kunnen grotendeels tegelijk.

1. **Aanmelden bij het MOZa-team** met jullie OIN, de naam voor ontvangers en de keuze voor een eigen magazijn.
2. **Gegevens ontvangen:** de FSC-diensten van Profiel, Aanmeld en Notificatie, en toegang tot de testomgeving en het FSC-testnet.
3. **FSC opzetten:** een eigen FSC-peer met inway, outway, manager en controller, een certificaat van de test-CA, aansluiten op het FSC-testnet, en contracten afsluiten met de uitvraag en met Profiel, Aanmeld en Notificatie (zie [Verbinding met het stelsel](#verbinding-met-het-stelsel)).
4. **Berichten-API bouwen of aanpassen** volgens de specificatie (zie [Wat het magazijn moet aanbieden](#wat-het-magazijn-moet-aanbieden-de-berichten-api)).
5. **Profielcontrole en meldingen inbouwen** (zie [Diensten die het magazijn zelf aanroept](#diensten-die-het-magazijn-zelf-aanroept)).
6. **Logboek inrichten en het magazijn neerzetten** achter jullie FSC-inway (zie [Logboek Dataverwerkingen](#logboek-dataverwerkingen)).
7. **Melden dat jullie klaarstaan**, met de FSC-dienst van het magazijn.
8. **Ketentest:** een testontvanger kiest in het portaal voor jullie organisatie, jullie leveren een bericht aan, en het bericht verschijnt met melding in de Berichtenbox.

### FBS-magazijn, zelf gehost

Stap 3 tot en met 8 kunnen grotendeels tegelijk.

1. **Aanmelden bij het MOZa-team** met jullie OIN, de naam voor ontvangers en de keuze voor het FBS-magazijn, zelf gehost.
2. **Gegevens ontvangen:** de FSC-diensten van Profiel, Aanmeld en Notificatie, toegang tot de testomgeving en het FSC-testnet, en de versie van het magazijn om mee te beginnen.
3. **FSC opzetten:** zoals bij een eigen magazijn (zie [Verbinding met het stelsel](#verbinding-met-het-stelsel)).
4. **Platform en database klaarzetten:** een plek waar de container van het magazijn draait, en een PostgreSQL-database voor de berichten en het logboek.
5. **Het magazijn installeren en instellen:** met jullie OIN, de bewaartermijn, de verwijzingen naar jullie verwerkingsregister, en de stelseldiensten via jullie outway. Het magazijn komt achter jullie inway.
6. **Het magazijnportaal installeren en instellen**, naast het magazijn. Dat gaat met hetzelfde installatiepakket als het magazijn; de stappen staan in de [operatorhandleiding](operator-handleiding.md#het-magazijnportaal-installeren).
7. **Bewaking inrichten** met de meetgegevens en meldingsregels die bij het magazijn horen.
8. **Aanleveren inrichten** (zie [Eisen bij het FBS-magazijn](#daarnaast-bij-het-fbs-magazijn)).
9. **Melden dat jullie klaarstaan**, met de FSC-dienst van het magazijn.
10. **Ketentest**, zoals bij een eigen magazijn.

### FBS-magazijn, door het MOZa-team gehost

1. **Aanmelden bij het MOZa-team** met jullie OIN, de naam voor ontvangers en de keuze voor het FBS-magazijn, door het MOZa-team gehost.
2. **Afspraken maken** over de bewaartermijn en inzage in het logboek (zie [Eisen](#daarnaast-bij-hosten-door-het-moza-team)).
3. **Het MOZa-team zet het magazijn en het magazijnportaal neer**, met jullie gegevens, en neemt het magazijn op in het register.
4. **De verbinding voor het aanleveren inrichten**, tussen jullie en het magazijn. Hoe die eruitziet, ligt nog open (zie [Open punten](#open-punten)).
5. **Aanleveren inrichten** (zie [Eisen bij het FBS-magazijn](#daarnaast-bij-het-fbs-magazijn)).
6. **Ketentest**, zoals bij een eigen magazijn.

## Eisen

### Bij alle manieren

- **OIN.** Het nummer waarmee de overheid jullie organisatie herkent. Per OIN is er één magazijn.
- **Naam voor ontvangers.** De naam die de ondernemer bij elk bericht ziet.
- **Verwerkingsregister.** Elke organisatie houdt als verwerkingsverantwoordelijke een eigen register bij van haar verwerkingen van persoonsgegevens (AVG artikel 30). De verwerkingen van het magazijn horen daarin, en het logboek hoort bij elke regel naar de verwerking in dat register te verwijzen.
- **Bewaartermijn.** Een bericht dat de ondernemer verwijdert, verdwijnt uit de Berichtenbox, maar het magazijn bewaart het zolang jullie bewaartermijn dat vraagt. Stem de termijn af op de selectielijst die voor jullie geldt (Archiefwet).

Verwerkingsregister, bewaartermijn en inzage gaan over echte persoonsgegevens, en die gaan in de pilot niet door de keten. Hoe deze eisen in de praktijk moeten werken, ligt nog niet vast; dat verkennen we in de pilot.

### Als jullie het magazijn zelf draaien

Bij een eigen magazijn, en bij het FBS-magazijn zelf gehost:

- **Een eigen FSC-peer** (zie [Verbinding met het stelsel](#verbinding-met-het-stelsel)).
- **Bereikbaarheid.** De Berichten Uitvraag komt binnen via jullie FSC-inway; jullie leveren aan vanuit jullie eigen netwerk. Verder hoeft niemand het magazijn te bereiken.
- **Snelheid.** De Berichten Uitvraag wacht per magazijn 2 seconden op een verbinding en 10 seconden op de lijst met berichten. Is het magazijn trager, dan ziet de ondernemer "magazijn niet bereikbaar"; de berichten van andere organisaties blijven zichtbaar.
- **Versleutelde verbindingen.** Naar de database en het logboek gaan BSN's en de inhoud van berichten; die verbindingen zijn versleuteld.
- **Beheer.** Bewaken, storingen oplossen, back-ups van de database maken en certificaten vernieuwen.

### Daarnaast bij het FBS-magazijn

Zelf gehost en door het MOZa-team gehost:

- **Aanleveren.** Berichten komen in het magazijn via de aanlever-API, met jullie OIN als afzender, de ontvanger (BSN, RSIN, KvK-nummer of OIN), een onderwerp en de tekst van het bericht. De tekst is hoogstens 1 MiB; bijlagen mogen mee, elk hoogstens 25 MiB. Jullie kunnen de API aanroepen vanuit een eigen systeem, maar een koppeling met interne systemen is niet verplicht. Een enkel bericht kan ook in het magazijnportaal (zie [Met de hand aanleveren](#met-de-hand-aanleveren)).
- **Alleen jullie leveren aan.** Het magazijn controleert nog niet wie er aanlevert (zie [Open punten](#open-punten)). Zorg dat alleen jullie het punt voor aanleveren kunnen bereiken.
- **Verwijzingen naar het verwerkingsregister.** Het magazijn verwerkt persoonsgegevens bij vijf activiteiten: aanleveren, ophalen, beheren (status bijwerken en verwijderen), een nieuw bericht melden, en definitief wissen. Het logboek legt er vier vast en verwijst bij elke regel naar de verwerking; het definitief wissen staat nog alleen in de applicatielog. Voor aanleveren en melden stellen jullie in naar welke regel in jullie register die verwijzing wijst; ophalen, beheren en wissen hebben nog een vaste aanduiding (zie [Open punten](#open-punten)).
- **Bewaartermijn.** Standaard bewaart het magazijn een verwijderd bericht nog zeven jaar.
- **Inzage.** Het logboek legt per ontvanger vast wat er met zijn gegevens is gebeurd, op het definitief wissen na. Inzage komt naar verwachting in het magazijnportaal ([#1494](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1494)).

### Daarnaast bij zelf hosten

- **Een platform voor containers.** Het magazijn is één container. Voor Kubernetes levert het MOZa-team een installatiepakket (een Helm-chart), ook voor het magazijnportaal; op een ander platform richten jullie de container zelf in volgens de handleiding voor beheer.
- **Keycloak, voor het magazijnportaal.** Gebruikers loggen in bij jullie eigen Keycloak, en de rollen staan daar ook. Zonder start het portaal niet; het magazijn werkt wel zonder portaal.
- **PostgreSQL.** Het magazijn werkt nu alleen met PostgreSQL: één database voor de berichten en het logboek. Willen jullie een andere database gebruiken, meld dat dan bij het MOZa-team, zodat het die ook kan gaan ondersteunen.
- **Afgeschermd netwerk voor het magazijn.** Met de Helm-chart ontvangt het magazijn zijn verkeer onversleuteld van een toegangspunt ervoor. Ook daar gaan BSN's en berichten overheen, dus het netwerk daartussen moet afgeschermd zijn.
- **Bewaking.** Het magazijn levert meetgegevens in het formaat van Prometheus, achter een eigen toegangssleutel. Het MOZa-team levert er dashboards en meldingsregels bij.
- **Nieuwe versies** van het magazijn doorvoeren.

### Daarnaast bij hosten door het MOZa-team

- **Inzage in het logboek.** Het logboek staat bij het MOZa-team. Inzage gaat naar verwachting via het magazijnportaal; tot dat kan, spreken jullie af hoe jullie de gegevens voor een inzageverzoek krijgen.
- **Een verbinding voor het aanleveren**, afgeschermd. Hoe die eruitziet, ligt nog open.

## Een eigen magazijn bouwen

Dit deel is voor de ontwikkelaars van een organisatie die een eigen magazijn bouwt of aanpast.

### Wat het magazijn moet aanbieden: de Berichten-API

Het magazijn biedt de Berichten Uitvraag de operaties onder de tag `Berichten` uit de [OpenAPI-specificatie van het berichtenmagazijn](../services/berichtenmagazijn/src/main/resources/openapi/berichtenmagazijn-api.yaml): berichtenlijst, één bericht, bijlage, status bijwerken en verwijderen. Die specificatie is het contract, inclusief velden, grenzen en foutantwoorden; de uitvraag roept elk magazijn op dezelfde manier aan. Daarnaast volgt de API de [NL API Design Rules](https://gitdocumentatie.logius.nl/publicatie/api/adr/).

Wat niet in de specificatie staat, maar wel van het magazijn verwacht wordt:

- **Vaste sortering:** nieuwste eerst, met een tweede sorteersleutel voor berichten met hetzelfde tijdstip. Anders staat bij doorbladeren een bericht op twee pagina's of op geen. De uitvraag haalt per magazijn maximaal 500 berichten op.
- **Snelheid:** zie [Als jullie het magazijn zelf draaien](#als-jullie-het-magazijn-zelf-draaien).
- **Verwijderen:** het bericht verdwijnt voor de ontvanger, maar jullie bewaren het zolang jullie bewaartermijn dat vraagt.

Hoe berichten in het magazijn komen, regelen jullie intern.

### Diensten die het magazijn zelf aanroept

Het magazijn meldt elk nieuw bericht aan het stelsel. Een bericht staat altijd in het magazijn; de Profiel Service bepaalt alleen of de ontvanger er een melding van krijgt.

| Dienst | Wanneer | Documentatie |
| --- | --- | --- |
| Aanmeld Service (onderdeel van de Berichten Uitvraag) | Altijd, bij elk nieuw bericht | [Specificatie](../services/berichtenuitvraag/src/main/resources/openapi/berichtenuitvraag-api.yaml), operatie `meldBerichtAan` |
| Profiel Service | Voordat het magazijn een melding laat sturen | [Profiel Service](https://github.com/MinBZK/moza-profiel-service) ([specificatie](https://github.com/MinBZK/moza-profiel-service/blob/main/src/main/resources/META-INF/openapi.yaml)) |
| Notificatie Service | Alleen als de ontvanger volgens de Profiel Service een melding wil | Volgt; in de pilot vangt een testdienst de meldingen op |

De melding aan Aanmeld en Notificatie is een CloudEvent volgens het [NL GOV CloudEvents-profiel](https://vng-realisatie.github.io/NL-GOV-profile-for-CloudEvents/); de velden staan in de specificatie van de Aanmeld Service (schema `CloudEvent`).

Wat niet in de specificaties staat, maar wel van het magazijn verwacht wordt:

- **Wanneer de ontvanger een melding wil:** de Profiel Service kent een voorkeur `OntvangViaBerichtenbox` met waarde `true` met jullie OIN in de scope. Zonder profiel of zonder die voorkeur: geen melding, het bericht blijft beschikbaar.
- **Publicatietijdstip:** heeft een bericht een publicatietijdstip in de toekomst, meld het dan pas als dat tijdstip bereikt is.
- **Betrouwbaar afleveren:** herhaal een mislukte aflevering (of een onbereikbare Profiel Service) met oplopende wachttijd. Een herhaalde poging draagt hetzelfde event-`id`, zodat de Aanmeld Service ontdubbelt. Mislukt een aflevering definitief, dan verschijnt het bericht alsnog bij het volgende bezoek aan de berichtenbox, alleen zonder melding.

### Logboek Dataverwerkingen

In de pilot verkennen we het [Logboek Dataverwerkingen](https://logius-standaarden.github.io/logboek-dataverwerkingen/) (LDV) over de hele keten, dus ook in het magazijn. Het magazijn legt elke verwerking van persoonsgegevens vast in een eigen logboek: uitleveren, status wijzigen, verwijderen, de Profiel Service raadplegen en een melding doorgeven.

- **Over organisaties heen:** neem de W3C Trace Context (`traceparent`) van inkomende verzoeken over en geef hem mee bij uitgaande. Zo is een verwerking te volgen van de uitvraag tot in het magazijn.
- **Voorbeeld:** het FBS-magazijn gebruikt hiervoor de [LDV-implementatie in deze repository](../services/berichtenmagazijn); de [operator-handleiding](operator-handleiding.md#uitkomst-van-een-verwerking-in-het-logboek) beschrijft hoe het de uitkomst van een verwerking vastlegt.

## Verbinding met het stelsel

Een magazijn verbindt via [FSC](https://fsc-standaard.nl/) (Federated Service Connectivity) met het stelsel; de testomgeving van het FBS werkt al zo.

Voor elke verbinding staat een contract dat beide kanten ondertekenen. Een organisatie die haar magazijn zelf draait, heeft daarvoor een eigen FSC-peer en sluit aan op het [FSC-testnet](https://github.com/MinBZK/moza-fsc-testnet), met een gedeelde directory en een certificaat van de test-CA. Voor het magazijn betekent dat:

- een **inway** voor het magazijn, waarlangs de uitvraag binnenkomt;
- een **outway** waarlangs het magazijn de Profiel Service, de Aanmeld Service en de Notificatie Service aanroept;
- een **manager** en een **controller** om contracten af te sluiten met de uitvraag en de andere diensten.

De FSC-opstelling van het FBS-magazijn is een uitgewerkt voorbeeld ([`demo/environment`](../demo/environment), peer `magazijn-a`).

## Opname in het register

Het MOZa-team neemt jullie organisatie op in het register; daarna bevraagt de Berichten Uitvraag het magazijn voor elke ontvanger die voor jullie gekozen heeft.

| Gegeven | Voorbeeld | Toelichting |
| --- | --- | --- |
| OIN | `00000001234567890000` | Het nummer waarmee de overheid jullie organisatie herkent. Per OIN is er precies één magazijn |
| Naam | `Gemeente Voorbeeld` | De naam die de ontvanger bij elk bericht ziet |
| FSC-dienst van het magazijn | peer `00000001234567890000`, dienst `berichtenmagazijn` | De dienst op de inway. De uitvraag sluit er een contract mee en bereikt het magazijn via haar eigen outway; het adres van het magazijn staat in dat contract, niet in het register |

Bij hosten door het MOZa-team regelt het MOZa-team deze gegevens met jullie.

## Inspanning

De omvang hangt vooral af van de manier. Hieronder staat welk werk er is en welke kennis jullie nodig hebben, eenmalig en doorlopend.

| | Eigen magazijn | FBS-magazijn, zelf gehost | FBS-magazijn, door het MOZa-team gehost |
| --- | --- | --- | --- |
| **Eenmalig** | Een FSC-peer opzetten en contracten afsluiten. De Berichten-API bouwen of aanpassen, de profielcontrole en meldingen inbouwen, en het logboek inrichten. Het magazijn neerzetten. Verwerkingsregister en bewaartermijn regelen. De inhoud van de berichten bepalen. Testen. | Een FSC-peer opzetten en contracten afsluiten. Een platform en database inrichten, en het magazijn en het magazijnportaal installeren en instellen. Het aanleveren inrichten. Verwerkingsregister en bewaartermijn regelen. De inhoud van de berichten bepalen. Testen. | Het aanleveren inrichten. Verwerkingsregister en bewaartermijn regelen. De inhoud van de berichten bepalen. Testen. Mogelijk een FSC-aansluiting, afhankelijk van de inrichting. |
| **Doorlopend** | Het magazijn bijwerken als het stelsel verandert. Bewaken en storingen oplossen. Back-ups. Certificaten vernieuwen. | Bewaken en storingen oplossen. Back-ups. Nieuwe versies van het magazijn doorvoeren. Certificaten vernieuwen. Het aanleveren onderhouden. | Het aanleveren onderhouden. Beheer via het magazijnportaal. |
| **Wie** | Ontwikkelaars, platformbeheer, FSC-beheer, privacy en informatiebeveiliging, en wie de berichten opstelt | Platformbeheer, FSC-beheer, een ontwikkelaar voor het aanleveren, privacy en informatiebeveiliging, en wie de berichten opstelt | Een ontwikkelaar voor het aanleveren, privacy en informatiebeveiliging, en wie de berichten opstelt |

## Open punten

Een paar onderdelen liggen nog niet vast. Per punt staat wat het betekent voor een organisatie die nu meedoet.

### Voor alle manieren

- **Authenticatie en autorisatie over de keten** ([#552](https://github.com/MinBZK/MijnOverheidZakelijk/issues/552)), zoals PKIoverheid-certificaten en AuthZEN. Het FBS-magazijn controleert nog niet wie er aanlevert, en ook niet of de afzender jullie eigen organisatie is ([#1587](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1587)). *Gevolg:* het afschermen van het aanleveren ligt bij het netwerk. Zodra er een oplossing is, vraagt die mogelijk werk aan het magazijn of aan het aanleveren.
- **Inloggen en machtigen van ondernemers** ([#1768](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1768), [#1790](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1790)). Hoe een medewerker met eHerkenning namens een onderneming berichten leest, ligt nog niet vast. *Gevolg:* geen werk aan het magazijn, wel een open vraag over wie jullie berichten aan een onderneming kan lezen.
- **De Notificatie Service.** De definitieve dienst en zijn adres volgen; in de pilot vangt een testdienst de meldingen op. *Gevolg:* in de pilot krijgen ondernemers geen echte melding.
- **Stelselafspraken en aansluitvoorwaarden.** De aansluitvoorwaarden van Logius zijn het uitgangspunt, maar moeten voor dit stelsel nog worden vastgelegd. Ook een vaste toets of een magazijn de afspraken volgt, bestaat nog niet. *Gevolg:* de eisen in deze handleiding kunnen nog veranderen.
- **Opname in het register** ([#1484](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1484)). Het MOZa-team werkt het register bij met een nieuwe uitrol van de Berichten Uitvraag. *Gevolg:* reken op een vaste afspraak voor het moment van opname, niet op directe self-service.

### Bij het FBS-magazijn

- **Het magazijnportaal** ([#1366](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1366), [#1368](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1368)) is in ontwikkeling. Nu toont het de lopende meldingen, de publicatie-wachtrij, of de diensten bereikbaar zijn die het magazijn aanroept, of verwijderde berichten op tijd definitief gewist worden, en de aansluiting van jullie magazijn: de inschrijving in het stelseldocument, de FSC-contracten, de certificaten en de beveiligingen die uit staan. Een beheerder kan er met de hand een bericht aanleveren. Het toont ook de gevallen waarin het logboek mogelijk niet klopt en die jullie met de hand moeten herstellen. Het houdt een jaar bij welke beheerder iets veranderde. Inzage in het logboek zit er nog niet in. *Gevolg:* een inzageverzoek gaat voorlopig buiten het portaal om.
- **Verwijzingen naar het verwerkingsregister** ([#1910](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1910)). Alleen voor aanleveren en melden is in te stellen naar welke regel in jullie register het logboek verwijst. Ophalen, beheren en definitief wissen hebben een vaste aanduiding van het FBS, zoals `urn:nl:moz:fbs:verwerkingsactiviteit:berichtenmagazijn:ophalen`. Hoe de verwijzing naar het register van een organisatie in de praktijk moet werken, ligt nog niet vast. *Gevolg:* die regels in het logboek verwijzen niet naar jullie eigen register. Omdat er in de pilot alleen testgegevens door de keten gaan, vraagt dat nu niets van jullie.
- **Definitief wissen in het logboek** ([#549](https://github.com/MinBZK/MijnOverheidZakelijk/issues/549)). Het magazijn legt het definitief wissen van een bericht vast in zijn applicatielog, niet in het Logboek Dataverwerkingen. *Gevolg:* een inzageverzoek vindt het wissen niet in het logboek, en de applicatielog noemt wel het bericht, maar niet de ontvanger.
- **Versies bij zelf hosten.** Er zijn nog geen genummerde versies: bij elke wijziging komt er een nieuwe versie van de container. Ook ligt nog niet vast hoe het MOZa-team nieuwe versies en beveiligingsupdates aankondigt, en hoe lang het een versie ondersteunt. *Gevolg:* spreek bij het aanmelden af met welke versie jullie beginnen, en hoe jullie van een nieuwe versie horen.
- **De FSC-aansluiting bij hosten door het MOZa-team** ([#995](https://github.com/MinBZK/MijnOverheidZakelijk/issues/995)). Er zijn twee mogelijkheden. Bij de eerste staat de FSC-aansluiting bij jullie, en loopt elk ophaalverzoek over het netwerk van jullie naar het magazijn bij het MOZa-team. Bij de tweede krijgt het gehoste magazijn een eigen OIN, met de FSC-aansluiting ernaast. *Gevolg:* bij de eerste hebben jullie een eigen FSC-peer nodig en een snelle, afgeschermde verbinding naar het magazijn. Bij de tweede vragen jullie een extra OIN aan, en is nog de vraag welke organisatie de ondernemer dan als afzender ziet.

## Technische verwijzingen

Voor architecten, ontwikkelaars en beheerders:

- **Specificaties:** de [OpenAPI-specificatie van het berichtenmagazijn](../services/berichtenmagazijn/src/main/resources/openapi/berichtenmagazijn-api.yaml), met de Berichten-API (tag `Berichten`) en het aanleveren (operatie `leverBerichtAan`, `POST /api/v1/aanleveringen`), en die van de [Berichten Uitvraag](../services/berichtenuitvraag/src/main/resources/openapi/berichtenuitvraag-api.yaml), met de Aanmeld Service.
- **Het FBS-magazijn instellen en beheren:** de [operatorhandleiding van het magazijn](operator-handleiding.md), met de verplichte instellingen, het logboek, de meetgegevens en de meldingen. De meetgegevens en de toegangssleutel staan in [`operations/meetgegevens.md`](operations/meetgegevens.md).
- **Het FBS-magazijn installeren op Kubernetes:** de Helm-chart [`charts/fbs-dienst`](../charts/README.md), met de instellingen voor het magazijn in [`diensten/berichtenmagazijn.yaml`](../charts/fbs-dienst/diensten/berichtenmagazijn.yaml). Het image is `ghcr.io/minbzk/fbs-berichtenmagazijn`, met een tag per wijziging (`main-<sha7>`). Het portaal is `ghcr.io/minbzk/fbs-magazijnportaal`, met [`diensten/magazijnportaal.yaml`](../charts/fbs-dienst/diensten/magazijnportaal.yaml) en de stappen in de [operatorhandleiding](operator-handleiding.md#het-magazijnportaal-installeren).
- **Bewaking:** het dashboard [`beheer/dashboards/berichtenmagazijn.json`](../beheer/dashboards/berichtenmagazijn.json) en de meldingsregels [`beheer/meldingen/berichtenmagazijn.yml`](../beheer/meldingen/berichtenmagazijn.yml).
- **FSC:** de opstelling van het magazijn in [`demo/environment`](../demo/environment), peer `magazijn-a`, en de stand per verbinding op de pagina [PoC-afwijkingen](architecture/workspace-docs/03-poc-afwijkingen.md#deels-gerealiseerd-de-fsc-transportlaag).
- **Licentie:** de software van het FBS-magazijn is open source, onder de [EUPL-1.2](../LICENSE).
