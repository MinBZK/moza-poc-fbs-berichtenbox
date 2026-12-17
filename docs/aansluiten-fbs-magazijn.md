# Aansluiten op het FBS met het FBS-magazijn

In de pilot van het [Federatief Berichtenstelsel](https://www.logius.nl/onze-dienstverlening/interactie/federatief-berichten-stelsel) (FBS) verkennen overheidsorganisaties samen hoe berichten aan ondernemers via MijnOverheid Zakelijk kunnen lopen zonder centrale opslag. Elke organisatie bewaart haar berichten in een eigen berichtenmagazijn; de ondernemer ziet ze samen in de Berichtenbox. Het stelsel is nog sterk aan verandering onderhevig.

Een organisatie hoeft dat magazijn niet zelf te bouwen. Het MOZa-team ontwikkelt een berichtenmagazijn, het FBS-magazijn, waarin de afspraken van het stelsel al zijn ingebouwd. Jullie kunnen het zelf hosten, of het MOZa-team host het voor jullie. Deze handleiding beschrijft voor beide wat er voor jullie overblijft: de stappen, de eisen, de inspanning en wat nog open ligt. Ze is bedoeld voor wie een voorstel voor deelname voorbereidt of beoordeelt, zoals beleid, management en architecten. De technische verwijzingen staan onderaan.

Bouwen jullie liever een eigen magazijn, of hebben jullie er al een? Lees dan [Aansluiten met een eigen berichtenmagazijn](aansluiten-eigen-magazijn.md).

Vragen over deze handleiding of over aansluiten: [mijnoverheidzakelijk.nl/contact](https://mijnoverheidzakelijk.nl/contact/).

## De pilot

De ondernemer opent de Berichtenbox in het portaal van MijnOverheid Zakelijk. De Berichten Uitvraag haalt dan bij elk magazijn de berichten op van de organisaties die de ondernemer heeft gekozen, en toont ze samen. Een nieuw bericht meldt het magazijn aan de Berichten Uitvraag; wil de ondernemer een melding, dan stuurt de Notificatie Service die. Welke melding de ondernemer wil, houdt de Profiel Service bij. Het MOZa-team houdt een register bij met per organisatie één magazijn, herkend aan haar OIN. De verbindingen tussen de organisaties lopen via [FSC](https://fsc-standaard.nl/), en elke verwerking van persoonsgegevens komt in een Logboek Dataverwerkingen.

De pilot draait op de testomgeving van het FBS en op het [FSC-testnet](https://github.com/MinBZK/moza-fsc-testnet), met certificaten van een test-CA.

Wat deelname oplevert:

- **Voor jullie ondernemers:** jullie berichten staan in de Berichtenbox naast die van andere organisaties, met een melding als ze dat willen.
- **Voor jullie organisatie:** ervaring met een berichtenstelsel zonder centrale opslag, voordat de afspraken in het stelsel vastliggen. Jullie berichten blijven in een magazijn dat alleen voor jullie organisatie is.

## Drie manieren om mee te doen

| | Eigen magazijn | FBS-magazijn, zelf gehost | FBS-magazijn, door het MOZa-team gehost |
| --- | --- | --- | --- |
| Wie bouwt het magazijn | Jullie | Het MOZa-team | Het MOZa-team |
| Wie draait en beheert het | Jullie | Jullie | Het MOZa-team |
| Waar staan de berichten | Bij jullie | Bij jullie | Bij het MOZa-team, in een magazijn alleen voor jullie |
| Wat jullie zelf doen | Bouwen, draaien, beheren, berichten aanleveren | Installeren, draaien, beheren, berichten aanleveren | Berichten aanleveren |
| Eigen FSC-aansluiting | Ja | Ja | Ligt nog open |
| Past als | jullie al een berichtensysteem hebben dat jullie willen aansluiten | jullie de berichten bij jullie zelf willen houden en een eigen platform voor containers hebben | jullie met weinig eigen techniek willen meedoen |

Bij alle drie blijven jullie verantwoordelijk voor de berichten. Jullie bepalen wat erin staat, wanneer ze verstuurd worden en hoe lang ze bewaard blijven, en jullie systemen leveren ze aan bij het magazijn.

## Wat het MOZa-team levert en wat jullie doen

| Wat | Zelf gehost | Door het MOZa-team gehost |
| --- | --- | --- |
| De software van het magazijn, met nieuwe versies | MOZa-team | MOZa-team |
| Een handleiding voor installatie en beheer | MOZa-team | Niet nodig |
| Een platform en een database | Jullie | MOZa-team |
| Het magazijn installeren en instellen | Jullie | MOZa-team, met jullie gegevens |
| Bewaken, storingen oplossen, back-ups maken, nieuwe versies doorvoeren | Jullie | MOZa-team |
| De FSC-aansluiting van het magazijn | Jullie | Ligt nog open (zie *Open punten*) |
| Het magazijn opnemen in het register | MOZa-team | MOZa-team |
| Berichten aanleveren vanuit jullie eigen systemen | Jullie | Jullie |
| De inhoud van de berichten en de bewaartermijn | Jullie | Jullie |
| De verwerkingen opnemen in jullie verwerkingsregister | Jullie | Jullie |
| Een inzageverzoek beantwoorden met het logboek | Jullie | Jullie, met gegevens van het MOZa-team |
| De ketentest | Samen | Samen |

Het magazijn doet wat het stelsel van elk magazijn vraagt. Het levert berichten uit aan de Berichten Uitvraag, meldt nieuwe berichten, vraagt de Profiel Service of de ontvanger een melding wil, en legt elke verwerking vast in het logboek. Dat werk, dat bij een eigen magazijn het meeste bouwen vraagt, vervalt voor jullie.

## Stappenplan bij zelf hosten

Stap 3 tot en met 7 kunnen grotendeels tegelijk.

1. **Aanmelden bij het MOZa-team** met jullie OIN, de naam voor ontvangers en de keuze voor het FBS-magazijn, zelf gehost.
2. **Gegevens ontvangen:** de FSC-diensten van Profiel, Aanmeld en Notificatie, toegang tot de testomgeving en het FSC-testnet, en de versie van het magazijn om mee te beginnen.
3. **FSC opzetten:** een eigen FSC-peer met inway, outway, manager en controller, een certificaat van de test-CA, en contracten met de Berichten Uitvraag en met Profiel, Aanmeld en Notificatie. Dit is dezelfde stap als bij een eigen magazijn; zie [Verbinding met het stelsel](aansluiten-eigen-magazijn.md#verbinding-met-het-stelsel).
4. **Platform en database klaarzetten:** een plek waar de container van het magazijn draait, en een PostgreSQL-database voor de berichten en het logboek.
5. **Het magazijn installeren en instellen:** met jullie OIN, de bewaartermijn, de verwijzingen naar jullie verwerkingsregister, en de stelseldiensten via jullie outway. Het magazijn komt achter jullie inway.
6. **Bewaking inrichten** met de meetgegevens en meldingsregels die bij het magazijn horen.
7. **Aanleveren inbouwen:** jullie eigen systeem levert berichten aan bij het magazijn.
8. **Melden dat jullie klaarstaan**, met de FSC-dienst van het magazijn. Het MOZa-team neemt het magazijn op in het register.
9. **Ketentest:** een testontvanger kiest in het portaal voor jullie organisatie, jullie leveren een bericht aan, en het bericht verschijnt met melding in de Berichtenbox.

## Stappenplan bij hosten door het MOZa-team

1. **Aanmelden bij het MOZa-team** met jullie OIN, de naam voor ontvangers en de keuze voor het FBS-magazijn, door het MOZa-team gehost.
2. **Afspraken maken** over de verwerking namens jullie, de bewaartermijn en inzage in het logboek (zie *Eisen*).
3. **Het MOZa-team zet het magazijn neer**, met jullie gegevens, en neemt het op in het register.
4. **De verbinding voor het aanleveren inrichten**, tussen jullie systemen en het magazijn. Hoe die eruitziet, ligt nog open (zie *Open punten*).
5. **Aanleveren inbouwen:** jullie eigen systeem levert berichten aan bij het magazijn.
6. **Ketentest**, zoals bij zelf hosten.

## Eisen

### Bij beide manieren

- **OIN.** Het nummer waarmee de overheid jullie organisatie herkent. Per OIN is er één magazijn.
- **Naam voor ontvangers.** De naam die de ondernemer bij elk bericht ziet.
- **Aanleveren.** Jullie systeem levert elk bericht aan met jullie OIN als afzender, de ontvanger (BSN, RSIN, KvK-nummer of OIN), een onderwerp en de tekst van het bericht. De tekst is hoogstens 1 MiB; bijlagen mogen mee, elk hoogstens 25 MiB. Met een publicatietijdstip in de toekomst krijgt de ondernemer pas op dat moment een melding; in de Berichtenbox staat het bericht al eerder.
- **Alleen jullie eigen systemen leveren aan.** Het magazijn controleert nog niet wie er aanlevert (zie *Open punten*). Zorg dat alleen jullie eigen systemen het punt voor aanleveren kunnen bereiken.
- **Verwerkingsregister.** Het magazijn verwerkt persoonsgegevens bij vijf activiteiten: aanleveren, ophalen, beheren (status bijwerken en verwijderen), een nieuw bericht melden, en definitief wissen. Die verwerkingen horen in jullie verwerkingsregister (AVG artikel 30). Het logboek legt er vier vast en verwijst bij elke regel naar de verwerking; het definitief wissen staat nog alleen in de applicatielog. Voor aanleveren en melden stellen jullie in naar welke regel in jullie register die verwijzing wijst; ophalen, beheren en wissen hebben nog een vaste aanduiding (zie *Open punten*).
- **Bewaartermijn.** Een bericht dat de ondernemer verwijdert, verdwijnt uit de Berichtenbox, maar het magazijn bewaart het tot de bewaartermijn is verstreken. Standaard is dat zeven jaar na het verwijderen. Stem de termijn af op de selectielijst die voor jullie geldt (Archiefwet).
- **Inzage.** Het logboek legt per ontvanger vast wat er met zijn gegevens is gebeurd, op het definitief wissen na. Jullie gebruiken het om een inzageverzoek te beantwoorden.

### Daarnaast bij zelf hosten

- **Een platform voor containers.** Het magazijn is één container. Voor Kubernetes levert het MOZa-team een installatiepakket (een Helm-chart); op een ander platform richten jullie de container zelf in volgens de handleiding voor beheer.
- **PostgreSQL.** Eén database voor de berichten en het logboek.
- **Versleutelde verbindingen.** Naar de database en het logboek gaan BSN's en de inhoud van berichten; die verbindingen zijn versleuteld. Met de Helm-chart ontvangt het magazijn zijn verkeer onversleuteld van een toegangspunt ervoor; ook daar gaan BSN's en berichten overheen, dus het netwerk daartussen moet afgeschermd zijn.
- **Bereikbaarheid.** De Berichten Uitvraag komt binnen via jullie FSC-inway; jullie systemen leveren aan vanuit jullie eigen netwerk. Verder hoeft niemand het magazijn te bereiken.
- **Snelheid.** De Berichten Uitvraag wacht per magazijn 2 seconden op een verbinding en 10 seconden op de lijst met berichten. Is het magazijn trager, dan ziet de ondernemer "magazijn niet bereikbaar"; de berichten van andere organisaties blijven zichtbaar.
- **Bewaking.** Het magazijn levert meetgegevens in het formaat van Prometheus, achter een eigen toegangssleutel. Het MOZa-team levert er dashboards en meldingsregels bij.
- **Beheer.** Back-ups van de database, het vernieuwen van certificaten, en het doorvoeren van nieuwe versies van het magazijn.

### Daarnaast bij hosten door het MOZa-team

- **Verwerking namens jullie.** Het MOZa-team bewaart en verwerkt de berichten namens jullie. Daarvoor zijn afspraken nodig tussen jullie als verwerkingsverantwoordelijke en het MOZa-team als verwerker (AVG artikel 28), onder meer over beveiliging, datalekken en de bewaartermijn.
- **Inzage in het logboek.** Het logboek staat bij het MOZa-team. Spreek af hoe jullie de gegevens krijgen die jullie voor een inzageverzoek nodig hebben.
- **Een verbinding voor het aanleveren.** Tussen jullie systemen en het magazijn, afgeschermd. Hoe die eruitziet, ligt nog open.

## Inspanning

De omvang hangt vooral af van de manier. Hieronder staat welke kennis jullie nodig hebben, eenmalig en doorlopend.

| | Zelf gehost | Door het MOZa-team gehost |
| --- | --- | --- |
| **Eenmalig** | Een FSC-peer opzetten en contracten afsluiten. Een platform en database inrichten, en het magazijn installeren en instellen. Het eigen systeem laten aanleveren. Verwerkingsregister en bewaartermijn regelen. De inhoud van de berichten bepalen. Testen. | Het eigen systeem laten aanleveren. Verwerkingsregister, bewaartermijn en de afspraken met het MOZa-team als verwerker regelen. De inhoud van de berichten bepalen. Testen. Mogelijk een FSC-aansluiting, afhankelijk van de inrichting. |
| **Doorlopend** | Bewaken en storingen oplossen. Back-ups. Nieuwe versies van het magazijn doorvoeren. Certificaten vernieuwen. De koppeling voor het aanleveren onderhouden. | De koppeling voor het aanleveren onderhouden. |
| **Wie** | Platformbeheer, FSC-beheer, een ontwikkelaar voor het aanleveren, privacy en informatiebeveiliging, en wie de berichten opstelt | Een ontwikkelaar voor het aanleveren, privacy en informatiebeveiliging, en wie de berichten opstelt |

Ten opzichte van een eigen magazijn vervalt bij beide manieren het bouwen: de API voor de Berichten Uitvraag, de meldingen van nieuwe berichten en het logboek.

## Wat per organisatie verschilt

- De OIN en de naam voor ontvangers.
- De gekozen manier.
- Het systeem dat de berichten aanlevert, en hoe het bij het magazijn komt.
- Bij zelf hosten: het platform en de database.
- De bewaartermijn, volgens de selectielijst van de organisatie.
- De verwijzingen naar het eigen verwerkingsregister.

## Open punten

Een paar onderdelen liggen nog niet vast. Per punt staat wat het betekent voor een organisatie die nu meedoet.

- **Authenticatie en autorisatie over de keten** ([#552](https://github.com/MinBZK/MijnOverheidZakelijk/issues/552)), zoals PKIoverheid-certificaten en AuthZEN. Het magazijn controleert nog niet wie er aanlevert, en ook niet of de afzender jullie eigen organisatie is ([#1587](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1587)). *Gevolg:* het afschermen van het aanleveren ligt bij het netwerk. Zodra er een oplossing is, vraagt die mogelijk een aanpassing aan jullie aanleverende systeem.
- **Inloggen en machtigen van ondernemers** ([#1768](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1768), [#1790](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1790)). Hoe een medewerker met eHerkenning namens een onderneming berichten leest, ligt nog niet vast. *Gevolg:* geen werk aan het magazijn, wel een open vraag over wie jullie berichten aan een onderneming kan lezen.
- **De Notificatie Service.** De definitieve dienst en zijn adres volgen; in de pilot vangt een testdienst de meldingen op. *Gevolg:* in de pilot krijgen ondernemers geen echte melding.
- **Stelselafspraken en aansluitvoorwaarden.** De aansluitvoorwaarden van Logius zijn het uitgangspunt, maar moeten voor dit stelsel nog worden vastgelegd. *Gevolg:* de eisen in deze handleiding kunnen nog veranderen.
- **Opname in het register** ([#1484](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1484)). Het MOZa-team werkt het register bij met een nieuwe uitrol van de Berichten Uitvraag. *Gevolg:* reken op een vaste afspraak voor het moment van opname, niet op directe self-service.
- **Hosten door het MOZa-team.** Of het MOZa-team magazijnen host buiten de pilot, waar en voor hoe lang, bepaalt de opdrachtgever. Ook de afspraken met het MOZa-team als verwerker moeten nog worden opgesteld. *Gevolg:* deze manier staat open voor de pilot; reken er nog niet op voor daarna.
- **De FSC-aansluiting bij hosten door het MOZa-team** ([#995](https://github.com/MinBZK/MijnOverheidZakelijk/issues/995)). Er zijn twee mogelijkheden. Bij de eerste staat de FSC-aansluiting bij jullie, en loopt elk ophaalverzoek over het netwerk van jullie naar het magazijn bij het MOZa-team. Bij de tweede krijgt het gehoste magazijn een eigen OIN, met de FSC-aansluiting ernaast. *Gevolg:* bij de eerste hebben jullie een eigen FSC-peer nodig en een snelle, afgeschermde verbinding naar het magazijn. Bij de tweede vragen jullie een extra OIN aan, en is nog de vraag welke organisatie de ondernemer dan als afzender ziet.
- **Verwijzingen naar het verwerkingsregister** ([#1910](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1910)). Alleen voor aanleveren en melden is in te stellen naar welke regel in jullie register het logboek verwijst. Ophalen, beheren en definitief wissen hebben een vaste aanduiding van het FBS, zoals `urn:nl:moz:fbs:verwerkingsactiviteit:berichtenmagazijn:ophalen`. *Gevolg:* die regels in het logboek verwijzen niet naar jullie eigen register. Leg zelf vast welke regel in jullie register bij elke vaste aanduiding hoort, zodat een inzageverzoek of controle de verwerking kan terugvinden.
- **Definitief wissen in het logboek** ([#549](https://github.com/MinBZK/MijnOverheidZakelijk/issues/549)). Het magazijn legt het definitief wissen van een bericht vast in zijn applicatielog, niet in het Logboek Dataverwerkingen. *Gevolg:* een inzageverzoek vindt het wissen niet in het logboek, en de applicatielog noemt wel het bericht, maar niet de ontvanger.
- **Versies bij zelf hosten.** Er zijn nog geen genummerde versies: bij elke wijziging komt er een nieuwe versie van de container. Ook ligt nog niet vast hoe het MOZa-team nieuwe versies en beveiligingsupdates aankondigt, en hoe lang het een versie ondersteunt. *Gevolg:* spreek bij het aanmelden af met welke versie jullie beginnen, en hoe jullie van een nieuwe versie horen.

## Technische verwijzingen

Voor architecten en beheerders:

- **Aanleveren:** de [OpenAPI-specificatie van het berichtenmagazijn](../services/berichtenmagazijn/src/main/resources/openapi/berichtenmagazijn-api.yaml), operatie `leverBerichtAan` (`POST /api/v1/aanleveringen`).
- **Instellen en beheren:** de [operatorhandleiding van het magazijn](operator-handleiding.md), met de verplichte instellingen, het logboek, de meetgegevens en de meldingen. De meetgegevens en de toegangssleutel staan in [`operations/meetgegevens.md`](operations/meetgegevens.md).
- **Installeren op Kubernetes:** de Helm-chart [`charts/fbs-dienst`](../charts/README.md), met de instellingen voor het magazijn in [`diensten/berichtenmagazijn.yaml`](../charts/fbs-dienst/diensten/berichtenmagazijn.yaml). Het image is `ghcr.io/minbzk/fbs-berichtenmagazijn`, met een tag per wijziging (`main-<sha7>`).
- **Bewaking:** het dashboard [`beheer/dashboards/berichtenmagazijn.json`](../beheer/dashboards/berichtenmagazijn.json) en de meldingsregels [`beheer/meldingen/berichtenmagazijn.yml`](../beheer/meldingen/berichtenmagazijn.yml).
- **FSC:** de opstelling van het magazijn in [`demo/environment`](../demo/environment), peer `magazijn-a`, en de stand per verbinding op de pagina [PoC-afwijkingen](architecture/workspace-docs/03-poc-afwijkingen.md#deels-gerealiseerd-de-fsc-transportlaag).
- **Licentie:** de software is open source, onder de [EUPL-1.2](../LICENSE).
