# Een gekopieerde Berichten-app onbruikbaar maken

**Status:** Concept, ter bespreking in het team

Ontwerpnotitie, nog zonder code. Hoort bij rechtstreeks ophalen
([ontwerp](2026-10-27-rechtstreeks-ophalen-design.md), MinBZK/MijnOverheidZakelijk#1213).

Achter elke bewering uit onderzoek staat hoe zeker hij is: **(P)** primaire bron gelezen, **(S)**
secundaire bron, **(R)** eigen redenering. Niets hiervan is in een browser getest.

## Aanleiding

De Berichten-app bewaart in IndexedDB van de browser:

- de sleutel van de app (WebCrypto, P-256, niet-exporteerbaar);
- het `registration_token`, waarmee de app bij de App Manager een vers bewijs haalt;
- het bewijs zelf (het Verifiable Credential, VC), waarmee de app bij de magazijnen ophaalt;
- tijdens het activeren ook het sessietoken en de AES-sleutel van die sessie; het sessietoken staat
  dan ook in sessionStorage.

"Niet-exporteerbaar" betekent alleen dat script de sleutel niet kan uitlezen. De browser schrijft
hem wel naar het profiel op schijf. Wie de profielmap kopieert (malware, of iemand met toegang tot de
laptop), heeft een tweede app. Een project dat dit testte, kreeg de sleutel na kopiëren weer aan de
praat, binnen hetzelfde OS-account (S). Dat het ook op een andere machine werkt, is niet getest; we
gaan ervan uit, want Chrome versleutelt IndexedDB niet (S). Safari pakt zo'n sleutel mogelijk in met
een sleutel uit de Keychain; dat is niet nagegaan.

Wat een kopie nu oplevert:

| | Hoe lang |
|---|---|
| Berichten ophalen met het bewijs uit de kopie | Tot het bewijs verloopt: standaard 1 uur, instelbaar van 2 minuten tot 24 uur |
| Zelf een vers bewijs halen met het `registration_token` | Tot de registratie verloopt: standaard 1 dag, op ZAD nu 1 uur, instelbaar tot 30 dagen |
| Daarna | Opnieuw activeren. In de doelsituatie vraagt dat DigiD (eHerkenning is in de standaard nog open); in de demo is het een persona-keuze |

Niets houdt een kopie nu tegen: `/credential` toetst alleen de sessie, het token en de thumbprint van
de sleutel, en de kopie heeft alle drie. Een bewijs dat vlak voor het einde van de registratie is
uitgegeven, geldt nog zijn volle looptijd.

Stoppen kan nu alleen per toeval: opnieuw activeren met dezelfde sleutel verdringt de oude
registratie, en een herstart van de App Manager wist ze allemaal. **Activering wissen** helpt juist
niet: dat wist alleen lokaal, en de volgende activering maakt een nieuwe sleutel, zodat de oude
registratie voor de kopie blijft gelden. Afmelden bij de App Manager (4.4.1.2) en revocatie staan in
het ontwerp buiten de eerste sprint.

## De eis

Een kopie moet onbruikbaar zijn **zonder wedstrijd**: niet "wie het eerst vernieuwt, wint", en ook
niet als de laptop van het slachtoffer uit staat. Juist dat laatste is voor een aanvaller makkelijk
te regelen.

## Normen die meewegen

- **Betrouwbaarheidsniveau.** Activeren gebeurt met DigiD of eHerkenning. Daarna is de toegang één
  factor: iets wat op schijf staat. eIDAS (2015/1502) eist voor "substantieel" twee factoren uit
  verschillende categorieën, en voor "hoog" bescherming tegen duplicatie (P). Een kopieerbare sleutel
  houdt het niveau van het activeren dus niet vast (R). Welk niveau inzage in berichten vraagt, bepaalt
  de dienstverlener; de Berichtenbox voor bedrijven vraagt eHerkenning 2+ (S).
- **Sessieduur bij DigiD, eHerkenning en eIDAS.** Hooguit 15 minuten inactiviteit, daarna opnieuw
  authenticeren; de afnemer regelt dat zelf in (P, Functionele beschrijving TVS §3.5–3.6 en de
  DigiD-checklist testen).
- **Eigen middel na DigiD.** Volgens een nieuwsbericht uit 2022 mag een afnemer de gebruiker na één
  keer DigiD niet met een eigen pin of gezichtsherkenning binnenlaten (S). De primaire tekst is niet
  gevonden. Dit raakt de opties D en E en de registratie zelf: navragen bij Logius.
- **NL GOV-profielen.** OIDC NL GOV §7.2: refresh tokens bij een browser-app "SHOULD be avoided when
  possible"; anders eenmalig en roterend (§5.2.8, MUST), en verlopen bij inactiviteit, hooguit 6 uur.
  OAuth NL §3.4: refresh token hooguit 24 uur (P). De App Manager is geen OpenID Provider; dit is
  een vergelijking, geen directe eis.
- **FSC voor Burgers §2.2.7** (werkversie 12 november 2026): de gebruiker MOET inzage krijgen in wat
  er op zijn naam is uitgegeven en het kunnen intrekken (P).
- **NCSC, U/WA.08:** sessies hebben een beperkte levensduur, en de server bewaakt de time-out (P).

## Het principe

Zonder handeling van de gebruiker en zonder binding aan hardware kan de App Manager een kopie niet
onderscheiden van het origineel zodra het origineel stil ligt. Alles wat op het apparaat staat, kan
gekopieerd worden. Alles wat de app automatisch doet, kan de kopie ook.

**"De verbinding beveiligen" lost dit niet op.** De verbinding ís al gebonden: het bewijs noemt de
sleutel van de app (`cnf.jwk`), en elke sessie begint met een handtekening van die sleutel. Dat is
hetzelfde idee als DPoP (RFC 9449) en de certificaatgebonden tokens van FSC. Binding helpt tegen een
gestolen token, niet tegen een gekopieerde sleutel: de kopie zet met dezelfde sleutel een eigen,
geldige verbinding op. Binden aan de TLS-verbinding zelf kan vanuit een browser niet meer; Token
Binding (RFC 8471) is uit alle browsers verdwenen (S). Wat overblijft is het netwerkadres (optie B)
of een sleutel in hardware (opties F, G en I).

Geen enkele optie helpt tegen malware die actief op het apparaat draait terwijl de gebruiker de app
gebruikt. Die kan meekijken met elke sessie.

## Hoe anderen het doen

| Dienst | Werkt een profielkopie? | Waarmee beschermd |
|---|---|---|
| Internetbankieren (web) | Nee na afloop van de sessie; tijdens de sessie minuten | Niets blijvends in de browser. De sessie verloopt op de server (PSD2: 5 minuten inactiviteit, P), en elk bezoek vraagt een middel buiten de browser: app, scanner of security key |
| Gmail in Chrome op Windows met TPM | Nee | DBSC (P) |
| Gmail in andere browsers | Ja, tot detectie (R) | Risicodetectie, opnieuw inloggen bij gevoelige acties |
| Proton Mail (web) | Ja (R, uit hun broncode) | Hun threat model sluit een gecompromitteerd apparaat uit (P). Wel: sessieoverzicht met intrekken |
| Microsoft, onbeheerde browser | Ja, tot detectie (R) | Risicodetectie; binding aan TPM alleen op beheerde apparaten (P) |
| Wachtwoordmanagers (web) | Nee zolang vergrendeld | Hoofdwachtwoord per sessie; een lokale pin is offline te raden (S) |

Twee lessen. De bank beveiligt niet de verbinding, maar bewaart niets: de blijvende registratie zit
bij banken in de mobiele app, met een sleutel in hardware en een pin. En geen van de onderzochte
diensten haalt onze eis in een willekeurige browser zonder handeling van de gebruiker; Google zegt
zelf dat software alleen het stelen van cookies niet kan voorkomen (P).

## Opties

| | Optie | Haalt de eis? | Handeling van de gebruiker | Dekking |
|---|---|---|---|---|
| A | Nieuw token bij elke vernieuwing | Nee | Geen | Alles |
| B | Netwerkadres | Nee | Opnieuw inloggen bij elke wissel | Alles |
| C | Korte registratie | Nee, verkleint het venster | Vaker inloggen | Alles |
| D | Pin, getoetst door de App Manager | Alleen bij een kale kopie | Pin per bezoek | Alles |
| E | Passkey bij de App Manager | Ja, met kanttekeningen | Gebaar per bezoek | Breed, niet overal |
| F | DBSC | Ja, waar het bestaat | Geen | Chrome en Edge, met TPM of Secure Enclave |
| G | Native app of wallet | Ja | Pin of biometrie | iOS, Android |
| H | Niets bewaren | Ja | Inloggen per bezoek | Alles |
| I | Clientcertificaat (mTLS) | Ja met sleutel in TPM of smartcard | Certificaat kiezen | Niet landelijk uit te geven |

### A. Een nieuw `registration_token` bij elke vernieuwing

Elke vernieuwing geeft een nieuw token; het oude vervalt. Biedt iemand met de juiste sleutel een
vervallen token aan, dan zijn er twee kopieën, en trekt de App Manager de registratie in.

- **Voldoet niet aan de eis.** Het is een wedstrijd: wie het eerst vernieuwt, heeft het geldige
  token. Staat het origineel uit, dan vernieuwt alleen de kopie, en valt er niets op.
- **Wel nodig zodra er een registratie blijft bestaan:** twee actieve kopieën vallen op, en de NL
  GOV-profielen eisen het voor browser-apps (OIDC NL GOV §5.2.8).
- **Kosten:** een afwijking van FSC voor Burgers 4.4.1, waar het token gelijk blijft. Zonder
  gratieperiode trekt een verloren antwoord de registratie van de echte app in. Tabbladen moeten
  het vernieuwen op elkaar afstemmen.
- **Intrekken is geen revocatie:** een bewijs dat al is uitgegeven, blijft geldig tot het verloopt.
- **Stand:** een eerste opzet is gebouwd en stilgelegd toen bleek dat rotatie de eis niet haalt.

### B. Het netwerkadres

Ander netwerk dan bij de vorige vernieuwing: opnieuw inloggen.

- **Valse alarmen:** het adres van de echte gebruiker wisselt vaak: wifi naar 4G, thuis naar kantoor,
  VPN, IPv6-privacyadressen.
- **Geen grens:** malware kan via de laptop van het slachtoffer naar buiten, met hetzelfde adres.
- **Op ZAD nu niet mogelijk:** de App Manager ziet daar alleen het adres van de router.
- **Privacy:** een IP-adres per registratie bewaren is een persoonsgegeven.

Google en Microsoft gebruiken het netwerk als signaal voor een extra controle, niet als harde
binding. Zo kan het ook hier: een netwerkwissel als aanleiding voor de handeling uit D of E.

### C. Korte registratie

Verkleint het venster, maar haalt de eis niet: zolang de registratie loopt, werkt de kopie. Altijd
zinvol als aanvulling, net als het bewijs niet langer laten gelden dan de registratie. De uiterste
vorm, helemaal geen registratie bewaren, is optie H.

### D. Pin, getoetst door de App Manager

Bij het activeren kiest de gebruiker een pin. Een gebruiksperiode begint met de pin; de App Manager
toetst hem en trekt de registratie in na vijf fouten (dezelfde grens als PSD2, RTS art. 4(3)(b)).

- **Haalt de eis alleen bij een kale kopie.** Malware die het profiel steelt, logt vaak ook
  toetsaanslagen. Kopie plus pin werkt daarna ook als het slachtoffer uit staat (R).
- **Werkt in elke browser**, en is de enige optie met een handeling die we helemaal zelf beheersen.
- **De pin mag alleen bij de server getoetst worden.** Een pin die lokaal iets ontsleutelt, is offline
  te raden; bij een wachtwoordmanager viel een pin van vier cijfers zo in seconden (S).
- **Opslag:** een hash van een korte pin is na een lek van de database te kraken. De verifier hoort
  daarom ook een geheim van het apparaat of een sleutel in een HSM nodig te hebben. Minimale lengte,
  een lijst van verboden pins, en de pin nooit in een log.
- **Kosten voor de gebruiker:** een pin per bezoek; pin vergeten is opnieuw activeren. Een kopie kan
  de registratie met vijf foute pogingen laten intrekken. Dat hindert de gebruiker, maar stopt ook de
  kopie.
- **Mogelijk niet toegestaan** na DigiD; zie "Normen die meewegen".

### E. Passkey bij de App Manager

Zoals D, maar met een passkey (WebAuthn) in plaats van een pin: vingerafdruk, gezicht, of de pin van
het apparaat. De App Manager eist verificatie van de gebruiker (`userVerification: required`) en
toetst dat die heeft plaatsgevonden.

- **Waarom het een kopie tegenhoudt:** niet omdat de passkey buiten het profiel staat, want dat is
  niet overal zo. Wel omdat het gebruik iets vraagt dat niet in het profiel staat: een sleutel in de
  TPM of Secure Enclave, of verificatie van de gebruiker.
- **Dekking:**

  | Waar de passkey staat | Houdt een profielkopie tegen? |
  |---|---|
  | Windows Hello, iCloud-sleutelhanger, security key | Ja; buiten het profiel |
  | Google Wachtwoordbeheer in Chrome, Windows of macOS | Ja; het record staat in het profiel, de apparaatsleutel in TPM of Secure Enclave (P, Chromium-broncode) |
  | Google Wachtwoordbeheer in Chrome op Linux | Alleen door een pin die Google toetst; de apparaatsleutel staat in het profiel (P) |
  | Extensie van een wachtwoordmanager | Niet als die ontgrendeld blijft of met een lokale pin opent; de App Manager ziet het verschil niet (R) |
  | Firefox op Linux | Geen platform-passkey; alleen een losse security key (S) |

- **Gesynchroniseerde passkeys** gaan via de cloud naar andere apparaten. Malware die het profiel
  steelt, steelt ook de sessie bij Google of Microsoft (R). Een passkey die aan het apparaat gebonden
  is, heeft dat gat niet, maar kost dekking. ABN AMRO koos in 2026 voor een security key (S).
- **Variant zonder wijziging aan de App Manager:** sleutel en token lokaal versleutelen met de
  PRF-extensie van WebAuthn. Geen afwijking van de standaard, maar ook geen teller, geen intrekken, en
  ongelijke dekking in browsers (S).
- **Verhouding tot het ontwerp:** de verkenning bij MinBZK/MijnOverheidZakelijk#1213 wees passkeys af
  voor het ondertekenen bij honderd magazijnen. Het ontwerp noemde een passkey bij de App Manager als
  vervanging van DigiD bij herregistratie. Dit gebruikt hetzelfde middel als extra stap per bezoek.
- **Afwijking van de standaard:** FSC voor Burgers kent bij het vernieuwen geen handeling van de
  gebruiker.
- **Mogelijk niet toegestaan** na DigiD; zie "Normen die meewegen".

### F. Device Bound Session Credentials (DBSC)

De browser maakt een sleutel in de TPM of Secure Enclave; de server geeft alleen een nieuwe
kortlevende cookie als de browser bewijst dat hij die sleutel heeft. Een gekopieerd profiel kan dat
niet, ook niet als het slachtoffer uit staat, en de gebruiker merkt er niets van.

| Browser | Stand |
|---|---|
| Chrome | Windows met TPM sinds 145/146 (P); macOS gefaseerd, de bronnen verschillen (S) |
| Edge | 147 volgens de release notes (S) |
| Firefox | Mozilla is negatief (`mozilla/standards-positions#912`, gesloten) (P) |
| Safari | Geen standpunt (`WebKit/standards-positions#281`, open, `concerns: usability`) (P) |

- **Niet landelijk dekkend**, en zonder TPM valt het terug op gewone cookies. De specificatie is een
  First Public Working Draft.
- **Past niet op de huidige aanroep.** DBSC beschermt een cookie; `/credential` werkt met een token in
  een header, cross-origin, met CORS open voor elke origin. Het vraagt dus een sessie met een cookie
  bij de App Manager, en app en App Manager op dezelfde site.
- **Goede stille laag** waar het bestaat: een handeling is dan alleen nodig waar DBSC ontbreekt.

### G. Een native app of een wallet

Waar FSC voor Burgers voor bedoeld is: een sleutel die aan hardware gebonden is (4.4.2, stap 21).
Niet te kopiëren. Hieronder valt ook de EUDI- of NL-wallet, die de standaard in §2.2.7 noemt. Buiten
deze demo, die bewust een webapp is.

### H. Niets bewaren

Zoals een bank op het web. Elk bezoek begint met inloggen; sleutel, token en bewijs staan alleen in
het geheugen van het tabblad, niet in IndexedDB en niet in sessionStorage. De registratie leeft op
de server hooguit een gebruiksperiode.

- **Haalt de eis in elke browser**: na afloop valt er niets te kopiëren.
- **Geen nieuw inlogmiddel en geen afwijking van de standaard.** Het niveau blijft dat van DigiD of
  eHerkenning, en het past bij de 15 minuten van DigiD en bij OIDC NL GOV §7.2.
- **Kosten voor de gebruiker:** inloggen per bezoek, en ook na herladen of in een nieuw tabblad. In de
  demo is dat één klik; met DigiD een rondgang, met kosten per authenticatie.
- **Mildere variant:** de registratie wel in de browser laten, met een time-out op de server van 15
  minuten inactiviteit en een vast maximum. Een kopie werkt dan alleen tijdens of kort na gebruik, en
  haalt de eis dus niet helemaal. Het maximum is nodig, want de kopie houdt de sessie anders zelf
  in leven.
- **Kosten in de bouw:** klein. Een korte registratie is al instelbaar; de kluis gaat naar het
  geheugen.

### I. Clientcertificaat (mTLS)

Met de sleutel in een TPM of op een smartcard is de verbinding echt aan het apparaat gebonden. Een
website kan zo'n certificaat niet zelf uitgeven; dat vraagt beheerde werkplekken of kaarten met
middleware (R). Haalbaar voor een gesloten groep, niet voor alle ondernemers.

## Voor elke optie waarbij een registratie blijft bestaan (D, E, F)

- **De gebruiksperiode hangt aan een geheim dat alleen in het geheugen van het tabblad staat**, niet
  aan de registratie op de server. Anders werkt de kopie zonder pin of passkey zodra de echte gebruiker
  een periode opent. Herladen of een nieuw tabblad vraagt de handeling dus opnieuw.
- **Ook niet in sessionStorage:** de browser schrijft die naar schijf om tabbladen te herstellen (S).
  De stap met pin of passkey mag daarom niet via een navigatie naar de App Manager lopen, zoals het
  activeren nu doet.
- **De periode eindigt** na 15 minuten inactiviteit, na een vast maximum, en bij uitloggen.
- **Het bewijs alleen in het geheugen**, en niet langer geldig dan de registratie.
- **Rotatie (A) erbij.**
- **Een overzicht van geactiveerde apps, met intrekken**, na inloggen bij de App Manager
  (FSC voor Burgers §2.2.7), en afmelden bij de App Manager wanneer de gebruiker de activering wist.
- **Een eigen melding bij intrekken** ("mogelijk is deze app gekopieerd").

## Privacy

- **Passkey:** de App Manager krijgt geen biometrische gegevens, alleen een publieke sleutel, een
  id en de vlag dat de gebruiker geverifieerd is. Geen attestation vragen zonder noodzaak.
- **Pin-verifier, tellers, netwerkadres en het signaal "mogelijk gekopieerd"** zijn nieuwe
  verwerkingen: de pre-scan voor een DPIA bijwerken zodra er echte gegevens zijn.
- **Een vastgestelde kopie is mogelijk een datalek** (AVG art. 33). Een melding aan de gebruiker
  alleen is dan niet genoeg.

## Toegankelijkheid en gebruikers

- **Pin:** een pin onthouden is een cognitieve functietest (WCAG 2.2, 3.3.8). Het pinveld moet werken
  met een wachtwoordmanager en met plakken, of er moet een alternatief zijn.
- **Einde van een periode:** waarschuwen en laten verlengen (WCAG 2.2.1).
- **Passkey:** niet alleen biometrie; de pin van het apparaat telt ook.
- **Nog niet onderzocht bij ondernemers:** hoe vaak en met wie zij de app gebruiken. Denk aan gedeeld
  gebruik binnen een onderneming, een passkey in het privé-account van een medewerker die vertrekt, en
  kantoor-pc's zonder Windows Hello.

## Advies

1. **H als basis.** Het is de enige optie die de eis in elke browser haalt zonder nieuw inlogmiddel,
   het past bij de normen van DigiD en de NL GOV-profielen, en banken doen het zo. In de demo kost het
   de gebruiker niets.
2. **Geactiveerd blijven alleen bovenop een sleutel in hardware of een handeling:** F waar het
   bestaat, anders E met een passkey die aan het apparaat gebonden is. Eerst navragen bij Logius of
   een eigen middel na DigiD mag.
3. **D niet als enige handeling.** Een pin houdt een kale kopie tegen, geen malware die meeleest.
4. **Blijft er een registratie, dan altijd A, het overzicht met intrekken en de korte looptijden
   erbij.**

## Vragen

Voor het team:

1. Is inloggen per bezoek (H) acceptabel voor ondernemers? Zo nee: welke handeling per bezoek wel?
   Dit toetsen we met een prototype bij ondernemers, niet op aanname.
2. Welk betrouwbaarheidsniveau vraagt inzage in berichten, en moet dat na het activeren behouden
   blijven?
3. Gaat A (rotatie) door, ook als H de basis wordt?

Voor Logius:

4. Mag een afnemer na DigiD een eigen middel (pin of passkey) gebruiken voor volgende sessies? En
   geldt de 15 minuten inactiviteit ook voor een registratie zoals FSC voor Burgers die kent?

Voor VORijk en de auteurs van FSC voor Burgers:

5. De standaard gaat uit van een sleutel in hardware. Hoort er voor een webapp een profiel bij zonder
   blijvende registratie? En wie voert het overzicht met intrekken uit §2.2.7?

## Niet uitgezocht

- Of een profielkopie op een andere machine werkt, per browser en besturingssysteem; in het bijzonder
  Safari.
- De primaire tekst achter het verbod op een eigen middel na DigiD, en de regels van eHerkenning over
  sessies.
- Hoe ING en de DigiD-app het precies doen, en waarom Rabobank op het web 30 minuten hanteert.
- Het aandeel ondernemers met Chrome of Edge op hardware met een TPM.

## Bronnen

- Kopie van een profiel: [Burrow #78](https://github.com/Froussios/burrow-storage/issues/78),
  [InfoQ, "The DPoP Storage Paradox"](https://www.infoq.com/articles/dpop-key-storage-unsolved-problem/),
  [Elastic Security Labs](https://www.elastic.co/security-labs/katz-and-mouse-game).
- Banken en PSD2: [RTS 2018/389, art. 4](https://www.legislation.gov.uk/eur/2018/389/article/4),
  [EBA Q&A 2023_6949](https://www.eba.europa.eu/single-rule-book-qa/qna/view/publicId/2023_6949),
  [Corbado over ABN AMRO en Rabobank](https://www.corbado.com/blog/abn-amro-rabobank-security-keys).
- DigiD en sessies:
  [Functionele beschrijving TVS v1.1](https://www.dictu.nl/sites/default/files/2025-06/Functionele-beschrijving-TVS-v1.1.pdf),
  [DigiD-checklist testen](https://logius.nl/sites/default/files/public/bestanden/diensten/DigiD/DigiD-Checklist-Testen.pdf),
  [Computable, 6 oktober 2022](https://www.computable.nl/?p=36994),
  [NCSC, ICT-beveiligingsrichtlijnen voor webapplicaties](https://www.ncsc.nl/api/media/sites/default/files/Richtlijn%20ICT%20beveiligingsrichtlijnen%20webapplicaties%2007-24_0.pdf).
- Standaarden: [OAuth NL](https://gitdocumentatie.logius.nl/publicatie/api/oauth/),
  [OIDC NL GOV](https://gitdocumentatie.logius.nl/publicatie/api/oidc/),
  [FSC voor Burgers](https://docs.fsc4b.nl/specs/protocol/),
  [RFC 9449 (DPoP)](https://datatracker.ietf.org/doc/html/rfc9449).
- Gmail, Proton en Microsoft:
  [Google over DBSC](https://blog.google/security/protecting-cookies-with-device-bound-session-credentials/),
  [threat model van Proton](https://proton.me/blog/protonmail-threat-model),
  [Entra Token Protection](https://learn.microsoft.com/en-us/entra/identity/conditional-access/concept-token-protection),
  [Bitwarden-pin offline geraden](https://ambiso.github.io/bitwarden-pin).
- DBSC: [Chrome-blog](https://developer.chrome.com/blog/dbsc-windows-announcement),
  [W3C, First Public Working Draft](https://www.w3.org/TR/dbsc-1),
  [Mozilla standards-positions #912](https://github.com/mozilla/standards-positions/issues/912),
  [WebKit standards-positions #281](https://github.com/WebKit/standards-positions/issues/281),
  [Edge 147](https://learn.microsoft.com/en-us/microsoft-edge/web-platform/release-notes/147).
- Passkeys: [Unit 42](https://unit42.paloaltonetworks.com/passwordless-authentication/),
  [Corbado over PRF](https://www.corbado.com/blog/passkeys-prf-webauthn).
