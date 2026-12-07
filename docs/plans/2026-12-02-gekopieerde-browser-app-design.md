# Een gekopieerde Berichten-app onbruikbaar maken

**Status:** Concept, ter bespreking in het team

Ontwerpnotitie, nog zonder code. Hoort bij rechtstreeks ophalen
([ontwerp](2026-10-27-rechtstreeks-ophalen-design.md), MinBZK/MijnOverheidZakelijk#1213).

## Kort

- **Het idee.** Rechtstreeks ophalen maakt de app de brievenbus van de gebruiker: de berichten gaan
  zonder uitvraagsysteem ertussen naar de gebruiker, en die heeft ze bij zich. Met een mobiele app
  werkt dat. Deze notitie zoekt of het in een browser ook kan.
- **Het probleem.** De Berichten-app bewaart haar sleutel en tokens in het browserprofiel. Wie dat
  profiel kopieert, heeft een tweede app die uren tot dagen blijft werken.
- **De eis.** Een kopie is onbruikbaar zonder wedstrijd, ook als de laptop van het slachtoffer uit
  staat.
- **De kern.** Het model van FSC voor Burgers (één keer inloggen, daarna stil vernieuwen) is veilig
  met een sleutel in hardware, zoals in een mobiele app. In een browser is de sleutel te kopiëren, en
  geen enkele onderzochte dienst lost dat op zonder handeling van de gebruiker of binding aan
  hardware.
- **Het advies.** Ophalen: in de browser geen blijvende registratie, dus inloggen per bezoek en
  alles kort geldig. Dat is wat banken op het web doen, en het enige dat zonder uitleg past bij de
  aansluitvoorwaarden van DigiD. Bewaren: een versleutelde cache van berichten, met de sleutel
  buiten het profiel. De route via het portaal is veilig, maar haalt het idee niet.
- **Te besluiten.** Nemen we dat als basis (vraag 1), en wat moet "de berichten bij de gebruiker"
  in een browser betekenen (vraag 5)?

Achter beweringen uit onderzoek staat hoe zeker ze zijn: **(P)** primaire bron gelezen, **(S)**
secundaire bron, **(R)** eigen redenering. Niets is in een browser getest.

## Aanleiding

De Berichten-app bewaart in IndexedDB:

- de sleutel van de app (WebCrypto, P-256, niet-exporteerbaar);
- het `registration_token`, waarmee de app bij de App Manager een vers bewijs haalt;
- het bewijs zelf (het Verifiable Credential), waarmee de app bij de magazijnen ophaalt;
- van het begin van het activeren tot het afronden ook het sessietoken en de AES-sleutel van die
  sessie. Breekt het activeren af, dan blijven die staan. Het sessietoken staat dan ook in
  sessionStorage.

"Niet-exporteerbaar" betekent alleen dat script de sleutel niet kan uitlezen. Chromium en Firefox
schrijven hem zonder inpakken naar het profiel op schijf (P, broncode). Een project dat het testte,
kreeg de sleutel na het kopiëren van het profiel weer aan de praat, in Chromium op Linux binnen
hetzelfde OS-account (P). Een kopie werkt dus naar verwachting ook op een andere machine (R). Safari
pakt de sleutel in met een sleutel uit de Keychain (P, broncode); een kopie van alleen het profiel is
daar naar verwachting onbruikbaar (R).

Wat een kopie nu oplevert:

| | Hoe lang |
|---|---|
| Berichten ophalen met het bewijs uit de kopie | Tot het bewijs verloopt: standaard 1 uur, instelbaar van 2 minuten tot 24 uur |
| Zelf een vers bewijs halen | Tot de registratie verloopt: standaard 1 dag, op ZAD nu 1 uur, instelbaar tot 30 dagen |
| Daarna | Opnieuw activeren. In de doelsituatie is dat inloggen; in de demo een persona-keuze zonder authenticatie |

Niets houdt een kopie nu tegen: `/credential` toetst het token en de thumbprint van de sleutel. De
kopie heeft beide en opent met de sleutel zelf een sessie.

Stoppen kan nu alleen per toeval: opnieuw activeren met dezelfde sleutel verdringt de oude
registratie, en een herstart van de App Manager wist ze allemaal. **Activering wissen** helpt juist
niet: dat wist alleen lokaal, en de volgende activering maakt een nieuwe sleutel, zodat de oude
registratie voor de kopie blijft gelden.

## De eis en de dreiging

Een kopie moet onbruikbaar zijn **zonder wedstrijd**: niet "wie het eerst vernieuwt, wint", en ook
niet als de laptop van het slachtoffer uit staat.

Drie soorten aanvaller, oplopend:

1. **Alleen een kopie van het profiel.** Bijvoorbeeld uit een back-up, of van een schijf die iemand
   in handen krijgt.
2. **Een kopie plus wat één keer is meegelezen.** Malware die eenmaal draait, leest ook
   toetsaanslagen, opgeslagen wachtwoorden, cookies en het geheugen van de browser, en gebruikt dat
   later.
3. **Malware die blijft draaien, of iemand achter de ontgrendelde laptop.** Die kijkt mee met elke
   sessie. Geen enkele optie houdt dat tegen; wel bepaalt de optie hoe lang de toegang daarna nog
   duurt.

De opties hieronder zijn beoordeeld op niveau 1 en 2.

## Het idee: de brievenbus van de gebruiker

Bij de route via het portaal haalt de berichtenuitvraag de berichten op en toont het portaal ze; de
berichten staan dan even bij een centrale dienst. Rechtstreeks ophalen draait dat om. Wij lezen het
idee als drie eigenschappen (R, onze uitwerking van de opdracht):

1. **Rechtstreeks.** De berichten gaan van het magazijn naar de gebruiker. Geen centraal component
   leest of bewaart ze.
2. **Bij de gebruiker.** De gebruiker heeft zijn berichten op zijn eigen apparaat en kan ze
   teruglezen, ook als een magazijn niet antwoordt.
3. **Zelf te openen.** De gebruiker kan zijn berichten lezen zonder dat een centrale dienst daaraan
   meewerkt.

Een mobiele app haalt alle drie. De Berichten-app in de browser haalt nu alleen de eerste: zij
bewaart geen berichten. De derde eigenschap botst in een browser met de eis: wat zonder server te
openen is, heeft zijn sleutel op het apparaat, en wat op het apparaat staat, is te kopiëren. Of de
derde eigenschap erbij hoort, is vraag 5.

## Normen die meewegen

- **Geen afgeleide of verlengde toegang na DigiD.** Wat na een DigiD-authenticatie beschikbaar komt,
  mag alleen tijdens die sessie gebruikt worden. Later hergebruik, ook in afgeleide vorm, vraagt een
  nieuwe authenticatie op ten minste hetzelfde niveau (P, Checklist aansluiten op DigiD en DigiD
  Machtigen v1.0, criterium D2; bindend via de Aansluitvoorwaarden, art. 4.7 en 5.2). Onze lezing
  (R): dit raakt elke registratie die de DigiD-sessie overleeft, in de browser én in een mobiele
  app. Voor eHerkenning is geen vergelijkbare regel gevonden.
- **Sessieduur bij DigiD.** Hooguit 15 minuten inactiviteit; de sessie vervalt ook bij uitloggen en
  als alle browserschermen of de app gesloten worden (P, dezelfde checklist, T10 voor web en A4 voor
  apps). Dezelfde 15 minuten gelden voor eHerkenning en eIDAS bij aansluiting via TVS (P). Wat het
  eHerkenning-stelsel zelf eist, is niet uitgezocht.
- **Betrouwbaarheidsniveau.** eIDAS (2015/1502, bijlage 2.2.1) eist voor "substantieel" twee
  factoren uit verschillende categorieën, en voor "hoog" bescherming tegen duplicatie (P). Een
  kopieerbare sleutel is één factor (R). De Berichtenbox voor bedrijven vraagt eHerkenning 2+ (P);
  dat is eIDAS-niveau laag, waarvoor één factor volstaat. Het argument weegt dus pas als inzage
  "substantieel" vraagt.
- **NL GOV-profielen**, naar analogie, want de App Manager is geen OpenID Provider. OIDC NL GOV 1.0.1
  §7.2: refresh tokens bij public clients "SHOULD be avoided when possible"; anders roterend. §5.2.8:
  eenmalig of aan de afzender gebonden, verlopen bij inactiviteit, hooguit 6 uur. OAuth NL 1.1.0
  §3.4: refresh token bij voorkeur hooguit 24 uur, access token voor public clients hooguit 15
  minuten (P).
- **FSC voor Burgers** (werkversie 12 november 2026). §2.2.7: de legalisator MOET de gebruiker inzage
  geven, laten intrekken, en zelf intrekken bij gegronde signalen van misbruik. §4.5.1 beschrijft
  revocatie met een Token Status List (P). De standaard kent alleen DigiD en een natuurlijk persoon;
  eHerkenning komt er niet in voor.
- **NCSC, U/WA.08:** sessies hebben een beperkte levensduur, en de server bewaakt de time-out (P).
  Voor een afnemer van DigiD is deze richtlijn verplicht (checklist, D1).

## Het principe

Zonder handeling van de gebruiker en zonder binding aan hardware kan de App Manager een kopie niet
onderscheiden van het origineel zodra het origineel stil ligt. Alles wat op het apparaat staat, kan
gekopieerd worden. Alles wat de app automatisch doet, kan de kopie ook.

**"De verbinding beveiligen" lost dit niet op.** De verbinding ís al gebonden: het bewijs noemt de
sleutel van de app (`cnf.jwk`), en elke sessie begint met een handtekening van die sleutel. Dat is
hetzelfde idee als DPoP (RFC 9449) en de certificaatgebonden tokens van FSC. Binding helpt tegen een
gestolen token, niet tegen een gekopieerde sleutel: de kopie zet met dezelfde sleutel een eigen,
geldige verbinding op. Binden aan de TLS-verbinding zelf kan vanuit een browser niet meer; Token
Binding (RFC 8471) is uit Chrome (S) en Edge (P) verdwenen.

**Er blijft altijd een staart.** Een magazijn toetst alleen het bewijs en een handtekening van de
sleutel. Een pin, passkey of hardwarebinding bij de App Manager beschermt dus de uitgifte van een
bewijs, niet het ophalen. Een uitgegeven bewijs geldt tot het verloopt, een magazijnsessie hooguit
15 minuten, en niets trekt ze in. De eis geldt daarom pas na die staart, en de looptijd van het
bewijs bepaalt hoe lang die is.

## Mobiele app tegenover browser

| | Mobiele app | Webapp in de browser |
|---|---|---|
| Waar de sleutel staat | In de Secure Enclave of StrongBox | In het browserprofiel op schijf |
| Te kopiëren? | Nee; de sleutel verlaat de chip niet | Ja, in Chromium en Firefox |
| Wat een aanvaller nodig heeft | Het toestel zelf, ontgrendeld | Eén keer leestoegang tot de schijf |
| Lang geactiveerd blijven | Technisch veilig: vernieuwen kan alleen op dat toestel | Onveilig: de kopie vernieuwt ook |
| Handeling per gebruik | Via het toestel: vingerafdruk, gezicht of pin | Moet de app zelf regelen |
| Berichten bewaren | In de afgeschermde opslag van de app | In IndexedDB; leesbaar voor wie het profiel kopieert, tenzij versleuteld met een sleutel van elders |

De eigenschappen van de mobiele app komen uit algemene kennis (R). De tabel verklaart waarom de
standaard geen maatregel tegen kopiëren heeft: de OpenID4VCI-variant gaat uit van een sleutel die aan
hardware gebonden is (4.4.2, stap 21); de variant die de demo volgt (4.4.1), zegt niets over de
opslag. Banken doen het ook zo: de blijvende activering zit in de mobiele app, en op het web logt de
gebruiker elk bezoek in.

Technisch veilig is nog niet toegestaan: criterium D2 en de sessieregel A4 gelden ook voor een
mobiele app die met DigiD werkt.

## Hoe anderen het doen

| Dienst | Werkt een profielkopie? | Waarmee beschermd |
|---|---|---|
| Internetbankieren (web) | Nee na afloop van de sessie; tijdens de sessie minuten | Niets blijvends in de browser. De sessie verloopt op de server (PSD2: 5 minuten inactiviteit, P), en elk bezoek vraagt een middel buiten de browser (S) |
| Gmail in Chrome op Windows met TPM | Nee, zodra de kortlevende cookie verlopen is | DBSC (P) |
| Proton Mail (web) | Ja (P broncode, R conclusie) | Hun threat model sluit een gecompromitteerd apparaat uit (P). Wel een sessieoverzicht met intrekken |

In andere browsers vertrouwt Google op detectie achteraf, net als Microsoft buiten geregistreerde
apparaten (P). Google zegt zelf dat software alleen het stelen van cookies niet kan voorkomen (P).
Geen van de onderzochte diensten haalt onze eis in een willekeurige browser zonder handeling van de
gebruiker.

## Opties

| | Optie | Alleen een kopie | Kopie plus meegelezen invoer | Handeling van de gebruiker | Dekking |
|---|---|---|---|---|---|
| D | Pin, getoetst door de App Manager | Tegengehouden | Niet | Pin per bezoek | Alles |
| E | Passkey bij de App Manager | Tegengehouden, niet overal | Deels | Gebaar per bezoek | Breed |
| F | DBSC | Tegengehouden na de cookie | Deels | Geen | Chrome en Edge met TPM of Secure Enclave |
| G | Mobiele app | Tegengehouden | Tegengehouden | Via het toestel | iOS, Android |
| H | Geen blijvende registratie | Tegengehouden | Zo sterk als de inlog | Inloggen per bezoek | Alles |
| J | Web via het portaal | Tegengehouden | Zo sterk als de inlog | Inloggen per bezoek | Alles |
| K | De sleutel bij de server | Tegengehouden | Zo sterk als de inlog | Inloggen per bezoek | Alles |

"Per bezoek" is één keer per gebruiksperiode, niet per verzoek: de gebruiker opent de app, doet de
handeling één keer, en daarna haalt de app zonder verdere handeling op bij alle magazijnen en
vernieuwt zij het bewijs. De periode eindigt na 15 minuten inactiviteit, na een vast maximum, bij
uitloggen en bij het sluiten van het tabblad.

Elke cel "tegengehouden" geldt na de staart. D, E, F en G laten een registratie bestaan die de
inlogsessie overleeft; of dat na DigiD mag, is vraag 6. Bij K blijft de registratie op de server, en
vraagt elk gebruik een inlog.

**Afgevallen:**

- **A. Een nieuw `registration_token` bij elke vernieuwing.** Het oude vervalt; biedt iemand met de
  juiste sleutel een vervallen token aan, dan zijn er twee kopieën en wordt de registratie
  ingetrokken. Dat is een wedstrijd: staat het origineel uit, dan vernieuwt alleen de kopie, en valt
  er niets op. Wel nodig zodra er een registratie blijft bestaan; de NL GOV-profielen vragen het bij
  public clients. Een eerste opzet is gebouwd en stilgelegd (branch
  `feature/registratie-token-rotatie`, nog niet gepusht).
- **B. Het netwerkadres.** Het adres van de echte gebruiker wisselt vaak, malware kan via de laptop
  van het slachtoffer naar buiten, en op ZAD ziet de App Manager alleen het adres van de router.
  Hooguit bruikbaar als aanleiding voor een extra controle.
- **C. Een korte registratie.** Verkleint het venster, maar zolang de registratie loopt, werkt de
  kopie.
- **I. Een clientcertificaat (mTLS).** Bindt alleen met de sleutel in een TPM of op een smartcard,
  en een website kan zo'n certificaat niet zelf uitgeven (R). Niet landelijk haalbaar.

### D. Pin, getoetst door de App Manager

Bij het activeren kiest de gebruiker een pin. Een gebruiksperiode begint met de pin; de App Manager
toetst hem en trekt de registratie in na vijf fouten (dezelfde grens als PSD2, RTS art. 4(3)(b)).

- **Houdt alleen een kopie tegen.** Malware die het profiel steelt, logt vaak ook toetsaanslagen
  (R). Staat de pin in de wachtwoordmanager van hetzelfde profiel, dan gaat hij mee in de kopie.
- **Alleen de server toetst.** Een pin die lokaal iets ontsleutelt, is offline te raden; bij
  Bitwarden viel een pin van vier cijfers zo in seconden (P).
- **De teller.** Zet een goede pin van de echte gebruiker de teller terug, dan raadt de kopie vier
  keer per bezoek van het slachtoffer. Nodig: een tweede teller over de hele looptijd, en een melding
  van mislukte pogingen.
- **Opslag:** een hash van een korte pin is na een lek van de database te kraken. De verifier hoort
  daarom ook een geheim van het apparaat of een sleutel in een HSM nodig te hebben.
- **Kosten voor de gebruiker:** een pin per bezoek. Een kopie kan de registratie met foute pogingen
  laten intrekken; dat hindert de gebruiker, maar stopt ook de kopie.

### E. Passkey bij de App Manager

Zoals D, met een passkey (WebAuthn) in plaats van een pin: vingerafdruk, gezicht, of de pin van het
apparaat. De App Manager eist verificatie van de gebruiker (`userVerification: required`).

- **Waarom het een kopie tegenhoudt:** niet omdat de passkey buiten het profiel staat, want dat is
  niet overal zo. Wel omdat het gebruik iets vraagt dat niet in het profiel staat.

  | Waar de passkey staat | Houdt een profielkopie tegen? |
  |---|---|
  | Windows Hello, iCloud-sleutelhanger, security key | Ja; buiten het profiel (R) |
  | Google Wachtwoordbeheer in Chrome, Windows of macOS | Ja met een TPM of Secure Enclave; zonder valt Chrome terug op een softwaresleutel (P, broncode) |
  | Google Wachtwoordbeheer in Chrome op Linux | Alleen door een pin die Google toetst; de apparaatsleutel staat in het profiel (P) |
  | Extensie van een wachtwoordmanager | Niet als die ontgrendeld blijft; de App Manager ziet het verschil niet (R) |
  | Firefox op Linux | Geen platform-passkey; een losse security key of een extensie (S) |

- **Gesynchroniseerde passkeys** gaan via de cloud naar andere apparaten. Bij Google is een gestolen
  sessie daarvoor niet genoeg: een nieuw apparaat heeft ook de pin van Wachtwoordbeheer nodig (P,
  broncode). Het gat is kleiner dan het lijkt (R).
- **Een passkey afdwingen die aan het apparaat vastzit**, vraagt attestation met een lijst van
  toegestane authenticators. Dat kost dekking en privacy. Zonder attestation zijn er alleen vlaggen
  die de authenticator zelf opgeeft.
- **Twee vormen.** Als slot op een registratie die op schijf blijft, of als inlogmiddel bij
  terugkeer, in plaats van DigiD, terwijl er niets op schijf blijft (bovenop H). De tweede is
  eenvoudiger en sterker: de passkey wordt dan gevraagd op de pagina van de App Manager zelf. Het
  ontwerp noemde een passkey al als mogelijke vervanging van DigiD bij herregistratie.
- **Variant zonder App Manager:** sleutel en token lokaal versleutelen met de PRF-extensie van
  WebAuthn. Ongelijke dekking, geen teller, geen intrekken, en de sleutel moet bij het maken
  exporteerbaar zijn (S).

### F. Device Bound Session Credentials (DBSC)

De browser maakt een sleutel in de TPM of Secure Enclave; de server geeft alleen een nieuwe
kortlevende cookie als de browser bewijst dat hij die sleutel heeft.

| Browser | Stand |
|---|---|
| Chrome | Windows met TPM: gefaseerd vanaf 145, algemeen in 146 (P); macOS gefaseerd vanaf 147 (S) |
| Edge | In de release notes van 147; platform en hardware-eis staan er niet bij (P) |
| Firefox | Mozilla is negatief (`mozilla/standards-positions#912`, gesloten) (P) |
| Safari | Geen standpunt (`WebKit/standards-positions#281`, open) (P) |

- **Niet landelijk dekkend.** Zonder TPM valt het terug op gewone cookies (P). De specificatie is
  een First Public Working Draft van augustus 2025.
- **Stil.** DBSC vraagt geen handeling: wie achter de ontgrendelde laptop zit, is binnen. De 15
  minuten van DigiD vragen daarnaast een inlog of handeling.
- **De cookie zelf staat op schijf** en werkt tot hij verloopt.
- **Past niet op de huidige aanroep.** DBSC beschermt een cookie; `/credential` werkt met een token
  in een header, cross-origin, met CORS open voor elke origin. Cross-site hangt het aan third-party
  cookies (R).
- **De App Manager moet bij het activeren vastleggen dat een registratie gebonden is.** Anders vraagt
  de kopie om de terugval zonder binding.

### G. Een mobiele app

Zie "Mobiele app tegenover browser". De sleutel is alleen niet te kopiëren als de App Manager de
binding aan hardware controleert (key attestation) (R). Buiten deze demo, die bewust een webapp is.

### H. Geen blijvende registratie

Zoals een bank op het web. Elk bezoek begint met inloggen. De registratie leeft op de server één
gebruiksperiode, en het bewijs minuten.

H verplaatst de eis naar de inlog en naar de server. Hij haalt de eis onder vier voorwaarden:

1. **De inlog vraagt een factor buiten de browser, elke keer.** Met alleen een wachtwoord (DigiD
   Basis) logt malware die het wachtwoord heeft, daarna zelf in. De App Manager toetst het niveau,
   dwingt een nieuwe authenticatie af en houdt zelf geen inlogsessie die langer leeft dan de
   gebruiksperiode; anders activeert een kopie met de cookies van de inlogdienst.
2. **Het bewijs geldt minuten, en nooit langer dan de periode.** Voorstel: 5 minuten. Dat is ook de
   enige manier waarop de App Manager inactiviteit ziet: hij merkt alleen het vernieuwen van het
   bewijs, want het ophalen gaat rechtstreeks naar de magazijnen. De app vernieuwt dan alleen na een
   handeling van de gebruiker, niet op een timer.
3. **De registratie sterft op de server** bij uitloggen, na 15 minuten zonder vernieuwing, en na een
   vast maximum.
4. **De navigatie naar de inlog is opgelost.** Het activeren verlaat de pagina en komt terug als
   nieuw document; het geheugen is dan leeg. De app overbrugt dat nu met sessionStorage en IndexedDB.
   Drie routes:
   - de inlog in een popup, die het resultaat via een `BroadcastChannel` doorgeeft aan het tabblad
     dat de sleutel vasthoudt. Een iframe kan niet: de App Manager verbiedt framen, en DigiD naar
     verwachting ook (R);
   - de overbrugging kort op schijf laten staan. Dat is alleen onschadelijk doordat de registratie
     op de server kort leeft; de eis rust dan op voorwaarde 2 en 3, niet op "niets op schijf";
   - een korte sessie bij de App Manager zelf: een cookie die op de server vervalt na 15 minuten
     inactiviteit en na een vast maximum. Na de inlog, en na herladen, maakt de app een nieuwe
     sleutel in het geheugen, en de App Manager geeft daar zonder nieuwe inlog een bewijs op uit. Er
     staat dan geen sleutel op schijf, wel een cookie die minuten werkt: het model van een bank. Waar
     DBSC bestaat, is die cookie aan het apparaat te binden. `/credential` moet dan met een cookie
     werken, en dat doet het nu niet (zie F) (R).

Verder:

- **Past zonder uitleg binnen criterium D2**, en vraagt geen nieuw inlogmiddel.
- **In de demo houdt H een kopie niet tegen:** de persona-keuze is geen authenticatie. De demo toont
  het verloop, niet de bescherming.
- **Kosten voor de gebruiker:** inloggen per bezoek, bij de popup-route ook na herladen.
- **Kosten in de bouw: middelgroot.** Naast de navigatie: afmelden bij de App Manager (4.4.1.2), de
  time-out, en het bewijs begrensd op de registratie. Op ZAD ook het quotum: elk bezoek maakt een
  nieuwe registratie, en alle bezoekers delen daar 50 registraties per uur.

### J. Het web via het portaal

De bestaande route: de gebruiker logt in bij het portaal, en de berichtenuitvraag haalt de berichten
op. In de browser staat dan geen sleutel en geen bewijs, alleen een sessie van minuten. Rechtstreeks
ophalen blijft dan voor apps met een sleutel in hardware.

- **Haalt de eis** op dezelfde manier als een bank, en bestaat al, met een logboek per ophaalactie.
- **Kost het rechtstreekse karakter in de browser:** de uitvraag ziet de berichten, en dat wil
  rechtstreeks ophalen juist vermijden.

### K. De sleutel bij de server

Een centraal component bewaart de sleutel en de registratie van de gebruiker, en ondertekent namens
hem. De browser logt per bezoek in bij dat component en vraagt bij elk magazijn om de handtekening op
de challenge. De sessiesleutel voor de berichten kiest de browser zelf, dus de berichten gaan
rechtstreeks en versleuteld van het magazijn naar de browser. Eigen redenering, toegevoegd na de
tweede reviewronde en niet gereviewd (R).

- **Wat het oplevert:** in het profiel staat niets om te kopiëren, en de registratie kan lang blijven
  bestaan zonder dat ze kopieerbaar is. Het component ziet elke ophaalronde, dus inactiviteit,
  logging en intrekken zijn eenvoudig. Herladen kost geen nieuwe inlog.
- **Vertrouwen:** het component leest de berichten niet, maar zou het wel kunnen. Met de sleutel kan
  het zelf een sessie bij een magazijn openen: het protocol bindt de handtekening op de challenge
  niet aan de sessiesleutel van de browser.
- **Eén doelwit** met de sleutels van alle gebruikers.
- **Afwijking van FSC voor Burgers**, waar de sleutel bij de app hoort.
- **Elke ophaalronde loopt langs het component:** honderd handtekeningen per ronde, en valt het uit,
  dan kan niemand ophalen.
- **De inlog per bezoek blijft.** Het component kan de toegang alleen bewaken als het weet dat de
  echte gebruiker er zit.

De derde route bij H (een korte sessie bij de App Manager) geeft het meeste hiervan, zonder dat een
server sleutels van gebruikers beheert.

## Haalt een optie het idee?

Toegevoegd na de tweede reviewronde en niet gereviewd (R).

Het idee hangt aan twee keuzes die los van elkaar staan: langs welke route de berichten komen, en of
en hoe de app ze bewaart.

**De route.**

| Optie | Rechtstreeks? |
|---|---|
| D, E, F, H | Ja: de berichten gaan van het magazijn naar de browser |
| G, mobiele app | Ja |
| K, sleutel bij de server | In de praktijk wel; het component kan met de sleutel zelf ophalen |
| J, via het portaal | Nee: de berichtenuitvraag leest de berichten en bewaart ze tijdens de sessie |

J is dus veilig tegen een kopie, maar het is geen brievenbus van de gebruiker. Het is de route die er
al is.

**Het bewaren.** De app bewaart de berichten in IndexedDB, versleuteld. De vraag is waar de sleutel
van die cache staat:

| Waar de sleutel staat | Kopie van het profiel | Zelf te openen, zonder server? | Dekking |
|---|---|---|---|
| In het profiel, zoals de sleutel van de app nu | Leest alles | Ja | Alles |
| Afgeleid van een pin | Offline te raden | Ja | Alles |
| Bij een server, vrijgegeven na de inlog | Alleen versleutelde tekst | Nee | Alles |
| Afgeleid van een passkey (PRF-extensie) | Alleen versleutelde tekst, waar de passkey zelf een kopie tegenhoudt (zie E) | Ja, met een gebaar | Ongelijk (S) |
| Mobiele app, sleutel in hardware | Niet te kopiëren | Ja | iOS, Android |

- **Sleutel bij een server.** De server heeft de sleutel maar niet de berichten; de laptop de
  berichten maar niet de sleutel. Proton doet dat zo met de sleutel van de mailbox. Lezen kan alleen
  online en na de inlog: eigenschap 1 en 2, niet 3.
- **Sleutel uit een passkey.** Geen server heeft de sleutel. De gebruiker opent zijn berichten met
  een gebaar, ook zonder verbinding: alle drie de eigenschappen. Nieuwe berichten ophalen vraagt nog
  steeds een inlog. Dit komt in een browser het dichtst bij een mobiele app, maar werkt niet overal:
  de PRF-extensie heeft ongelijke dekking, en een passkey houdt een kopie niet op elk platform tegen.

Voor elke vorm van bewaren geldt:

- **Het vergroot de schade van meegelezen geheugen.** Wie één keer de sleutel uit het geheugen
  leest en de cache kopieert, leest de hele geschiedenis, ook later. Zonder cache krijgt hij alleen
  wat hij in dat venster zelf ophaalt. Een nieuwe sleutel per bezoek beperkt dat, tegen de prijs
  van opnieuw versleutelen.
- **Een browser garandeert geen blijvende opslag.** Safari wist de opslag na zeven dagen zonder
  bezoek, andere browsers bij ruimtegebrek, en de gebruiker kan sitegegevens wissen. De magazijnen
  blijven de bron; de app haalt alles opnieuw op als de cache weg is. In een mobiele app is de
  opslag wel blijvend.
- **Verwijderen moet doorwerken:** een bericht dat bij het magazijn is verwijderd, moet ook uit de
  cache.
- **Gedeelde computers:** de cache blijft staan voor de volgende gebruiker. Er hoort een keuze bij
  om op dit apparaat niets te bewaren.
- **Het is een andere lijn dan de sessiecache van de berichtenuitvraag**, die berichten wist bij het
  uitloggen. Deze cache staat op het apparaat van de gebruiker zelf, zoals bij een mailprogramma.
- **Het is nieuwe functionaliteit:** opslag, synchroniseren en verwijderen, en bij de eerste vorm een
  sleuteldienst. De app bewaart nu geen berichten.

## Voor D en E, als slot op een registratie die blijft

- **De gebruiksperiode hangt aan iets dat alleen in het geheugen van het tabblad bestaat**, niet aan
  de registratie op de server. Anders werkt de kopie zonder pin of passkey zodra de echte gebruiker
  een periode opent. Het beste is een niet-exporteerbare sleutel die per tabblad wordt gemaakt, met
  het bewijs op die sleutel: een kopie van de schijf bevat dan niets wat een magazijn aanneemt.
- **Niet in sessionStorage:** Chrome en Firefox schrijven die naar schijf om tabbladen te herstellen
  (P, S).
- **De periode eindigt** zoals bij H: bewijs van minuten, time-out op de server, een vast maximum.
- **Bij het verlaten van de pagina wist de app geheugen en scherm**, en de app stuurt
  `Cache-Control: no-store`.
- **Rotatie (A) erbij.**

Niet gedekt: wie in het profiel kan schrijven (een service worker, de cache, een extensie). Daartegen
helpt alleen een korte periode.

## Voor elke optie

- **Een overzicht van geactiveerde apps, met intrekken**, na inloggen bij de App Manager
  (FSC voor Burgers §2.2.7), en afmelden bij de App Manager wanneer de gebruiker de activering wist.
- **Logging.** De App Manager legt elke activering, uitgifte en intrekking vast, met de thumbprint
  en een id van het bewijs. De magazijnen leggen dat id per ophaalactie vast in het Logboek
  Dataverwerkingen. Nu is na een vastgestelde kopie niet te zeggen welke berichten de kopie zag.
- **Een melding aan de gebruiker bij elke activering**, buiten de browser om.
- **Intrekken heeft een reactietijd:** de looptijd van een bewijs. Revocatie met een Token Status
  List (§4.5.1) verkort die.

## Privacy

- **Passkey:** de App Manager krijgt geen biometrische gegevens, alleen een publieke sleutel, een
  id en de vlag dat de gebruiker geverifieerd is. Attestation alleen als we een passkey willen
  afdwingen die aan het apparaat vastzit.
- **Pin-verifier, tellers, logging en het signaal "mogelijk gekopieerd"** zijn nieuwe verwerkingen:
  de pre-scan voor een DPIA bijwerken zodra er echte gegevens zijn.
- **Een vastgestelde kopie is mogelijk een datalek** (AVG art. 4 lid 12 en art. 33: melden binnen 72
  uur; art. 34 voor de betrokkene). Vast te leggen: wie beoordeelt, en wie meldt.

## Toegankelijkheid en gebruikers

- **Pin:** een pin onthouden is een cognitieve functietest (WCAG 2.2, succescriterium 3.3.8). Het
  pinveld moet dan werken met een wachtwoordmanager; dat botst met het doel van de pin. 3.3.8 is nog
  niet wettelijk verplicht.
- **Einde van een periode:** waarschuwen en laten verlengen (succescriterium 2.2.1). Het vaste
  maximum is niet te verlengen.
- **Nog niet onderzocht bij ondernemers:** hoe vaak en met wie zij de app gebruiken. Denk aan gedeeld
  gebruik binnen een onderneming, een passkey in het privé-account van een medewerker die vertrekt, en
  kantoor-pc's zonder TPM.

## Advies

1. **In de browser geen blijvende registratie (H), onder de vier voorwaarden.** De eigenlijke
   maatregel is een korte levensduur op de server plus een inlog met een factor buiten de browser.
   "Niets op schijf" komt daarna.
2. **Geactiveerd blijven pas na het antwoord van Logius op vraag 6.** Mag het, dan een passkey als
   inlog bij terugkeer, bovenop H. DBSC kan een stille extra laag zijn, geen vervanging van de inlog.
3. **Een pin niet als enige handeling**, hooguit als terugval waar een passkey niet kan.
4. **Bij elke keuze:** het bewijs korter, het overzicht met intrekken, en de logging.
5. **De sleutel van de app niet bij de server (K).** Dat ruilt het kopieerrisico in voor een centraal
   component dat iedereen kan nadoen.
6. **Voor het idee van de brievenbus: een versleutelde cache van berichten.** Als basis met de
   sleutel van de cache bij een server; dat werkt in elke browser en houdt een kopie tegen. Waar het
   kan, met de sleutel uit een passkey; dan opent de gebruiker zijn berichten zelf. De route via het
   portaal (J) haalt het idee niet en is alleen een terugval.

Punt 1 en 6 samen: ophalen met een inlog, lezen uit de eigen cache. Dat haalt in elke browser twee
van de drie eigenschappen, en met een passkey alle drie.

## Vragen

Voor het team:

1. Nemen we H als basis voor de Berichten-app in de browser, en toetsen we inloggen per bezoek met een
   prototype bij ondernemers?
2. Welke route voor de navigatie: een popup, kort op schijf met een korte levensduur op de server, of
   een korte sessie bij de App Manager?
3. Blijft de browser rechtstreeks ophalen (H)? De route via het portaal (J) haalt het idee van de
   brievenbus niet; de sleutel bij een server (K) maar half.
4. Bouwen we rotatie (A) nu af, of pas als er een registratie blijft bestaan?
5. Wat moet "de berichten bij de gebruiker" in een browser betekenen? Is teruglezen na een inlog
   genoeg, of moet de gebruiker zijn berichten ook zonder server kunnen openen? Daarvan hangt af waar
   de sleutel van de cache mag staan.

Voor Logius:

6. Vallen het `registration_token` en het bewijs uit FSC voor Burgers onder criterium D2? Zo ja: is
   er ruimte voor apps volgens FSC voor Burgers, en telt een passkey of DBSC als nieuwe authenticatie?
   Valt een versleutelde cache van berichten eronder? Geldt er iets vergelijkbaars voor eHerkenning?

Voor de opdrachtgever:

7. Welk betrouwbaarheidsniveau vraagt inzage in berichten, en moet dat na het activeren behouden
   blijven?

Voor VORijk en de auteurs van FSC voor Burgers:

8. Hoe verhoudt het hergebruik van het `registration_token` (4.4.1) zich tot criterium D2 en de
   sessieregels van DigiD? Hoort er voor een webapp een profiel bij zonder blijvende registratie?

## Niet uitgezocht

- Of een profielkopie op een andere machine werkt, per browser en besturingssysteem; niets is getest.
- De regels van het eHerkenning-stelsel over sessies en afgeleide toegang.
- Hoe ING en de DigiD-app het precies doen.
- Het aandeel ondernemers met Chrome of Edge op hardware met een TPM.
- De Nederlandse teksten van eIDAS, PSD2 en AVG: gelezen is de Engelse tekst zoals aangenomen.

## Bronnen

- Sleutel op schijf: [Burrow #78](https://github.com/Froussios/burrow-storage/issues/78);
  Chromium, [`v8_script_value_serializer_for_modules.cc`](https://github.com/chromium/chromium/blob/main/third_party/blink/renderer/bindings/modules/v8/serialization/v8_script_value_serializer_for_modules.cc);
  Firefox, [`CryptoKey.cpp`](https://github.com/mozilla-firefox/firefox/blob/main/dom/crypto/CryptoKey.cpp);
  WebKit, [`SerializedCryptoKeyWrapCocoa.mm`](https://github.com/WebKit/WebKit/blob/main/Source/WebCore/crypto/cocoa/SerializedCryptoKeyWrapCocoa.mm).
- sessionStorage op schijf:
  [Chromium, `dom_storage/README.md`](https://chromium.googlesource.com/chromium/src/+/lkgr/content/browser/dom_storage/README.md),
  [Bugzilla 1445464](https://bugzilla.mozilla.org/show_bug.cgi?id=1445464).
- DigiD:
  [Checklist aansluiten op DigiD en DigiD Machtigen v1.0](https://www.logius.nl/onze-dienstverlening/toegang/digid/documentatie/checklist-aansluiten-op-digid-en-digid-machtigen),
  [Aansluitvoorwaarden v1.0](https://www.logius.nl/onze-dienstverlening/toegang/digid/documentatie/aansluitvoorwaarden-digid-en-digid-machtigen),
  [Functionele beschrijving TVS v1.1](https://www.dictu.nl/sites/default/files/2025-06/Functionele-beschrijving-TVS-v1.1.pdf),
  [Checklist Testen TVS 2.1](https://www.dictu.nl/sites/default/files/2025-10/Checklist-Testen-TVS-2.1.pdf).
- Niveaus: [eIDAS 2015/1502](https://eur-lex.europa.eu/eli/reg_impl/2015/1502/oj),
  [niveautabel eHerkenning](https://www.eherkenning.nl/en/service-providers/clients-in-europe-eidas),
  [Berichtenbox voor bedrijven](https://ondernemersplein.overheid.nl/berichtenbox-voor-bedrijven/berichtenbox-voor-bedrijven-aanmaken/).
- Standaarden: [OAuth NL 1.1.0](https://gitdocumentatie.logius.nl/publicatie/api/oauth/),
  [OIDC NL GOV 1.0.1](https://gitdocumentatie.logius.nl/publicatie/api/oidc/),
  [FSC voor Burgers](https://docs.fsc4b.nl/specs/protocol/),
  [RFC 9449 (DPoP)](https://www.rfc-editor.org/rfc/rfc9449.txt),
  [NCSC, ICT-beveiligingsrichtlijnen voor webapplicaties](https://www.ncsc.nl/api/media/sites/default/files/Richtlijn%20ICT%20beveiligingsrichtlijnen%20webapplicaties%2007-24_0.pdf),
  [WCAG 2.2, 3.3.8](https://www.w3.org/WAI/WCAG22/Understanding/accessible-authentication-minimum.html).
- Token Binding:
  [Edge-policy `AllowTokenBindingForUrls`](https://learn.microsoft.com/en-us/deployedge/microsoft-edge-policies/allowtokenbindingforurls),
  [InfoQ, "The DPoP Storage Paradox"](https://www.infoq.com/articles/dpop-key-storage-unsolved-problem/).
- Banken: [RTS 2018/389](https://eur-lex.europa.eu/eli/reg_del/2018/389/oj),
  [EBA Q&A 2023_6949](https://www.eba.europa.eu/single-rule-book-qa/qna/view/publicId/2023_6949).
- Gmail, Proton en Microsoft:
  [Google over DBSC](https://blog.google/security/protecting-cookies-with-device-bound-session-credentials/),
  [DBSC voor Google-accounts](https://workspaceupdates.googleblog.com/2026/05/prevent-account-takeovers-with-DBSC-now-generally-available-in-the-Chrome-browser-for-Windows.html),
  [Proton, `persistedSessionHelper.ts`](https://github.com/ProtonMail/WebClients/blob/main/packages/shared/lib/authentication/persistedSessionHelper.ts),
  [threat model van Proton](https://proton.me/blog/protonmail-threat-model),
  [Entra Token Protection](https://learn.microsoft.com/en-us/entra/identity/conditional-access/concept-token-protection).
- DBSC: [Chrome-blog](https://developer.chrome.com/blog/dbsc-windows-announcement),
  [W3C, First Public Working Draft](https://www.w3.org/TR/dbsc-1),
  [Edge 147](https://learn.microsoft.com/en-us/microsoft-edge/web-platform/release-notes/147),
  [Mozilla standards-positions #912](https://github.com/mozilla/standards-positions/issues/912),
  [WebKit standards-positions #281](https://github.com/WebKit/standards-positions/issues/281),
  [Scott Helme over macOS](https://scotthelme.co.uk/device-bound-session-credentials-lands-in-chrome-on-macos/).
- Passkeys en pin:
  [Chromium, `unexportable_key_utils.cc`](https://github.com/chromium/chromium/blob/main/chrome/browser/webauthn/unexportable_key_utils.cc),
  [passkeys.dev](https://passkeys.dev/device-support/),
  [Corbado over PRF](https://www.corbado.com/blog/passkeys-prf-webauthn),
  [Bitwarden-pin offline geraden](https://ambiso.github.io/bitwarden-pin).

## Samenvattende conclusie

Het uitgangspunt: het moet in een browser, het moet landelijk werken (dus in elke browser), en een
kopie van het profiel is onbruikbaar zonder wedstrijd.

- **Voor het web blijft één combinatie over:** ophalen met een inlog per bezoek (advies 1), en lezen
  uit een versleutelde cache met de sleutel bij een server (advies 6).
- **Die haalt twee van de drie eigenschappen van de brievenbus:** rechtstreeks, en bij de gebruiker.
  Zelf openen zonder server kan in een browser niet veilig, want dan staat de sleutel op het
  apparaat. Meer is op het web niet veilig te doen.
- **Een kopie werkt daarna nog minuten:** de looptijd van een bewijs plus een magazijnsessie. Een
  korte registratie met rotatie ligt op dezelfde schaal, met een venster van uren, en valt daarom af.
- **Een passkey is een optionele verbetering** voor wie er een heeft, niet de basis. Als sleutel van
  de cache geeft hij alle drie de eigenschappen. Als inlog bij terugkeer kan hij alleen als Logius
  dat toestaat (vraag 6); we verwachten van niet.
- **Een mobiele app haalt alles**, maar is evenmin landelijk: er blijven mensen zonder smartphone.
  App en web vullen elkaar aan.

Nog open: het antwoord van Logius op criterium D2, en de vier voorwaarden waaronder inloggen per
bezoek de eis haalt. Niets is in een browser getest, en het deel over de brievenbus en de cache is
niet gereviewd.
