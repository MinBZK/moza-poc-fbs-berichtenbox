# Een gekopieerde Berichten-app onbruikbaar maken

**Status:** Concept, ter bespreking in het team

Ontwerpnotitie, nog zonder code. Hoort bij rechtstreeks ophalen
([ontwerp](2026-10-27-rechtstreeks-ophalen-design.md), MinBZK/MijnOverheidZakelijk#1213).

Achter beweringen uit onderzoek staat hoe zeker ze zijn: **(P)** primaire bron gelezen, **(S)**
secundaire bron, **(R)** eigen redenering. Niets is in een browser getest.

## Kort

**Het idee.** Rechtstreeks ophalen maakt de Berichten-app de brievenbus van de gebruiker: de
berichten gaan zonder uitvraagsysteem ertussen naar de gebruiker, en die heeft ze bij zich. Met een
mobiele app werkt dat. Deze notitie zoekt of het in een browser ook kan.

**Het probleem.** De Berichten-app bewaart haar sleutel en tokens in het browserprofiel. Wie dat
profiel kopieert, heeft een tweede app die uren tot dagen blijft werken.

**De uitgangspunten.** Het moet in een browser, en landelijk werken, dus in elke browser. De
gebruiker logt in op het portaal, en de Berichten-app is daar een onderdeel van; een losstaande
webapp is niet voorzien. Een kopie van het profiel is onbruikbaar, wat de echte gebruiker ook doet:
ook als diens laptop uit staat.

**De kern.** Het model van FSC voor Burgers (één keer inloggen, daarna stil vernieuwen) is veilig
met een sleutel in hardware, zoals in een mobiele app. In een browser is de sleutel te kopiëren, en
geen enkele onderzochte dienst lost dat op zonder handeling van de gebruiker of binding aan
hardware.

**Het voorstel.**

- **Ophalen: de portaalsessie als anker.** De inlog op het portaal is de inlog per bezoek. De app
  bewaart geen sleutel, token of bewijs; zij maakt op elke pagina een sleutel in het geheugen en
  krijgt op de portaalsessie een bewijs van minuten.
- **Bewaren: een versleutelde cache van berichten**, met de sleutel bij een server, die hem
  vrijgeeft op de portaalsessie. De gebruiker leest zijn berichten terug zolang hij is ingelogd. Dat
  haalt twee van de drie eigenschappen van de brievenbus: rechtstreeks, en bij de gebruiker.
- **Zelf openen zonder server** haalt in een browser alleen een passkey, en niet overal. Dat is een
  optionele verbetering, geen basis.
- **Een mobiele app haalt technisch alles**, maar is evenmin landelijk: er blijven mensen zonder
  smartphone. App en web vullen elkaar aan.
- **De bestaande route via de berichtenuitvraag** is even veilig tegen een kopie, maar haalt het idee
  niet.

**Wat het kost.**

- **Een kopie van na de sessie is onbruikbaar; een kopie van tijdens een sessie niet.** Die werkt tot
  de sessie eindigt. Dat is het niveau van het hele portaal en van een bank; het is iets minder
  streng dan de eis. DBSC dicht dat venster waar het bestaat.
- **De berichten staan op de laptop.** Versleuteld, maar wie tijdens een sessie kopieert of één keer
  het geheugen meeleest, heeft daarna de hele cache.

**Nog open.** Of een registratie, een cache of een passkey na DigiD mag (vraag 5, voor Logius). Dat
geldt ook voor een mobiele app.

## Te besluiten

Voor het team:

1. Nemen we de portaalsessie als anker voor de Berichten-app (optie H)? Dan werkt een kopie die
   tijdens een sessie is genomen tot die sessie eindigt, net als voor de rest van het portaal.
2. Welke waarden voor die sessie? Voorstel: 15 minuten inactiviteit, een vast maximum van 1 uur, en
   een bewijs van 5 minuten. Het vaste maximum is het venster van een kopie.
3. Accepteren we voor het web twee van de drie eigenschappen van de brievenbus, met een cache waarvan
   de sleutel bij een server staat? Komt die sleutel vrij op de portaalsessie, of alleen direct na de
   inlog? En wie draait de sleuteldienst?
4. Hoe hangt de portaalinlog aan de App Manager: geeft de App Manager een bewijs uit op de
   portaalsessie, of is het portaal zelf de App Manager?

Voorstel om te parkeren: rotatie van het `registration_token` (optie A), tot een registratie die de
inlog overleeft is toegestaan.

Voor Logius:

5. Vallen het `registration_token`, het bewijs en een versleutelde cache van berichten onder criterium
   D2 van de Checklist aansluiten? Telt een passkey of DBSC als nieuwe authenticatie? Is er ruimte voor
   apps volgens FSC voor Burgers, ook mobiele? Geldt er iets vergelijkbaars voor eHerkenning?

Voor de opdrachtgever:

6. Welk betrouwbaarheidsniveau vraagt inzage in berichten? De portaalinlog houdt een kopie van na de
   sessie alleen tegen met een factor buiten de browser; dat is een eis aan het inlogmiddel.

Voor VORijk en de auteurs van FSC voor Burgers:

7. Hoe verhoudt het hergebruik van het `registration_token` (4.4.1) zich tot criterium D2 en de
   sessieregels van DigiD? Hoort er voor een webapp in een portaal een profiel bij waarin de inlog van
   het portaal de activering is?

## Advies

1. **De portaalsessie als anker (H)**, onder de drie voorwaarden uit "De aanbevolen opzet". De
   eigenlijke maatregel is een korte levensduur op de server plus een inlog met een factor buiten de
   browser.
2. **De sessiecookie van het portaal zo sterk als kan:** korte looptijden, en gebonden aan het
   apparaat met DBSC waar dat bestaat.
3. **Een versleutelde cache van berichten**, met de sleutel bij een server, vrijgegeven op de
   portaalsessie. Een sleutel uit een passkey als optionele verbetering.
4. **Een registratie die de inlog overleeft pas na het antwoord van Logius.** Een pin niet als enige
   handeling.
5. **De sleutel van de app niet bij een server (K), en het web niet via de berichtenuitvraag (J)** als
   het idee van de brievenbus telt.
6. **Bij elke keuze:** een kort bewijs, een overzicht van activeringen met intrekken, en logging.

## Aanleiding

De Berichten-app bewaart in IndexedDB:

- de sleutel van de app (WebCrypto, P-256, niet-exporteerbaar);
- het `registration_token`, waarmee de app bij de App Manager een vers bewijs haalt;
- het bewijs zelf (het Verifiable Credential), waarmee de app bij de magazijnen ophaalt;
- van het begin van het activeren tot het afronden ook het sessietoken en de AES-sleutel van die
  sessie. Breekt het activeren af, dan blijven die staan. Het sessietoken staat dan ook in
  sessionStorage.

Berichten bewaart de app niet; die staan alleen op het scherm. In de demo is de Berichten-app een
losse pagina; in de doelsituatie is zij een onderdeel van het portaal.

"Niet-exporteerbaar" betekent alleen dat script de sleutel niet kan uitlezen. Chromium en Firefox
schrijven hem zonder inpakken naar het profiel op schijf (P, broncode). Een project dat het testte,
kreeg de sleutel na het kopiëren van het profiel weer aan de praat, in Chromium binnen hetzelfde
OS-account (P). Een kopie werkt dus naar verwachting ook op een andere machine (R). Safari pakt de
sleutel in met een sleutel uit de Keychain (P, broncode); een kopie van alleen het profiel is daar
naar verwachting onbruikbaar (R).

Wat een kopie nu oplevert:

| | Hoe lang |
|---|---|
| Berichten ophalen met het bewijs uit de kopie | Tot het bewijs verloopt: standaard 1 uur, instelbaar van 2 minuten tot 24 uur |
| Zelf een vers bewijs halen | Tot de registratie verloopt: standaard 1 dag, op ZAD nu 1 uur, instelbaar tot 30 dagen |
| Daarna | Opnieuw activeren. In de doelsituatie is dat inloggen; in de demo een persona-keuze zonder authenticatie |

Niets houdt een kopie nu tegen: `/credential` toetst het token en de thumbprint van de sleutel. De
kopie heeft beide en opent met de sleutel zelf een sessie.

Stoppen kan nu alleen per toeval: opnieuw activeren met dezelfde sleutel verdringt de oude
registratie, en een herstart van de App Manager wist ze allemaal. De knop **Activering wissen** helpt
juist niet: die wist alleen lokaal, en de volgende activering maakt een nieuwe sleutel, zodat de oude
registratie voor de kopie blijft gelden.

## De eis en de dreiging

Een kopie van het profiel moet onbruikbaar zijn, **wat de echte gebruiker ook doet**. Het mag er
dus niet van afhangen wie het eerst vernieuwt, de echte app of de kopie. En het moet ook gelden als de
laptop van het slachtoffer uit staat: dan kan de echte app niets merken en niets tegenhouden.

Drie soorten aanvaller, oplopend:

1. **Alleen een kopie van het profiel.** Bijvoorbeeld uit een back-up, of van een schijf die iemand
   in handen krijgt.
2. **Een kopie plus wat één keer is meegelezen.** Malware die eenmaal draait, leest ook
   toetsaanslagen, opgeslagen wachtwoorden, cookies en het geheugen van de browser, en gebruikt dat
   later.
3. **Malware die blijft draaien, wie in het profiel kan schrijven, of iemand achter de ontgrendelde
   laptop.** Die kijkt mee met elke sessie. Geen enkele optie houdt dat tegen; wel bepaalt de optie
   hoe lang de toegang daarna nog duurt.

De opties zijn beoordeeld op niveau 1 en 2.

**In een portaal.** De gebruiker is ingelogd op het portaal, en die sessie staat als cookie in het
profiel. Een kopie die tijdens een sessie is genomen, werkt in het hele portaal tot de sessie
eindigt; dat geldt voor elk portaal, ook voor een bank. Voor de Berichten-app in het portaal is de eis
daarom: een kopie van na de sessie is onbruikbaar, wat de echte gebruiker ook doet.
Strenger dan het portaal zelf kan alleen met DBSC, of met een aparte inlog bij elk bezoek aan de
berichten.

## Het idee: de brievenbus van de gebruiker

Bij de bestaande route haalt de berichtenuitvraag de berichten op en toont het portaal ze; de
berichten staan dan tijdens de sessie bij een centrale dienst. Rechtstreeks ophalen draait dat om. Wij
lezen het idee als drie eigenschappen (R, onze uitwerking van de opdracht):

1. **Rechtstreeks.** De berichten gaan van het magazijn naar de gebruiker. Geen centraal component
   leest of bewaart ze.
2. **Bij de gebruiker.** De gebruiker heeft zijn berichten op zijn eigen apparaat en kan ze
   teruglezen, ook als een magazijn niet antwoordt.
3. **Zelf te openen.** De gebruiker kan zijn berichten lezen zonder dat een centrale dienst daaraan
   meewerkt.

De derde eigenschap botst in een browser met de eis: wat zonder server te openen is, heeft zijn
sleutel op het apparaat, en wat op het apparaat staat, is te kopiëren.

In een browser geldt bij alle drie een voorbehoud: de server die de app levert, kan bij elk bezoek
andere code leveren en zo meelezen. Hier is dat het portaal. Een mobiele app heeft dat niet per
bezoek.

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
sleutel. Wat er bij de App Manager ook voor staat, het beschermt de uitgifte van een bewijs, niet het
ophalen. Een uitgegeven bewijs geldt tot het verloopt, en een magazijnsessie nooit langer dan het
bewijs. Niets trekt ze in. De looptijd van het bewijs is dus de staart.

**Mobiele app tegenover browser.**

| | Mobiele app | Webapp in de browser |
|---|---|---|
| Waar de sleutel staat | In de Secure Enclave of StrongBox | In het browserprofiel op schijf |
| Te kopiëren? | Nee; de sleutel verlaat de chip niet | Ja, in Chromium en Firefox |
| Wat een aanvaller nodig heeft | Het toestel zelf, ontgrendeld | Eén keer leestoegang tot de schijf |
| Lang blijven werken na één inlog | Technisch veilig: vernieuwen kan alleen op dat toestel | Onveilig: de kopie vernieuwt ook |
| Handeling per gebruik | Via het toestel: vingerafdruk, gezicht of pin | Moet de app zelf regelen |
| Berichten bewaren | In de afgeschermde opslag van de app | In IndexedDB; leesbaar voor wie het profiel kopieert, tenzij versleuteld met een sleutel van elders |

De eigenschappen van de mobiele app komen uit algemene kennis (R); ze gelden alleen als de App
Manager de binding aan hardware controleert (key attestation). De tabel verklaart waarom de standaard
geen maatregel tegen kopiëren heeft: de OpenID4VCI-variant gaat uit van een sleutel die aan hardware
gebonden is (4.4.2, stap 21); de variant die de demo volgt (4.4.1), zegt niets over de opslag.

Technisch veilig is nog niet toegestaan: criterium D2 en de sessieregel A4 gelden ook voor een
mobiele app die met DigiD werkt (vraag 5).

**Hoe anderen het doen.**

| Dienst | Werkt een profielkopie? | Waarmee beschermd |
|---|---|---|
| Internetbankieren (web) | Nee na afloop van de sessie; tijdens de sessie minuten | Niets blijvends in de browser. De sessie verloopt op de server (PSD2: 5 minuten inactiviteit, P), en elk bezoek vraagt een middel buiten de browser (S). De blijvende activering zit in de mobiele app |
| Google-account in Chrome op Windows | Nee, zodra de kortlevende cookie verlopen is | DBSC (P) |
| Proton Mail (web) | Ja (P broncode, R conclusie) | Hun threat model sluit een gecompromitteerd apparaat uit (P). Wel een sessieoverzicht met intrekken |

In andere browsers vertrouwt Google op detectie achteraf, net als Microsoft buiten geregistreerde
apparaten (P). Google zegt zelf dat software alleen het stelen van cookies niet kan voorkomen (P).
Geen van de onderzochte diensten haalt onze eis in een willekeurige browser zonder handeling van de
gebruiker.

## De aanbevolen opzet

### Ophalen: de portaalsessie als anker (optie H)

De gebruiker logt in op het portaal; dat is de inlog per bezoek. De Berichten-app bewaart geen
sleutel, token of bewijs. Op elke pagina maakt zij een sleutel in het geheugen, en zij krijgt daarop
een bewijs van minuten zolang de portaalsessie loopt. Daarmee haalt zij zonder verdere inlog op bij
alle magazijnen. Er is geen registratie die de sessie overleeft (R).

Wat een kopie dan kan:

| Kopie genomen | Wat zij kan |
|---|---|
| Na de sessie | Niets: er staat geen sleutel, token of bewijs op schijf, en de cookie is verlopen |
| Tijdens een sessie | Alles wat de gebruiker in het portaal kan, ook een bewijs op een eigen sleutel. Tot de sessie eindigt: na 15 minuten inactiviteit, of bij het vaste maximum als de kopie zelf actief blijft |

Dit haalt de eis voor het portaal onder drie voorwaarden:

1. **De inlog vraagt een factor buiten de browser, elke keer.** Met alleen een wachtwoord logt
   malware die het wachtwoord heeft, daarna zelf in. Het portaal dwingt een nieuwe authenticatie af;
   anders logt een kopie in met de cookies van de inlogdienst.
2. **Het bewijs geldt minuten, en nooit langer dan de sessie.** Voorstel: 5 minuten. Na het einde
   van de sessie blijft er dan een staart van hooguit die minuten.
3. **De sessie sterft op de server** bij uitloggen, na 15 minuten inactiviteit, en na een vast
   maximum. Voorstel voor dat maximum: 1 uur. Het is het venster van een kopie die tijdens een sessie
   is genomen, dus korter is veiliger en kost vaker inloggen.

Wat erbij hoort:

- **De koppeling tussen portaal en App Manager** (vraag 4). De App Manager geeft nu alleen een bewijs
  uit na een eigen activering. Twee vormen: het portaal en de App Manager delen de sessie, of het
  portaal geeft de app een eenmalige code waarmee zij bij de App Manager een bewijs haalt. De eerste
  vraagt dat ze op dezelfde site staan, anders blokkeren Safari en Firefox de cookie. In beide wordt
  het portaal de partij die voor de identiteit instaat.
- **De binding aan één sleutel vervalt.** `/credential` weigert nu een andere sleutel dan die van de
  registratie. Straks krijgt elke sleutel een bewijs zolang de sessie geldt; de sessie is dan het
  enige dat telt.
- **DBSC past hier wel.** De portaalsessie is een cookie, en die is waar DBSC bestaat aan het
  apparaat te binden. Een kopie van tijdens de sessie werkt dan ook niet.
- **De server ziet het sluiten van een tabblad niet**, terwijl de regels van DigiD de sessie dan
  laten vervallen. Dat geldt voor het hele portaal.
- **Past zonder uitleg binnen criterium D2:** het bewijs wordt tijdens de sessie uitgegeven en
  gebruikt.
- **In de demo is er geen portaalinlog:** de persona-keuze is geen authenticatie. De demo toont het
  verloop, niet de bescherming.
- **Kosten in de bouw: middelgroot.** De koppeling met het portaal, de sleutel per pagina in plaats
  van in IndexedDB, het korte bewijs, en afmelden bij het uitloggen.

Voor een losstaande webapp zou de inlog in een tweede venster kunnen lopen, zodat er ook tijdens een
sessie niets op schijf staat. Die is niet voorzien, en in een portaal zou het een inlogvenster bij
elke terugkeer naar de berichten betekenen.

### Bewaren: een versleutelde cache van berichten

De app bewaart nu geen berichten. Voor het idee van de brievenbus zou zij ze bewaren in IndexedDB,
versleuteld. De vraag is waar de sleutel van die cache staat:

| Waar de sleutel staat | Kopie van het profiel | Zelf te openen, zonder server? | Dekking |
|---|---|---|---|
| In het profiel, zoals de sleutel van de app nu | Leest alles | Ja | Alles |
| Afgeleid van een pin | Offline te raden | Ja | Alles |
| Bij een server, vrijgegeven op de portaalsessie | Alleen versleutelde tekst; tijdens een sessie alles | Nee | Alles |
| Afgeleid van een passkey (PRF-extensie) | Alleen versleutelde tekst, waar de passkey zelf een kopie tegenhoudt | Ja, met een gebaar, maar niet overal | Ongelijk |

**De sleutel bij een server** is de vorm die overal werkt. De server heeft de sleutel maar niet de
berichten; de laptop de berichten maar niet de sleutel. Lezen kan alleen online en na de inlog:
eigenschap 1 en 2, niet 3. Wat erbij hoort (R):

- **Vrijgave op de portaalsessie, of alleen direct na de inlog** (vraag 3).
  - *Op de sessie:* de cache is op elke pagina te lezen zolang de gebruiker is ingelogd. Een kopie
    van tijdens een sessie haalt de sleutel ook op en leest de hele cache, blijvend. Dat gaat verder
    dan de rest van het portaal, waar een kopie alleen ziet wat zij tijdens de sessie opvraagt.
  - *Alleen direct na de inlog:* een kopie krijgt de sleutel niet. Maar de sleutel staat alleen in
    het geheugen, en is weg zodra de gebruiker naar een andere pagina gaat.
  - Het voorstel is de sessie, met een sessie die kort leeft. Proton doet het ook zo: de versleutelde
    gegevens lokaal, de sleutel bij de server, vrijgegeven op de bewaarde sessie (P). Die sessie leeft
    daar weken, en daarom werkt een profielkopie bij Proton.
- **De sleutel alleen in het geheugen.** Hij komt als ruwe bytes binnen; de app importeert hem
  meteen als niet-exporteerbaar en wist de buffer, zoals zij nu met de sessiesleutel doet. Een kopie
  van de hele schijf kan hem nog in het wisselbestand vinden.
- **Ook de metadata versleuteld:** afzender, onderwerp, datum, status. Dus geen indexen op leesbare
  velden; de app bouwt de lijst na het ontsleutelen in het geheugen. Aantal en grootte blijven
  zichtbaar.
- **Eén sleutel per cache, niet per gebruiker**, met een willekeurig id in het profiel. De vrijgave
  hangt aan de ingelogde identiteit, niet aan dat id.
- **De sleuteldienst is één doelwit**, net als bij K, maar zijn sleutels zijn alleen bruikbaar samen
  met een kopie van de laptop. Wie hem draait, het portaal of de App Manager, is vraag 3. Elke
  vrijgave wordt gelogd.
- **De server kan de sleutel vernietigen.** Dat geeft een bewaartermijn, wissen op afstand na een
  vastgestelde kopie, en een uitweg voor een gedeelde computer.

**De sleutel uit een passkey** is een optionele verbetering. Geen server van ons heeft de sleutel, en
de gebruiker opent zijn berichten met een gebaar. Nieuwe berichten ophalen vraagt nog steeds een
inlog. De voorbehouden:

- **Niet overal.** De PRF-extensie werkt niet op Windows 10 en niet bij elke wachtwoordmanager (S,
  stand augustus 2026). Bitwarden gebruikt haar op het web om de kluis te openen (P).
- **Zonder verbinding alleen waar de passkey op het apparaat zelf staat** (Windows Hello,
  iCloud-sleutelhanger, security key). Bij Google Wachtwoordbeheer op de desktop loopt elk gebruik
  via Google (S). De app moet dan ook zelf zonder verbinding laden, en dat vraagt een service worker.
- **Een gesynchroniseerde passkey** legt de sleutel ook bij de aanbieder. Een passkey in een extensie
  kan met het profiel meegaan (zie E).
- **Niet in te trekken en niet te wisselen.** Wie de sleutel één keer uit het geheugen leest, houdt
  hem.
- **Of het na DigiD mag,** is dezelfde vraag 5.

Voor elke vorm van bewaren geldt:

- **Het vergroot de schade van meegelezen geheugen.** Wie één keer de sleutel uit het geheugen
  leest en de cache kopieert, leest alles wat er op dat moment in staat, ook later. Zonder cache
  krijgt hij alleen wat hij in dat venster zelf ophaalt. Hetzelfde geldt voor wie in het profiel kan
  schrijven: een geplante service worker wacht op de volgende inlog.
- **Lezen uit een gekopieerde cache laat geen spoor na.** Na een vastgestelde kopie geldt de hele
  cache als ingezien.
- **Een browser garandeert geen blijvende opslag.** Safari wist IndexedDB na zeven dagen
  browsergebruik zonder interactie met de site, behalve bij een web-app op het beginscherm; andere
  browsers ruimen op bij ruimtegebrek, tenzij `navigator.storage.persist()` is toegekend (P). De
  magazijnen blijven de bron.
- **Verwijderen moet doorwerken:** een bericht dat bij het magazijn is verwijderd, moet ook uit de
  cache. Tegen het terugzetten van oude berichten hoort een versieteller bij de sleutel op de server.
- **Het is een andere lijn dan de sessiecache van de berichtenuitvraag**, die berichten wist bij de
  laatste uitlog. Deze cache staat op het apparaat van de gebruiker zelf, zoals bij een mailprogramma.
- **Het is nieuwe functionaliteit:** opslag, synchroniseren, verwijderen en een sleuteldienst.

Een vergelijkbaar project koos het omgekeerde: geen opslag op schijf, en het voorstel voor een cache
achter een passkey is daar afgewezen (P, Burrow #78).

## De overige opties

De letters volgen de volgorde waarin de opties zijn onderzocht.

| | Optie | Alleen een kopie | Kopie plus meegelezen invoer | Handeling van de gebruiker | Rechtstreeks? | Dekking |
|---|---|---|---|---|---|---|
| D | Pin, getoetst door de App Manager | Tegengehouden | Niet | Pin per bezoek | Ja | Alles |
| E | Passkey bij de App Manager | Tegengehouden, niet overal | Deels | Gebaar per bezoek | Ja | Breed |
| F | DBSC | Tegengehouden na de cookie | Deels | Geen | Ja | Chrome en Edge met TPM of Secure Enclave |
| G | Mobiele app | Tegengehouden | Tegengehouden | Via het toestel | Ja | iOS, Android |
| H | De portaalsessie als anker | Tegengehouden na de sessie | Zo sterk als de inlog | Inloggen per bezoek | Ja | Alles |
| J | Web via de berichtenuitvraag | Tegengehouden na de sessie | Zo sterk als de inlog | Inloggen per bezoek | Nee | Alles |
| K | De sleutel bij een server | Tegengehouden na de sessie | Zo sterk als de inlog | Inloggen per bezoek | In de praktijk | Alles |

Elke cel "tegengehouden" geldt na de staart. D, E, F, G en K laten een registratie bestaan die de
inlog overleeft; of dat na DigiD mag, is vraag 5.

**D. Pin, getoetst door de App Manager.** De gebruiker kiest bij het activeren een pin; de App
Manager toetst hem en trekt de registratie in na vijf fouten (dezelfde grens als PSD2, RTS art.
4(3)(b)).

- Houdt alleen een kopie tegen. Malware die het profiel steelt, logt vaak ook toetsaanslagen (R), en
  een pin in de wachtwoordmanager van hetzelfde profiel gaat mee in de kopie.
- Alleen de server mag toetsen. Een pin die lokaal iets ontsleutelt, is offline te raden; bij de
  extensie van Bitwarden viel een pin van vier cijfers zo in seconden (P, 2023).
- De teller: zet een goede pin de teller terug, dan raadt de kopie vier keer per bezoek van het
  slachtoffer. Nodig is een tweede teller over de hele looptijd.
- De opslag: een hash van een korte pin is na een lek te kraken. De verifier hoort ook een geheim van
  het apparaat of een sleutel in een HSM nodig te hebben.

**E. Passkey bij de App Manager.** Zoals D, met een passkey (WebAuthn): vingerafdruk, gezicht, of de
pin van het apparaat. De App Manager eist verificatie van de gebruiker (`userVerification: required`).
Een passkey houdt een kopie tegen omdat het gebruik iets vraagt dat niet in het profiel staat, niet
omdat de passkey zelf erbuiten staat:

| Waar de passkey staat | Houdt een profielkopie tegen? |
|---|---|
| Windows Hello, iCloud-sleutelhanger, security key | Ja; buiten het profiel (R) |
| Google Wachtwoordbeheer in Chrome, Windows of macOS | Ja met een TPM of Secure Enclave. Zonder TPM gebruikt Chrome op Windows de software-opslag van Windows (P, broncode) |
| Google Wachtwoordbeheer in Chrome op Linux | Alleen door een pin die Google toetst; de apparaatsleutel staat in het profiel (P) |
| Extensie van een wachtwoordmanager | Niet als die ontgrendeld blijft; de App Manager ziet het verschil niet (R) |
| Firefox op Linux | Geen platform-passkey; een losse security key of een extensie (S) |

- Bij een gesynchroniseerde passkey van Google is een gestolen sessie niet genoeg: een nieuw apparaat
  heeft ook de pin van Wachtwoordbeheer nodig (P, broncode).
- Een passkey afdwingen die aan het apparaat vastzit, vraagt attestation met een lijst van toegestane
  authenticators. Dat kost dekking en privacy.
- De sterkste vorm is de passkey als inlog op het portaal, bovenop H: er blijft dan niets op schijf. Het ontwerp noemde een passkey al
  als mogelijke vervanging van DigiD bij herregistratie.

**F. Device Bound Session Credentials (DBSC).** De browser maakt een sleutel in de TPM of Secure
Enclave; de server geeft alleen een nieuwe kortlevende cookie als de browser bewijst dat hij die
sleutel heeft.

- Dekking: Chrome op Windows vanaf 145, algemeen in 146 (P); macOS gefaseerd vanaf 147 (S); Edge 147
  (P). Mozilla is negatief, WebKit heeft geen standpunt (P). Zonder TPM valt het terug op gewone
  cookies (P). De specificatie is een First Public Working Draft van augustus 2025.
- Stil: wie achter de ontgrendelde laptop zit, is binnen. De cookie zelf staat op schijf en werkt tot
  hij verloopt.
- DBSC beschermt een cookie; `/credential` werkt nu met een token in een header, cross-origin.
  Cross-site hangt het aan third-party cookies (R).
- De App Manager moet bij het activeren vastleggen dat een registratie gebonden is; anders vraagt de
  kopie om de terugval zonder binding.

**J. Het web via de berichtenuitvraag.** De bestaande route: de gebruiker logt in op het portaal, en
de berichtenuitvraag haalt de berichten op. In de browser staat dan geen sleutel en geen bewijs,
alleen de portaalsessie. Tegen een kopie is dat even sterk als H, en het past ook zonder uitleg binnen
criterium D2. Maar de berichtenuitvraag leest de berichten en bewaart ze tijdens de sessie: het is geen
brievenbus van de gebruiker.

**K. De sleutel van de app bij een server.** Een centraal component bewaart de sleutel en de
registratie, en ondertekent namens de gebruiker. De browser kiest de sessiesleutel zelf, dus de
berichten gaan rechtstreeks en versleuteld van het magazijn naar de browser (R).

- In het profiel staat geen sleutel, en het component ziet elke ophaalronde.
- Het component zou zelf kunnen ophalen: de handtekening op de challenge is niet aan de sessiesleutel
  van de browser gebonden. Dat kan de App Manager als uitgever in elke optie ook. K zet er een tweede
  partij met die macht bij, met een voorraad sleutels die bij een lek direct bruikbaar is.
- De sessie bij het component is een cookie in het profiel: een kopie gebruikt het component als
  ondertekenaar tot die sessie vervalt.
- Het component ziet welke magazijnen de gebruiker bevraagt, en valt het uit, dan kan niemand ophalen.
- Een afwijking van FSC voor Burgers, waar de sleutel bij de app hoort.

**Afgevallen:**

- **A. Een nieuw `registration_token` bij elke vernieuwing.** Het oude vervalt; biedt iemand met de
  juiste sleutel een vervallen token aan, dan zijn er twee kopieën en wordt de registratie
  ingetrokken. Dan hangt het ervan af wie het eerst vernieuwt: staat het origineel uit, dan vernieuwt
  alleen de kopie, en valt er niets op. Wel nodig
  zodra een registratie de inlog overleeft; de NL GOV-profielen vragen het bij public clients. Een
  eerste opzet is gebouwd en stilgelegd (branch `feature/registratie-token-rotatie`, nog niet
  gepusht).
- **B. Het netwerkadres.** Het adres van de echte gebruiker wisselt vaak, malware kan via de laptop
  van het slachtoffer naar buiten, en op ZAD ziet de App Manager alleen het adres van de router.
- **C. Een korte registratie.** Laat een venster van uren, in plaats van minuten.
- **I. Een clientcertificaat (mTLS).** Bindt alleen met de sleutel in een TPM of op een smartcard,
  en een website kan zo'n certificaat niet zelf uitgeven (R).

## Normen die meewegen

- **Geen afgeleide of verlengde toegang na DigiD.** De persoonsgegevens uit het Besluit digitale
  overheid (art. 6 en 7) die na een DigiD-authenticatie beschikbaar komen, mogen alleen tijdens die
  sessie gebruikt worden. Later hergebruik, ook in afgeleide vorm, vraagt een nieuwe authenticatie op
  ten minste hetzelfde niveau én een systeem dat aan de beveiligingsrichtlijnen van DigiD voldoet (P,
  Checklist aansluiten op DigiD en DigiD Machtigen v1.0, criterium D2; bindend via de
  Aansluitvoorwaarden, art. 4.7 en 5.2; voor aansluitingen vanaf 1 december 2022). Onze lezing (R):
  token, bewijs en cache zijn zo'n afgeleide vorm, in de browser én in een mobiele app. Voor
  eHerkenning is geen vergelijkbare regel gevonden.
- **Sessieduur bij DigiD.** Hooguit 15 minuten inactiviteit; de sessie vervalt ook bij uitloggen en
  als alle browserschermen of de app gesloten worden (P, dezelfde checklist, T10 voor web en A4 voor
  apps). Dezelfde 15 minuten gelden voor eHerkenning en eIDAS bij aansluiting via TVS (P).
- **Betrouwbaarheidsniveau.** eIDAS (2015/1502, bijlage 2.2.1) eist voor "substantieel" twee
  factoren uit verschillende categorieën, en voor "hoog" bescherming tegen duplicatie (P). Een
  kopieerbare sleutel is één factor (R). De Berichtenbox voor bedrijven vraagt eHerkenning 2+ (P);
  dat is eIDAS-niveau laag (P).
- **NL GOV-profielen**, naar analogie, want de App Manager is geen OpenID Provider. OIDC NL GOV 1.0.1
  §7.2: refresh tokens bij public clients "SHOULD be avoided when possible"; anders roterend. §5.2.8:
  eenmalig of aan de afzender gebonden, verlopen bij inactiviteit, hooguit 6 uur. OAuth NL 1.1.0
  §3.4: bij voorkeur een refresh token van hooguit 24 uur en, voor public clients, een access token
  van hooguit 15 minuten (P).
- **FSC voor Burgers** (werkversie 12 november 2026). §2.2.7: de legalisator MOET de gebruiker inzage
  geven, laten intrekken, en zelf intrekken bij gegronde signalen van misbruik. §4.5.1 beschrijft
  revocatie met een Token Status List (P). Als inlogmiddel noemt de standaard alleen DigiD, en de
  gebruiker is een natuurlijk persoon; eHerkenning komt er niet in voor.
- **NCSC, U/WA.08:** sessies hebben een beperkte levensduur, en de server bewaakt de time-out (P).
  Voor een afnemer van DigiD is deze richtlijn verplicht (checklist, D1).

## Bij elke optie

- **Een overzicht van activeringen, met intrekken**, na inloggen bij de App Manager
  (FSC voor Burgers §2.2.7), en afmelden bij de App Manager wanneer de gebruiker de activering wist.
- **Logging.** De App Manager legt elke activering, uitgifte en intrekking vast, met de thumbprint
  en een id van het bewijs. De magazijnen leggen dat id per ophaalactie vast in het Logboek
  Dataverwerkingen. Nu is na een vastgestelde kopie niet te zeggen welke berichten de kopie ophaalde.
- **Een melding aan de gebruiker bij elke activering**, buiten de browser om.
- **Intrekken heeft een reactietijd:** de looptijd van een bewijs. Revocatie met een Token Status
  List (§4.5.1) verkort die.
- **Bij het verlaten van de pagina wist de app geheugen en scherm**, en de app stuurt
  `Cache-Control: no-store`.

## Privacy

- **De cache en de sleuteldienst zijn nieuwe verwerkingen.** De bewaartermijn vastleggen en afdwingen
  door de sleutel te vernietigen, de pre-scan voor een DPIA bijwerken, en vastleggen wie
  verantwoordelijk is voor berichten op het apparaat van de gebruiker. Berichten kunnen gegevens van
  derden bevatten, zoals werknemers van de ondernemer.
- **Een vastgestelde kopie is mogelijk een datalek** (AVG art. 4 lid 12 en art. 33: melden binnen 72
  uur; art. 34 voor de betrokkene). Vast te leggen: wie beoordeelt, en wie meldt.
- **Passkey:** de App Manager krijgt geen biometrische gegevens, alleen een publieke sleutel, een
  id en de vlag dat de gebruiker geverifieerd is.

## Toegankelijkheid en gebruikers

- **Einde van een periode:** waarschuwen en laten verlengen (WCAG, succescriterium 2.2.1). Het vaste
  maximum is niet te verlengen.
- **Pin:** een pin onthouden is een cognitieve functietest (WCAG 2.2, succescriterium 3.3.8, nog niet
  wettelijk verplicht). Het pinveld moet dan werken met een wachtwoordmanager; dat botst met het doel
  van de pin.
- **Nog niet onderzocht bij ondernemers:** hoe vaak en met wie zij de app gebruiken. Denk aan gedeeld
  gebruik binnen een onderneming, een passkey in het privé-account van een medewerker die vertrekt, en
  kantoor-pc's zonder TPM.

## Niet uitgezocht

- Of een profielkopie op een andere machine werkt, per browser en besturingssysteem.
- De regels van het eHerkenning-stelsel over sessies en afgeleide toegang, en of eHerkenning 2+ een
  tweede factor omvat.
- Welke gegevens criterium D2 precies dekt (Besluit digitale overheid, art. 6 en 7).
- Hoe het doelportaal is gebouwd (één pagina of meerdere), en hoe de portaalinlog aan de App Manager
  gekoppeld wordt.
- Hoe ING en de DigiD-app het precies doen.
- Het aandeel ondernemers met Chrome of Edge op hardware met een TPM.
- De Nederlandse teksten van eIDAS, PSD2 en AVG: gelezen is de Engelse tekst zoals aangenomen.

## Bronnen

- Sleutel op schijf: [Burrow #78](https://github.com/Froussios/burrow-storage/issues/78);
  Chromium, [`v8_script_value_serializer_for_modules.cc`](https://github.com/chromium/chromium/blob/main/third_party/blink/renderer/bindings/modules/v8/serialization/v8_script_value_serializer_for_modules.cc);
  Firefox, [`CryptoKey.cpp`](https://github.com/mozilla-firefox/firefox/blob/main/dom/crypto/CryptoKey.cpp);
  WebKit, [`SerializedCryptoKeyWrapCocoa.mm`](https://github.com/WebKit/WebKit/blob/main/Source/WebCore/crypto/cocoa/SerializedCryptoKeyWrapCocoa.mm).
- Opslag in de browser:
  [WebKit, tracking prevention](https://webkit.org/tracking-prevention/),
  [MDN, storage quotas and eviction](https://developer.mozilla.org/en-US/docs/Web/API/Storage_API/Storage_quotas_and_eviction_criteria),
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
  [WCAG 2.2, 3.3.8](https://www.w3.org/WAI/WCAG22/Understanding/accessible-authentication-minimum.html),
  [WCAG 2.2, 2.2.1](https://www.w3.org/WAI/WCAG22/Understanding/timing-adjustable.html).
- Token Binding:
  [Edge-policy `AllowTokenBindingForUrls`](https://learn.microsoft.com/en-us/deployedge/microsoft-edge-policies/allowtokenbindingforurls),
  [InfoQ, "The DPoP Storage Paradox"](https://www.infoq.com/articles/dpop-key-storage-unsolved-problem/).
- Banken: [RTS 2018/389](https://eur-lex.europa.eu/eli/reg_del/2018/389/oj),
  [EBA Q&A 2023_6949](https://www.eba.europa.eu/single-rule-book-qa/qna/view/publicId/2023_6949).
- Google, Proton en Microsoft:
  [Google over DBSC](https://blog.google/security/protecting-cookies-with-device-bound-session-credentials/),
  [DBSC voor Google-accounts](https://workspaceupdates.googleblog.com/2026/05/prevent-account-takeovers-with-DBSC-now-generally-available-in-the-Chrome-browser-for-Windows.html),
  [Proton, `persistedSessionHelper.ts`](https://github.com/ProtonMail/WebClients/blob/main/packages/shared/lib/authentication/persistedSessionHelper.ts),
  [Proton over zoeken in berichten](https://proton.me/blog/engineering-message-content-search),
  [threat model van Proton](https://proton.me/blog/protonmail-threat-model),
  [Entra Token Protection](https://learn.microsoft.com/en-us/entra/identity/conditional-access/concept-token-protection).
- DBSC: [Chrome-blog](https://developer.chrome.com/blog/dbsc-windows-announcement),
  [Chrome, gids](https://developer.chrome.com/docs/web-platform/device-bound-session-credentials),
  [W3C, First Public Working Draft](https://www.w3.org/TR/dbsc-1),
  [Edge 147](https://learn.microsoft.com/en-us/microsoft-edge/web-platform/release-notes/147),
  [Mozilla standards-positions #912](https://github.com/mozilla/standards-positions/issues/912),
  [WebKit standards-positions #281](https://github.com/WebKit/standards-positions/issues/281),
  [Scott Helme over macOS](https://scotthelme.co.uk/device-bound-session-credentials-lands-in-chrome-on-macos/).
- Passkeys en pin:
  [Chromium, `unexportable_key_utils.cc`](https://github.com/chromium/chromium/blob/main/chrome/browser/webauthn/unexportable_key_utils.cc),
  [passkeys.dev](https://passkeys.dev/device-support/),
  [Corbado over PRF](https://www.corbado.com/blog/passkeys-prf-webauthn),
  [Yubico over PRF](https://developers.yubico.com/WebAuthn/Concepts/PRF_Extension),
  [Bitwarden, inloggen met passkeys](https://bitwarden.com/help/login-with-passkeys.md),
  [Unit 42 over Google Wachtwoordbeheer](https://unit42.paloaltonetworks.com/passwordless-authentication/),
  [Bitwarden-pin offline geraden](https://ambiso.github.io/bitwarden-pin).
