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
gebruiker logt in op het portaal (MijnOverheid Zakelijk), en de Berichten-app is daar een onderdeel
van; een losstaande webapp is niet voorzien.

**Twee maten.**

- **De eis:** een kopie van het profiel is onbruikbaar, wat de echte gebruiker ook doet, ook als
  diens laptop uit staat.
- **De portaalmaat:** een kopie van *na* de sessie is onbruikbaar, wat de echte gebruiker ook doet.
  Een kopie van *tijdens* een sessie werkt in elk portaal tot die sessie eindigt, ook bij een bank.
  Strenger dan het portaal kan de Berichten-app niet zijn, behalve met een eigen inlog bij elk bezoek
  aan de berichten.

**De kern.** Het model van FSC voor Burgers (één keer inloggen, daarna stil vernieuwen) is veilig
met een sleutel in hardware, zoals in een mobiele app. In een browser is de sleutel te kopiëren, en
geen enkele onderzochte dienst lost dat op zonder handeling van de gebruiker of binding aan
hardware. Op het web is daarom de portaalmaat haalbaar, niet de eis.

**Twee wegen op het web.** Beide halen de portaalmaat. Ze verschillen in wie de berichten ziet en hoe
ze zich verhouden tot de standaard:

| | H. Rechtstreeks, op de portaalsessie | J. Via de berichtenuitvraag |
|---|---|---|
| Wie haalt op | De browser, met een bewijs van minuten dat hij op de portaalsessie krijgt | De berichtenuitvraag, op de server |
| Wie kan de berichten zien | De browser. Het portaal kan dat niet zelf, maar kan wel een bewijs laten uitgeven en zo ophalen | De berichtenuitvraag, tijdens de sessie |
| Berichten bij de gebruiker | Kan, met een versleutelde cache | Nee |
| Kopie van tijdens een sessie | Werkt tot de sessie eindigt; met een cache leest zij die bovendien blijvend | Werkt tot de sessie eindigt |
| XSS ergens in het portaal | Krijgt een bewijs, en daarmee ophalen buiten het apparaat | Werkt alleen in de browser zelf |
| De webstandaard (RFC 10017) | "Token-mediating backend": alleen als een BFF niet kan | "Backend for frontend" (BFF): "strongly recommended" voor persoonsgegevens |
| Het idee van de brievenbus | Twee van de drie eigenschappen | Geen |

Dat is de hoofdvraag voor het team (vraag 1). De notitie geeft daar geen advies over.

**Verder.** Zelf openen zonder server haalt in een browser alleen een passkey, en niet overal. Een
mobiele app haalt technisch alles, maar is evenmin landelijk: er blijven mensen zonder smartphone.

**Nog open.** Of een registratie, een cache of een passkey na DigiD mag, en of de korte staart van een
bewijs na de sessie mag (vraag 5, voor Logius). Dat geldt ook voor een mobiele app.

## Te besluiten

Voor het team:

1. **H of J op het web?**
   - *H* is rechtstreeks en maakt de berichten bij de gebruiker mogelijk. Daar staat tegenover dat
     het portaal de macht krijgt om bij alle magazijnen op te halen, dat elke XSS in het portaal een
     bewijs krijgt, en dat de webstandaard dit patroon alleen aanraadt als een BFF niet kan.
   - *J* volgt de standaard en bestaat al, maar is geen brievenbus van de gebruiker.
   - Rechtstreeks ophalen als brievenbus blijft in beide gevallen mogelijk in een mobiele app.
2. **Welke waarden?** Het portaal is de klok van de sessie; de 15 minuten inactiviteit zijn het
   plafond van DigiD. Te kiezen: een vast maximum dat we van het portaal eisen, een eigen plafond dat
   de App Manager daarnaast aanhoudt, en de looptijd van het bewijs. Voorstel: 1 uur, 1 uur, 5
   minuten.

Alleen bij H:

3. **Een cache van berichten?** Mag een cache volgens Logius (vraag 5), komt de sleutel dan vrij op de
   portaalsessie of alleen direct na de inlog? En wie draait de sleuteldienst? Voorstel: op de
   sessie, met als prijs dat een kopie van tijdens een sessie de hele cache blijvend leest.
4. **Hoe hangt de portaalinlog aan de App Manager?** Drie vormen (zie H): het portaal vraagt het
   bewijs aan, server tot server; het portaal geeft de app een eenmalige code; of het portaal is zelf
   de App Manager. Dit hangt mede af van vraag 7.

Voorstel om te parkeren: rotatie van het `registration_token` (optie A), tot een registratie die de
sessie overleeft is toegestaan.

Voor Logius:

5. Vallen het `registration_token`, het bewijs en een versleutelde cache van berichten onder criterium
   D2 van de Checklist aansluiten? Mag een bewijs met het BSN tot 5 minuten na het einde van de sessie
   gelden? Is het doorgeven van de identiteit aan de App Manager en de magazijnen tijdens de sessie
   "propagatie" in de zin van D2? Telt een passkey of DBSC als nieuwe authenticatie? Is er ruimte voor
   apps volgens FSC voor Burgers, ook mobiele? En voor eHerkenning: mag de machtiging voor het portaal
   gelden als bevoegdheid bij elk magazijn?

Voor de opdrachtgever:

6. Welk betrouwbaarheidsniveau vraagt inzage in berichten? Een kopie van na de sessie houdt de inlog
   alleen tegen met een factor buiten de browser; dat is een eis aan het inlogmiddel.

Voor VORijk en de auteurs van FSC voor Burgers:

7. Hoe verhoudt het hergebruik van het `registration_token` (4.4.1) zich tot criterium D2 en de
   sessieregels van DigiD? Mag een portaal de identiteitsbron van de App Manager zijn (§2.3 noemt het
   niet)? Welke claims draagt een bewijs voor een ondernemer, die met eHerkenning inlogt? Hoort er
   voor een webapp in een portaal een profiel bij zonder registratie die de sessie overleeft?

## Advies

Over H of J geeft deze notitie geen advies (vraag 1). Voor beide geldt:

1. **Niets bruikbaars op schijf na de sessie.** Geen sleutel, token of bewijs in het profiel; een
   sessie die op de server sterft.
2. **Een inlog met een factor buiten de browser, elke keer**, zonder SSO bij de inlogdienst, en
   gecontroleerd door de hele keten (zie H, voorwaarde 1).
3. **De sessiecookie van het portaal zo sterk als kan:** zonder `Expires` of `Max-Age`, met
   `__Host-`, `Secure`, `HttpOnly` en `SameSite=Strict` (RFC 10017 §6.1.3.2), en gebonden aan het
   apparaat met DBSC waar dat bestaat.
4. **Een overzicht van sessies met uitloggen, en logging** (zie "Bij elke optie").

Kiest het team H:

5. **De koppeling server tot server** (vorm 1 bij vraag 4), met een eigen plafond bij de App Manager,
   en de Berichten-app op een eigen origin.
6. **Een cache pas na het antwoord van Logius**, met de sleutel bij een server en de gebruiker onder
   een pseudoniem.

Verder: een registratie die de sessie overleeft pas na het antwoord van Logius; een pin niet als enige
handeling; de sleutel van de app niet bij een server (K).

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

**De eis.** Een kopie van het profiel moet onbruikbaar zijn, **wat de echte gebruiker ook doet**.
Het mag er dus niet van afhangen wie het eerst vernieuwt, de echte app of de kopie. En het moet ook
gelden als de laptop van het slachtoffer uit staat: dan kan de echte app niets merken en niets
tegenhouden.

**De portaalmaat.** De gebruiker is ingelogd op het portaal, en die sessie staat als cookie in het
profiel. Een kopie die tijdens een sessie is genomen, werkt in het hele portaal tot de sessie
eindigt; dat geldt voor elk portaal. Voor de Berichten-app in het portaal is de haalbare maat daarom:
een kopie van na de sessie is onbruikbaar, wat de echte gebruiker ook doet. DBSC verkort het venster
van een kopie van tijdens de sessie; een eigen inlog bij elk bezoek aan de berichten sluit het.

Drie soorten aanvaller, oplopend:

1. **Alleen een kopie van het profiel.** Bijvoorbeeld uit een back-up, of van een schijf die iemand
   in handen krijgt.
2. **Een kopie plus wat één keer is meegelezen.** Malware die eenmaal draait, leest ook
   toetsaanslagen, opgeslagen wachtwoorden, cookies en het geheugen van de browser, en gebruikt dat
   later.
3. **Malware die blijft draaien, script in het portaal (XSS), wie in het profiel kan schrijven, of
   iemand achter de ontgrendelde laptop.** Die kijkt mee met elke sessie. Geen enkele optie houdt dat
   tegen; wel bepaalt de optie hoe lang de toegang daarna nog duurt, en hoe ver die reikt.

De opties zijn beoordeeld op niveau 1 en 2.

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
andere code leveren en zo meelezen. Hier is dat het portaal. En wie voor de identiteit instaat, kan
een bewijs laten uitgeven en zelf ophalen; bij H is dat ook het portaal. Een mobiele app heeft het
eerste niet per bezoek.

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
| Handeling per gebruik | Via het toestel: vingerafdruk, gezicht of pin | De inlog op het portaal |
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
Geen van de onderzochte diensten haalt de eis in een willekeurige browser zonder handeling van de
gebruiker.

## Twee wegen op het web

### H. Rechtstreeks, op de portaalsessie

De gebruiker logt in op het portaal. De Berichten-app bewaart geen sleutel, token of bewijs. Op elke
pagina maakt zij een sleutel in het geheugen, en zij krijgt daarop een bewijs van minuten zolang de
portaalsessie loopt. Daarmee haalt zij zonder verdere inlog op bij alle magazijnen. Er is geen
registratie die de sessie overleeft.

In de webstandaard heet dit een "token-mediating backend" (RFC 10017 §6.2): een backend regelt het
token, de browser roept de diensten zelf aan. De standaard raadt dat alleen aan als een BFF niet kan
(§6.2.4.4), en noemt als restrisico precies de diefstal van het token en code die de app nabootst
(P). H wijkt daar bewust van af, omdat de berichten rechtstreeks moeten gaan.

Wat een kopie dan kan:

| Kopie genomen | Wat zij kan |
|---|---|
| Na de sessie | Niets uit het profiel: er staat geen sleutel, token of bewijs, en de sessie is op de server beëindigd. De cookie zelf kan nog in het profiel staan |
| Tijdens een sessie | Alles wat de gebruiker in het portaal kan, ook een bewijs op een eigen sleutel, en met een cache de hele cache, blijvend. Tot de sessie eindigt (uitloggen, 15 minuten inactiviteit, of het vaste maximum zolang de kopie of de echte gebruiker actief blijft), plus de staart van het bewijs |

Van een kopie van de hele schijf kan na de sessie ook de sleutel van een cache in het wisselbestand
staan, en gedownloade bijlagen staan buiten het profiel. Versleuteling van de schijf is daarom een
voorwaarde aan het apparaat (R).

H haalt de portaalmaat onder drie voorwaarden:

1. **De inlog vraagt een factor buiten de browser, elke keer.** Met alleen een wachtwoord logt
   malware die het wachtwoord heeft, daarna zelf in. Het portaal registreert zijn dienst zonder SSO
   (bij eHerkenning: GVDV art. 17.2) en vraagt bij elke sessie een nieuwe authenticatie
   (`ForceAuthn` of `prompt=login`), door de hele keten heen. Bij terugkomst controleert het dat het
   tijdstip van de inlog ná het verzoek ligt en dat het niveau voldoet; anders geen sessie. EH2+ heeft
   twee factoren (sms of token), maar die zijn niet bestand tegen phishing (P).
2. **Het bewijs geldt minuten, en nooit voorbij het vaste maximum.** Voorstel: 5 minuten. Eindigt de
   sessie eerder, door uitloggen of inactiviteit, dan blijft er een staart van hooguit die minuten.
   Bij uitloggen trekt de App Manager de bewijzen van die sessie in (Token Status List, §4.5.1).
3. **De sessie sterft op de server**, en de App Manager houdt een eigen plafond aan. Het portaal is
   de klok van de sessie: het verlengt en beëindigt haar, en de timers van FBS zijn alleen vangnet
   (bij de berichtenuitvraag nu 12 uur). De App Manager krijgt daarom bij de koppeling het tijdstip
   van de inlog en het plafond van de portaalsessie mee, en geeft daarna geen bewijs meer uit, wat het
   portaal ook doet. Voorstel: 1 uur. Dat plafond is het venster van een kopie van tijdens een sessie.

**De koppeling tussen portaal en App Manager** (vraag 4). De App Manager geeft nu alleen een bewijs
uit na een eigen activering. Drie vormen:

1. *Het portaal vraagt het bewijs aan, server tot server.* De pagina geeft het portaal haar publieke
   sleutel, ondertekend. De backend van het portaal vraagt bij de App Manager een bewijs op die
   sleutel, met client-authenticatie (`private_key_jwt`) en een verklaring over de ingelogde
   gebruiker: tijdstip van inloggen, niveau, plafond. Dat is token exchange (RFC 8693); OIDC NL GOV
   §7.1 beveelt token exchange aan, maar een NL GOV-profiel ervoor bestaat niet (OAuth NL 1.1.0 §2.1)
   (P). Geen cookie en geen code in de browser, en de App Manager mag op een eigen site staan.
2. *Een eenmalige code via de browser.* Dat is in feite een OAuth authorization code. Dan horen erbij:
   PKCE, binding aan de sleutel van de pagina (zoals `dpop_jkt` in RFC 9449), een code die seconden
   leeft en niet via een URL gaat, een vaste terug-URL, en inwisselen via het back-channel. Anders
   levert een onderschepte code een bewijs op elke sleutel, of ziet het slachtoffer de berichten van
   de aanvaller (login-CSRF) (R).
3. *Het portaal is zelf de App Manager.* Het portaal staat dan als uitgever in het stelseldocument, en
   heeft zelf de plichten van FSC voor Burgers §2.2.7.

Een gedeelde sessiecookie tussen portaal en App Manager valt af: die vraagt het `Domain`-attribuut,
wat RFC 10017 §6.1.3.2 afraadt, en is SSO tussen twee systemen (P).

In vorm 1 en 2 blijft de App Manager de uitgever en legalisator (§2.2.7), en is het portaal zijn
identiteitsbron. De App Manager toetst de verklaring van het portaal zoals een ID-token: handtekening,
`iss`, `aud`, `exp`, eenmalig, niveau en tijdstip van inloggen. FSC voor Burgers noemt een portaal
niet als identiteitscontrole (§2.3); dat hoort bij vraag 7.

Wat er verder bij hoort:

- **Het portaal krijgt de macht die bij K een bezwaar is.** Wie voor de identiteit instaat, kan voor
  elke ontvanger een bewijs laten uitgeven en zelf bij alle magazijnen ophalen. Een lek bij het
  portaal is dan een lek van alle brievenbussen. Met de portaalsessie als anker verschillen H en K
  vooral in waar de sleutel van de app staat (R).
- **XSS in het portaal krijgt meer dan nu.** Nu kan script alleen op de pagina van de Berichten-app de
  niet-exporteerbare sleutel gebruiken, en `/credential` weigert een andere sleutel dan die van de
  registratie. Bij H krijgt elke XSS ergens in het portaal een bewijs op een eigen sleutel, en haalt
  daarmee minuten lang op, buiten het apparaat. Daarom: de Berichten-app en het uitgifte-endpoint op
  een eigen origin, met een `__Host-`-cookie, een strikte CSP en Trusted Types, en een controle op
  `Origin` en `Sec-Fetch-Site` (R).
- **"Dezelfde site" beschermt op een gedeeld hostingdomein niet.** `rijksapps.nl` staat niet op de
  Public Suffix List, dus op ZAD is elk project dezelfde site (P). Cookies krijgen `__Host-`; CORS met
  credentials alleen voor een vaste lijst van origins, nooit `*`.
- **DBSC verkort het venster, het sluit het niet.** Waar DBSC bestaat, werkt een kopie van tijdens de
  sessie nog tot de kortlevende cookie verloopt, plus de staart. DBSC bindt alleen cookies van de site
  waar de sessie is geregistreerd; het uitgifte-endpoint moet achter die cookie zitten. Het helpt niet
  tegen XSS.
- **Het bewijs past niet op ondernemers.** FSC voor Burgers geeft het bewijs de claims `bsn`,
  `given_name` en `family_name` (§4.3.1) (P). eHerkenning levert een onderneming (KvK-nummer of
  RSIN), een handelende persoon (pseudoniem) en een machtiging. Daar kent de standaard geen claims
  voor (vraag 7). Het betrouwbaarheidsniveau staat ook niet in het bewijs: een magazijn kan het niet
  toetsen.
- **Binnen criterium D2 op de staart na.** Het bewijs wordt tijdens de sessie uitgegeven, maar geldt
  tot 5 minuten na een time-out door inactiviteit, en het bevat het BSN. Of die staart mag, is vraag 5.
- **De server ziet het sluiten van een tabblad niet**, terwijl de regels van DigiD de sessie dan
  laten vervallen. Dat geldt voor het hele portaal.
- **In de demo is er geen portaalinlog:** de persona-keuze is geen authenticatie. De demo toont het
  verloop, niet de bescherming.
- **Kosten in de bouw: middelgroot.** De koppeling met het portaal, de sleutel per pagina in plaats
  van in IndexedDB, het korte bewijs met het plafond, en intrekken bij het uitloggen.

### J. Via de berichtenuitvraag

De bestaande route: de gebruiker logt in op het portaal, en de berichtenuitvraag haalt de berichten
op. In de browser staat geen sleutel en geen bewijs, alleen de portaalsessie.

- **Volgt de webstandaard.** Dit is een "backend for frontend" (BFF): alle tokens blijven op de
  server, en de browser praat alleen met de eigen backend. RFC 10017 §6.1.4.3: "strongly recommended
  for business applications, sensitive applications, and applications that handle personal data"
  (P).
- **Haalt de portaalmaat**, en past zonder uitleg binnen criterium D2: er is geen bewijs in de browser,
  en dus geen staart.
- **XSS in het portaal** werkt alleen zolang het script in de browser draait, en kan niet buiten het
  apparaat ophalen.
- **Geen brievenbus van de gebruiker.** De berichtenuitvraag leest de berichten en bewaart ze tijdens
  de sessie. Berichten op het apparaat van de gebruiker horen daar niet bij.

### Bij H: een versleutelde cache van berichten

De app bewaart nu geen berichten. Voor het idee van de brievenbus zou zij ze bewaren in IndexedDB,
versleuteld. De vraag is waar de sleutel van die cache staat:

| Waar de sleutel staat | Kopie van het profiel | Zelf te openen, zonder server? | Dekking |
|---|---|---|---|
| In het profiel, zoals de sleutel van de app nu | Leest alles | Ja | Alles |
| Afgeleid van een pin | Offline te raden | Ja | Alles |
| Bij een server, vrijgegeven op de portaalsessie | Alleen versleutelde tekst; een kopie van tijdens een sessie leest alles | Nee | Alles |
| Bij een server, alleen direct na de inlog | Alleen versleutelde tekst | Nee | Hangt af van de bouw van het portaal |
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
  - Proton doet het op de sessie: de versleutelde gegevens lokaal, de sleutel bij de server,
    vrijgegeven op de bewaarde sessie (P). Die sessie leeft daar weken, en daarom werkt een
    profielkopie bij Proton.
- **De sleutel komt nooit als leesbare bytes in de pagina.** De server pakt hem in met een sleutel die
  de pagina in het geheugen maakt, en de pagina importeert hem met `unwrapKey` als niet-exporteerbaar.
  Anders leest XSS hem uit. Een kopie van de hele schijf kan hem nog in het wisselbestand vinden.
- **Ook de metadata versleuteld:** afzender, onderwerp, datum, status. Dus geen indexen op leesbare
  velden; de app bouwt de lijst na het ontsleutelen in het geheugen. Aantal en grootte blijven
  zichtbaar.
- **Eén sleutel per cache, niet per gebruiker**, met een willekeurig id in het profiel. De vrijgave
  hangt aan de ingelogde identiteit, niet aan dat id.
- **De sleuteldienst kent de gebruiker onder een pseudoniem**, niet onder het BSN: het
  BSNk-pseudoniem per dienst, of bij eHerkenning het pseudoniem van de handelende persoon. Bewaart hij
  toch een identificerend nummer na de sessie, dan valt hij onder D1 en D2 van de Checklist
  aansluiten, en geldt het DigiD-assessment ook voor hem.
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
| H | Rechtstreeks, op de portaalsessie | Tegengehouden na de sessie | Zo sterk als de inlog | De portaalinlog | Ja, maar het portaal kan zelf ophalen | Alles |
| J | Via de berichtenuitvraag | Tegengehouden na de sessie | Zo sterk als de inlog | De portaalinlog | Nee | Alles |
| K | De sleutel van de app bij een server | Tegengehouden na de sessie | Zo sterk als de inlog | De portaalinlog | Ja, maar het component kan zelf ophalen | Alles |

Elke cel "tegengehouden" geldt na de staart. D, E, F, G en K laten een registratie bestaan die de
sessie overleeft; of dat na DigiD mag, is vraag 5.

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
- De sterkste vorm is de passkey als inlog op het portaal, bovenop H of J: dan is voorwaarde 1 overal
  gehaald, ook zonder DigiD-middel buiten de browser. Of een eigen middel na DigiD mag, is vraag 5.
  Het ontwerp noemde een passkey al als inlog bij de App Manager, in plaats van DigiD bij
  herregistratie.

**F. Device Bound Session Credentials (DBSC).** De browser maakt een sleutel in de TPM of Secure
Enclave; de server geeft alleen een nieuwe kortlevende cookie als de browser bewijst dat hij die
sleutel heeft.

- Dekking: Chrome op Windows vanaf 145, algemeen in 146 (P); macOS gefaseerd vanaf 147 (S); Edge 147
  (P). Mozilla is negatief, WebKit heeft geen standpunt (P). Zonder TPM valt het terug op gewone
  cookies (P). De specificatie is een First Public Working Draft van augustus 2025.
- Stil: wie achter de ontgrendelde laptop zit, is binnen. De cookie zelf staat op schijf en werkt tot
  hij verloopt.
- Als laag onder H of J bindt DBSC de portaalsessie aan het apparaat (zie H).

**K. De sleutel van de app bij een server.** Een centraal component bewaart de sleutel en de
registratie, en ondertekent namens de gebruiker. De browser kiest de sessiesleutel zelf, dus de
berichten gaan rechtstreeks en versleuteld van het magazijn naar de browser (R).

- In het profiel staat geen sleutel, en het component ziet elke ophaalronde.
- Het component zou zelf kunnen ophalen: de handtekening op de challenge is niet aan de sessiesleutel
  van de browser gebonden. Dat kan de uitgever van het bewijs in elke optie ook. K zet er een partij
  met die macht bij, met een voorraad sleutels die bij een lek direct bruikbaar is. Bij H heeft het
  portaal die macht ook; het verschil is dat de sleutel van de app daar in de browser blijft.
- De sessie bij het component is een cookie in het profiel: een kopie gebruikt het component als
  ondertekenaar tot die sessie vervalt.
- Het component ziet welke magazijnen de gebruiker bevraagt, en valt het uit, dan kan niemand ophalen.
- Een afwijking van FSC voor Burgers, waar de sleutel bij de app hoort.

**Afgevallen:**

- **A. Een nieuw `registration_token` bij elke vernieuwing.** Het oude vervalt; biedt iemand met de
  juiste sleutel een vervallen token aan, dan zijn er twee kopieën en wordt de registratie
  ingetrokken. Dan hangt het ervan af wie het eerst vernieuwt: staat het origineel uit, dan vernieuwt
  alleen de kopie, en valt er niets op. Wel nodig zodra een registratie de sessie overleeft; de NL
  GOV-profielen vragen het bij public clients. Een eerste opzet is gebouwd en stilgelegd (branch
  `feature/registratie-token-rotatie`, nog niet gepusht).
- **B. Het netwerkadres.** Het adres van de echte gebruiker wisselt vaak, malware kan via de laptop
  van het slachtoffer naar buiten, en op ZAD ziet de App Manager alleen het adres van de router.
- **C. Een korte registratie.** Laat een venster van uren, in plaats van minuten.
- **I. Een clientcertificaat (mTLS).** Bindt alleen met de sleutel in een TPM of op een smartcard,
  en een website kan zo'n certificaat niet zelf uitgeven (R).

## Normen die meewegen

- **Geen propagatie of afgeleide of verlengde toegang na DigiD.** De persoonsgegevens uit het
  Besluit digitale overheid (art. 6 en 7) die na een DigiD-authenticatie beschikbaar komen, mogen
  alleen tijdens die sessie gebruikt worden. Later hergebruik, ook in afgeleide vorm, vraagt een
  nieuwe authenticatie op ten minste hetzelfde niveau én een systeem dat aan de
  beveiligingsrichtlijnen van DigiD voldoet (P, Checklist aansluiten op DigiD en DigiD Machtigen
  v1.0, criterium D2; bindend via de Aansluitvoorwaarden, art. 4.7 en 5.2; voor aansluitingen vanaf
  1 december 2022). Onze lezing (R): token, bewijs en cache zijn zo'n afgeleide vorm, in de browser
  én in een mobiele app.
- **Sessieduur bij DigiD.** Hooguit 15 minuten inactiviteit; de sessie vervalt ook bij uitloggen en
  als alle browserschermen of de app gesloten worden (P, dezelfde checklist, T10 voor web en A4 voor
  apps). Dezelfde 15 minuten gelden voor eHerkenning en eIDAS bij aansluiting via TVS, en TVS biedt
  geen SSO (P).
- **eHerkenning.** Een regel zoals D2 is niet gevonden; het doelbindingsartikel in de
  gebruiksvoorwaarden voor dienstverleners (GVDV 1.24, art. 22) richt zich op de deelnemers, niet op
  de dienstverlener. SSO is een keuze per dienst (art. 17), nooit bij niveau 4, en eist de
  dienstverlener een nieuwe authenticatie, dan moet de lopende worden beëindigd (P, afsprakenstelsel
  eToegang).
- **Betrouwbaarheidsniveau.** eIDAS (2015/1502, bijlage 2.2.1) eist voor "substantieel" twee
  factoren uit verschillende categorieën, en voor "hoog" bescherming tegen duplicatie (P). Een
  kopieerbare sleutel is één factor (R). De Berichtenbox voor bedrijven vraagt eHerkenning 2+ (P);
  dat is eIDAS-niveau laag, met twee factoren (P).
- **Webstandaard.** RFC 10017 (OAuth 2.0 for Browser-Based Applications, BCP 212, augustus 2026)
  beveelt voor applicaties met persoonsgegevens een BFF "strongly" aan (§6.1.4.3), en een
  token-mediating backend alleen als een BFF niet kan (§6.2.4.4) (P). OIDC NL GOV 1.0.1 §4.1.2: een
  browser-app "SHOULD follow" deze BCP (P).
- **NL GOV-profielen**, naar analogie, want de App Manager is geen OpenID Provider. OIDC NL GOV 1.0.1
  §7.2: refresh tokens bij public clients "SHOULD be avoided when possible"; anders roterend. §5.2.8:
  eenmalig of aan de afzender gebonden, verlopen bij inactiviteit, hooguit 6 uur. §7.1: token
  exchange voor tokens met een minimale scope. OAuth NL 1.1.0 §3.4: bij voorkeur een refresh token
  van hooguit 24 uur en, voor public clients, een access token van hooguit 15 minuten (P).
- **FSC voor Burgers** (werkversie 12 november 2026). §2.2.7: de legalisator MOET de identiteit van
  de gebruiker controleren, de gebruiker inzage geven, laten intrekken, en zelf intrekken bij gegronde
  signalen van misbruik. §2.3 noemt als identiteitscontrole DigiD, een digitale identiteit en
  controle in persoon. §4.3.1: het bewijs draagt `bsn`, `given_name` en `family_name`. §4.5.1
  beschrijft revocatie met een Token Status List (P). De gebruiker is een natuurlijk persoon;
  eHerkenning komt er niet in voor.
- **NCSC, U/WA.08:** sessies hebben een beperkte levensduur, en de server bewaakt de time-out (P).
  Voor een afnemer van DigiD is deze richtlijn verplicht (checklist, D1).

## Bij elke optie

- **Een overzicht van sessies, met uitloggen elders**, in het portaal. Dat is de invulling van inzage
  en intrekken uit §2.2.7 zolang er geen registratie de sessie overleeft; uitloggen trekt de
  openstaande bewijzen in. Bij opties met een registratie: een overzicht van activeringen.
- **Logging.** De uitgever legt elke uitgifte en intrekking vast, met de thumbprint, een id van het
  bewijs, en een afgeleid id van de portaalsessie waarbij het hoort. De magazijnen leggen het id van
  het bewijs per ophaalactie vast in het Logboek Dataverwerkingen. Nu is na een vastgestelde kopie
  niet te zeggen welke berichten de kopie ophaalde.
- **Een melding aan de gebruiker bij een inlog vanaf een nieuw apparaat**, buiten de browser om.
- **Het betrouwbaarheidsniveau in het bewijs.** FSC voor Burgers kent er geen claim voor. De uitgever
  geeft geen bewijs uit onder het niveau dat het stelseldocument eist, en het bewijs krijgt een `acr`
  (zoals OIDC NL GOV §5.2.5), zodat een magazijn een hoger niveau kan eisen.
- **Intrekken heeft een reactietijd:** de looptijd van een bewijs. Revocatie met een Token Status
  List (§4.5.1) verkort die.
- **Bij het verlaten van de pagina wist de app geheugen en scherm**, en de app stuurt
  `Cache-Control: no-store`.

## Privacy

- **De cache en de sleuteldienst zijn nieuwe verwerkingen, waarvoor een DPIA naar verwachting
  verplicht is:** grote schaal, nieuwe technologie, en berichten van meerdere magazijnen in één
  overzicht (R). Toetsen aan de AP-lijst van verplichte DPIA's, met het Model DPIA Rijksdienst.
- **Verwerkingsverantwoordelijke** voor de cache op het apparaat en voor de sleuteldienst is de
  organisatie die het portaal levert, omdat zij versleuteling, synchronisatie en wissen bepaalt (R).
  Draait een andere organisatie de App Manager of de sleuteldienst, dan is een regeling volgens AVG
  art. 26 nodig. De magazijnen blijven verantwoordelijk voor de berichten bij de bron.
- **Bewaartermijn** vastleggen en afdwingen door de sleutel te vernietigen. Berichten kunnen gegevens
  van derden bevatten, zoals werknemers van de ondernemer. Opslag op het apparaat ook toetsen aan
  Telecommunicatiewet art. 11.7a.
- **Een vastgestelde kopie is mogelijk een datalek** (AVG art. 4 lid 12 en art. 33: melden binnen 72
  uur; art. 34 voor de betrokkene). Vast te leggen: wie beoordeelt, en wie meldt.
- **Passkey:** de App Manager krijgt geen biometrische gegevens, alleen een publieke sleutel, een
  id en de vlag dat de gebruiker geverifieerd is.

## Toegankelijkheid en gebruikers

- **Einde van de sessie:** waarschuwen en laten verlengen (WCAG, succescriterium 2.2.1); dat doet het
  portaal. Het vaste maximum is niet te verlengen.
- **Pin:** een pin onthouden is een cognitieve functietest (WCAG 2.2, succescriterium 3.3.8, nog niet
  wettelijk verplicht). Het pinveld moet dan werken met een wachtwoordmanager; dat botst met het doel
  van de pin.
- **Nog niet onderzocht bij ondernemers:** hoe vaak en met wie zij het portaal gebruiken. Denk aan
  gedeeld gebruik binnen een onderneming, een passkey in het privé-account van een medewerker die
  vertrekt, en kantoor-pc's zonder TPM.

## Niet uitgezocht

- Of een profielkopie op een andere machine werkt, per browser en besturingssysteem.
- Welke gegevens criterium D2 precies dekt (Besluit digitale overheid, art. 6 en 7).
- Of DigiD en eHerkenning een gevraagde nieuwe authenticatie (`ForceAuthn`) door de hele keten
  honoreren.
- Hoe het doelportaal is gebouwd (één pagina of meerdere); dat bepaalt of vrijgave van de
  cachesleutel "alleen direct na de inlog" werkbaar is.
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
- eHerkenning: [Afsprakenstelsel eToegang](https://afsprakenstelsel.etoegang.nl/) (GVDV 1.24, use
  cases Single Sign-On),
  [eHerkenning, betrouwbaarheidsniveaus](https://www.eherkenning.nl/en/service-providers/clients-in-europe-eidas).
- Niveaus: [eIDAS 2015/1502](https://eur-lex.europa.eu/eli/reg_impl/2015/1502/oj),
  [Berichtenbox voor bedrijven](https://ondernemersplein.overheid.nl/berichtenbox-voor-bedrijven/berichtenbox-voor-bedrijven-aanmaken/).
- Standaarden: [RFC 10017 (OAuth 2.0 for Browser-Based Applications)](https://www.rfc-editor.org/rfc/rfc10017.txt),
  [RFC 8693 (Token Exchange)](https://www.rfc-editor.org/rfc/rfc8693.txt),
  [OAuth NL 1.1.0](https://gitdocumentatie.logius.nl/publicatie/api/oauth/),
  [OIDC NL GOV 1.0.1](https://gitdocumentatie.logius.nl/publicatie/api/oidc/),
  [FSC voor Burgers](https://docs.fsc4b.nl/specs/protocol/),
  [RFC 9449 (DPoP)](https://www.rfc-editor.org/rfc/rfc9449.txt),
  [NCSC, ICT-beveiligingsrichtlijnen voor webapplicaties](https://www.ncsc.nl/api/media/sites/default/files/Richtlijn%20ICT%20beveiligingsrichtlijnen%20webapplicaties%2007-24_0.pdf),
  [WCAG 2.2, 3.3.8](https://www.w3.org/WAI/WCAG22/Understanding/accessible-authentication-minimum.html),
  [WCAG 2.2, 2.2.1](https://www.w3.org/WAI/WCAG22/Understanding/timing-adjustable.html),
  [Public Suffix List](https://publicsuffix.org/list/public_suffix_list.dat).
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
