# Het magazijnregister beheren zonder nieuwe uitrol

**Status:** Voorstel, nog niet besloten

Waar de lijst van aangesloten magazijnen staat, hoe een wijziging doorwerkt, en hoe het beheer
voorlopig is afgeschermd. Uitzoekwerk voor MinBZK/MijnOverheidZakelijk#1484; het bouwen is #1485. Er is
nog niets van gebouwd: tot die tijd is het register configuratie van beide diensten.

De drie keuzes hieronder hebben op 30 december 2026 de voorkeur van de opdrachtgever en worden nog aan een
collega voorgelegd. De uitwerking eronder is bedoeld voor de refinement van #1485.

## Samenvatting

| Vraag | Voorstel |
|---|---|
| Waar staat de lijst? | In het **stelselregister**, in een eigen PostgreSQL-database. Dat is de enige bron |
| Hoe komt een wijziging bij de uitvraag? | De uitvraag haalt **elke minuut de volledige lijst** op via een afgeschermde route op de beheerpoort van het stelselregister, met een eigen token |
| Wie mag wijzigen? | **Eén beheerder** met de rol `stelsel-beheerder`. Het stelselregister controleert de rol zelf en legt elke wijziging vast. Vier ogen wordt vóór productie opnieuw bekeken |

| Een wijziging is zichtbaar | Uiterlijk |
|---|---|
| in het stelseldocument | meteen: de dienst ondertekent opnieuw bij elke wijziging |
| in elke instantie van de uitvraag | binnen 2 minuten |
| in een app die rechtstreeks ophaalt | bij haar volgende verversing; een oud exemplaar geldt nog hooguit 24 uur |

## 1. Hoe het nu is

De uitvraag en het stelselregister lezen elk hun eigen `magazijnen."<OIN>".{url,naam,grantHash}`, via
dezelfde `Magazijnregister`-facade. Drie dingen bepalen wat er moet veranderen:

- **De twee lijsten horen niet gelijk te zijn.** Voor een magazijn achter FSC is de `url` van de uitvraag
  het adres van haar eigen outway, met de grant-hash om te routeren. Het stelseldocument noemt het publieke
  adres, zonder grant-hash. Alleen het stelseldocument lezen is voor de uitvraag dus niet genoeg.
- **De uitvraag leest de lijst één keer.** `MagazijnClientFactory` bouwt de clients bij de start.
  `MagazijnRouter` bewaart ze per OIN en bouwt ze nooit opnieuw, dus ook een ander adres komt niet door.
- **Het stelselregister draait met één replica**, omdat een afnemer een document met een oudere `iat`
  weigert. Er is dus één plek die schrijft en ondertekent.

## 2. Waar de lijst staat

Het stelselregister hoort bij de stelselbeheerder, en die beslist wie er meedoet. Het spoor van wie wat
wijzigde komt in dezelfde database, zodat een wijziging en haar vastlegging samen slagen of samen niet.

Een inschrijving heeft:

| Veld | Betekenis | Gaat naar |
|---|---|---|
| OIN | sleutel; hooguit één geldende inschrijving per organisatie | uitvraag en stelseldocument |
| naam | wat de ondernemer bij elk bericht ziet | uitvraag en stelseldocument |
| adres | het **publieke** adres van het magazijn, nooit dat van een outway | uitvraag en stelseldocument |
| grant-hash | alleen bij een magazijn achter FSC | alleen de uitvraag |

**Het adres van de outway hoort niet in de lijst.** Het is voor elk magazijn hetzelfde en hoort bij de
omgeving van de uitvraag. Het wordt daar één instelling: heeft een inschrijving een grant-hash, dan gaat het
verkeer naar de outway, anders naar het adres. Een inschrijving met grant-hash zonder ingestelde outway is
een fout, geen terugval op het publieke adres: het verkeer zou dan buiten FSC om gaan.

**Uitschrijven verwijdert niets.** De inschrijving krijgt een einddatum, zodat te zien blijft welk adres
wanneer gold. Het spoor met de beheerder erin blijft een jaar staan, zoals voor het magazijnportaal is
besloten (#1799); daarna is nog te zien wát er wijzigde, niet meer door wie.

**De eerste vulling** komt uit de configuratie die er nu is. Is er nog nooit een inschrijving geweest, dan
neemt de dienst die eenmalig over, met `beginvulling` in het spoor. Daarna telt de configuratie niet meer, zodat
een uitgeschreven organisatie bij een herstart niet terugkomt. Zo blijven `test`, de previews en de demo werken zonder handwerk.

Afgewezen:

- **De uitvraag als bron.** De app-route hangt dan af van de uitvraag, terwijl die twee los van elkaar staan.
- **Redis.** Die draait zonder persistentie: een herstart wist het register.
- **Een bestand in Git dat de diensten opnieuw inlezen.** De stelselbeheerder beheert de lijst dan niet zelf.
- **Eén database die beide diensten lezen.** Dan ligt het schema vast tussen twee diensten.

**Wat het kost.** Het stelselregister had bewust geen database. Die komt erbij, met migraties, back-ups en op
ZAD de dienst `postgresql-database` in `mpfs-rab`. Het verwijderen van een deployment wist daar voortaan ook de
inschrijvingen. Het publiceren hangt er niet van af: valt de database uit, dan ondertekent de dienst door met
de laatst gelezen lijst, en is alleen wijzigen niet mogelijk. Starten kan niet zonder database.

## 3. Hoe een wijziging doorwerkt

### Naar het stelseldocument

Na een geslaagde wijziging geeft het stelselregister direct een nieuw document uit. Mislukt dat, dan blijft de
wijziging staan en zegt het antwoord dat het document nog niet is ververst; de vaste verversing elk uur
probeert het opnieuw. Apps mogen een exemplaar 5 minuten bewaren en verversen op hun eigen moment.

### Naar de uitvraag

Elke instantie vraagt elke minuut de hele lijst op, met een `ETag` zodat een ongewijzigde lijst niets kost.
Geen melding vanuit het stelselregister: dat zou elke instantie moeten kennen, en een gemiste melding zou
niemand zien. Met ophalen op een vast moment herstelt een instantie vanzelf. Instanties kunnen dus hooguit
2 minuten een andere lijst hebben.

De lijst komt van een eigen pad op de beheerpoort, `GET /q/magazijnregister/v1/inschrijvingen`, met een eigen
token dat alleen daar geldt en alleen lezen toestaat. Niet onder `/q/beheerportaal/`: anders zou de uitvraag
met haar token ook kunnen wijzigen.

**De lijst bepaalt waar verzoeken met een BSN heen gaan**, dus het transport telt zwaar. In productie heeft de
beheerpoort TLS nodig voordat de uitvraag hier haar lijst haalt. Op ZAD is die er nog niet; daar geldt de
klep `podnetwerk` uit [`beheerportaal-api.md`](beheerportaal-api.md), met alleen testgegevens.

Afgewezen: het ondertekende stelseldocument lezen en de grant-hash opzoeken bij de FSC-manager. De uitvraag
krijgt dan een certificaat waarmee ook contracten te tekenen en in te trekken zijn, want OpenFSC kent geen rol
die alleen leest.

### In de uitvraag zelf

- **Lijst en clients wisselen samen**, als één onveranderlijk geheel. Een ongewijzigd magazijn houdt zijn
  client; bij een ander adres of een andere grant-hash komt er een nieuwe. De oude sluit pas als lopende
  verzoeken en downloads klaar zijn.
- **Een ophaalronde gebruikt één stand van de lijst.** Nu bepaalt de ronde eerst welke magazijnen ze
  bevraagt en zoekt ze daarna de clients op. Verdwijnt een magazijn daartussen, dan mislukt de hele ronde op
  `Resolver leverde onbekende magazijn-IDs`.
- **Wat per magazijn is bijgehouden, gaat mee.** Een circuit breaker die open staat voor het oude adres,
  begint bij een nieuw adres opnieuw. Meetreeksen van een uitgeschreven magazijn stoppen, anders blijft een
  melding erover staan.

### Wat de ondernemer merkt

| Wijziging | Een ondernemer die is ingelogd |
|---|---|
| ingeschreven | ziet de berichten bij de volgende ophaalronde |
| naam gewijzigd | ziet de nieuwe naam bij de volgende ophaalronde |
| ander adres | merkt niets |
| uitgeschreven | ziet de berichten nog tot de volgende ophaalronde, maar kan ze niet meer openen (502). #1485 geeft daar een begrijpelijke melding voor |

Een aanmelding van een magazijn dat de uitvraag nog niet kent, krijgt een 400. Laat een organisatie dus pas
aanleveren als de uitvraag haar magazijn kent.

### Als er iets uitvalt

| Situatie | Wat er gebeurt |
|---|---|
| Het stelselregister is onbereikbaar | De uitvraag werkt door met haar laatste lijst, zonder einddatum. Na 15 minuten volgt een melding |
| De uitvraag herstart terwijl het stelselregister onbereikbaar is | Ze gebruikt de laatste lijst uit Redis |
| Er is ook geen lijst in Redis | De uitvraag start, maar meldt zich niet gereed en blijft proberen |
| De lijst bevat een ongeldige inschrijving | De uitvraag weigert de hele lijst, houdt de vorige en geeft een melding. Eén regel overslaan zou een organisatie stil laten verdwijnen |
| De lijst is leeg terwijl er een lijst was | Idem: waarschijnlijker een gewiste database dan een leeg stelsel. Het stelselregister weigert daarom ook de laatste uitschrijving |

De meetwaarden en de melding uit #1483, die beide lijsten vergelijken, blijven nuttig: ze laten nu zien of de
doorwerking hapert. De melding wacht al 15 minuten, dus een gewone wijziging zet haar niet af. Haar tekst wijst
nu naar de configuratie van beide diensten en moet dan mee veranderen.

## 4. Hoe het beheer is afgeschermd

Wie een magazijn inschrijft of een adres wijzigt, bepaalt waarheen de uitvraag het identificatienummer van een
ondernemer stuurt. Dit is dus de gevoeligste handeling in het stelselportaal.

### Voorlopig

De rollen bestaan al: het stelselportaal logt zelf in en kent `stelsel-beheerder`. Het advies uit
[`analyse-rollen-beheerportalen.md`](analyse-rollen-beheerportalen.md) om een rol op de inlogmuur te zetten,
is daarmee ingehaald.

1. **Eén beheerder volstaat.** Alleen met de rol `stelsel-beheerder` toont het portaal de handeling en staat
   de backend hem toe.
2. **Het stelselregister vertrouwt het portaal niet op zijn woord.** Het portaal geeft het access token van de
   beheerder mee; het stelselregister controleert handtekening, `iss`, looptijd, `azp` en de rol.
   Zonder geldig token volgt een 403.
3. **Geen wijziging zonder vastlegging.** Beide gaan in één transactie: lukt vastleggen niet, dan gaat de
   wijziging niet door. Een poging die mislukt, krijgt een eigen regel. Het spoor noemt het pseudoniem (`sub`)
   van de beheerder, de oude en de nieuwe waarden, en de uitkomst. Beheerder en logboekinzage mogen het
   inzien, zoals in het magazijnportaal.
4. **Niet publiek.** De handeling loopt over de beheerportaal-API op de beheerpoort, met een eigen token en een
   netwerkregel voor alleen het portaal. In de browser geldt de CSRF-regel uit `beheerportaal-api.md`.
5. **Dezelfde controles als nu bij de start**, in de library zodat bron en uitvraag niet uiteenlopen: een geldige
   OIN, een `https`-adres met host, een naam, geen dubbele organisatie. Nieuw: een adres op het
   interne netwerk wordt geweigerd, zoals het magazijn dat al doet voor zijn bestemmingen. Een instelling werd
   door een ontwikkelaar beoordeeld, een invulveld niet.
6. **Twee beheerders tegelijk:** een wijziging noemt de versie die de beheerder zag. Is die verouderd, dan
   volgt een 409.

**Geaccepteerd risico:** één beheerder, of iemand met diens sessie, kan verkeer omleiden. Bij een magazijn
achter FSC beperkt het contract dat: de outway levert alleen aan de organisatie uit het contract. Zonder FSC
is er alleen het spoor, achteraf. Dat past bij een pilot met testgegevens. Vóór echte persoonsgegevens is
opnieuw te beslissen of een tweede beheerder een nieuw adres of een nieuwe grant-hash moet goedkeuren.

### Zodra de autorisatie voor de hele keten er is

| Onderdeel | Wat verandert er |
|---|---|
| Rolcontrole in portaal en stelselregister | Wordt een vraag aan het beslispunt (PDP, AuthZEN) |
| Gedeelde tokens tussen portaal, uitvraag en stelselregister | Worden mTLS of een token van een autorisatieserver |
| Rollen, het spoor, de controles op invoer en de routes | Blijven |

## 5. Wat er buiten de lijst om moet gebeuren

Een inschrijving maakt een magazijn alleen vindbaar. De volgorde is van belang: de lijst komt bij inschrijven
ná de verbinding en vóór de ontvangers, en bij uitschrijven andersom.

**Inschrijven** (use case 13):

| # | Wat | Wie |
|---|---|---|
| 1 | Toelaten: mag de organisatie meedoen, en aanvaardt ze de afspraken? | stelselbeheerder |
| 2 | Magazijn neerzetten, met eigen OIN | organisatie |
| 3 | FSC-contracten afsluiten: uitvraag naar magazijn (ophalen en beheren), en magazijn naar uitvraag (aanmelden), Profiel Service en Notificatie Service | beide kanten |
| 4 | De grant-hash van het contract uitvraag naar magazijn overnemen | beheerder van de uitvraag |
| 5 | Controleren dat het magazijn bereikbaar is en de afspraken volgt | stelselbeheerder |
| 6 | **Inschrijven in het register** | stelselbeheerder |
| 7 | De organisatie kiesbaar maken bij de Profiel Service | stelselbeheerder |
| 8 | Ketentest, daarna aanleveren | samen |

**Een FSC-contract vernieuwen** geeft een nieuwe grant-hash. Zet die in het register zodra het nieuwe contract
geldt, en laat het oude nog minstens 2 minuten doorlopen. Vergeet iemand dit, dan is het magazijn onbereikbaar
zodra het oude contract verloopt. #1485 toont daarom bij de grant-hash wanneer hij het laatst is gewijzigd.

**Uitschrijven** (use case 14, afspraken in #1682): eerst stopt het magazijn met aannemen en horen de ontvangers
het. Aan het eind van de overgangstermijn volgen het register en de Profiel Service. De contracten gaan pas
daarna weg, en het magazijn pas 24 uur later uit: zo lang kan een app het nog uit een ouder document kennen.

## 6. Wat dit betekent voor #1485

Voorstel om te splitsen, in deze volgorde. Elk deel is los uit te rollen, en na deel 2 is een wijziging zonder
uitrol mogelijk.

| Deel | Wat | Klaar als |
|---|---|---|
| 1. Opslag | Database, eerste vulling, en het stelseldocument uit de database | `test` en de previews publiceren dezelfde lijst als nu |
| 2. Doorwerking | De leesroute, het verversen in de uitvraag, de laatste lijst in Redis, de ene outway-instelling | Een wijziging in de database is zonder herstart binnen 2 minuten in elke instantie te zien |
| 3. Beheer-API | Inschrijven, wijzigen en uitschrijven, met rolcontrole, spoor en controles op invoer | Zonder rol of zonder vastlegging gaat er niets door |
| 4. Scherm | Het magazijnregister en het spoor in het stelselportaal | Een beheerder doet het zonder hulp van een ontwikkelaar |

**Nodig vooraf:** het token per pad op de beheerpoort en het vastleggen van beheerhandelingen. Die zijn voor het
magazijn gebouwd, maar staan nog niet op `main`. Deel 3 heeft ze nodig, en deel 2 het token per pad.

**Inrichting:** in `mpfs-rab` een database en twee netwerkregels naar de beheerpoort (28094), van de uitvraag
(`mpfb-8wh`) en van het stelselportaal (`fb-m6c`). Zo'n regel geldt per deployment: zonder regel krijgt de
uitvraag in een preview geen lijst en wordt ze niet gereed, dus de uitrol van previews moet hem mee aanmaken. Op Fundament kent `charts/fbs-dienst` de beheerpoort nog niet.

**Lokaal** loopt het verkeer naar de magazijnen door Toxiproxy. In `dev` en `test` mag de uitvraag daarom per
OIN een ander adres instellen; daarbuiten weigert ze zo'n instelling bij de start.
