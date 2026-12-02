# Een gekopieerde Berichten-app onbruikbaar maken

**Status:** Concept, ter bespreking in het team

Ontwerpnotitie, nog zonder code. Hoort bij rechtstreeks ophalen
([ontwerp](2026-10-27-rechtstreeks-ophalen-design.md), MinBZK/MijnOverheidZakelijk#1213).

## Aanleiding

De Berichten-app bewaart drie dingen in IndexedDB van de browser:

- de sleutel van de app (WebCrypto, P-256, niet-exporteerbaar);
- het `registration_token`, waarmee de app bij de App Manager een vers bewijs haalt;
- het bewijs zelf (het credential), waarmee de app bij de magazijnen ophaalt.

"Niet-exporteerbaar" betekent alleen dat script de sleutel niet kan uitlezen. De browser schrijft
hem wel naar het profiel op schijf. Wie de profielmap kopieert (malware, of iemand met toegang tot de
laptop), heeft in dezelfde browser op een andere machine een volwaardige tweede app. Het ontwerp
noemde die grens al bij de keuze voor de browsersleutel; bronnen buiten het project bevestigen hem
(zie "Bronnen").

Wat een kopie nu oplevert:

| | Hoe lang |
|---|---|
| Berichten ophalen met het bewijs uit de kopie | Tot het bewijs verloopt: standaard 1 uur, instelbaar tot 24 uur |
| Zelf een vers bewijs halen met het `registration_token` | Tot de registratie verloopt: standaard 1 dag, op ZAD nu 1 uur, instelbaar tot 30 dagen |
| Daarna | Opnieuw activeren, en dat vraagt DigiD of eHerkenning |

Een bewijs dat vlak voor het einde van de registratie is uitgegeven, geldt nog zijn volle looptijd.
Er is geen revocatie: niemand kan een kopie stoppen.

## De eis

Een kopie moet onbruikbaar zijn **zonder wedstrijd**: niet "wie het eerst vernieuwt, wint", en ook
niet als de laptop van het slachtoffer uit staat. Juist dat laatste is voor een aanvaller makkelijk
te regelen.

## Het principe

Zonder handeling van de gebruiker en zonder binding aan hardware kan de App Manager een kopie niet
onderscheiden van het origineel zodra het origineel stil ligt. Alles wat op het apparaat staat, kan
gekopieerd worden. Alles wat de app automatisch doet, kan de kopie ook.

Er zijn dus drie soorten oplossing:

1. **Een handeling per gebruik**: iets dat niet in het profiel staat, zoals een pin of een passkey.
2. **Binding aan hardware**: een sleutel in de TPM of Secure Enclave die niet te kopiëren is.
3. **Het venster accepteren en klein houden**: korte looptijden, dus vaker opnieuw DigiD.

Geen enkele optie helpt tegen malware die actief op het apparaat draait terwijl de gebruiker de app
gebruikt. Die kan meekijken met elke sessie.

## Opties

### A. Een nieuw `registration_token` bij elke vernieuwing

Elke vernieuwing geeft een nieuw token; het oude vervalt. Biedt iemand met de juiste sleutel een
vervallen token aan, dan zijn er twee kopieën, en trekt de App Manager de registratie in.

- **Voldoet niet aan de eis.** Het is precies een wedstrijd: wie het eerst vernieuwt, heeft het
  geldige token. Staat het origineel uit, dan vernieuwt alleen de kopie, en valt er niets op.
- **Wel nuttig als tweede laag**: twee kopieën die allebei actief zijn, vallen op.
- **Kosten:** een afwijking van FSC voor Burgers 4.4.1 (daar blijft het token gelijk). Zonder
  gratieperiode trekt een verloren antwoord op een vernieuwing de registratie van de echte app in.
  Tabbladen moeten vernieuwen op elkaar afstemmen (`navigator.locks`).
- **Stand:** half gebouwd, als lokale WIP-commit op `feature/registratie-token-rotatie`, niet
  gepusht. Gestopt toen bleek dat het de eis niet haalt.

### B. Binden aan het netwerk (IP-adres)

Ander netwerk dan bij de vorige vernieuwing: opnieuw DigiD.

- **Valse alarmen:** het adres van de echte gebruiker wisselt vaak: wifi naar 4G, thuis naar kantoor,
  VPN, IPv6-privacyadressen die dagelijks wisselen.
- **Geen grens:** malware kan via de laptop van het slachtoffer naar buiten, met hetzelfde adres.
- **Op ZAD nu niet mogelijk:** de App Manager ziet daar alleen het adres van de router.
- **Privacy:** een IP-adres per registratie bewaren is een persoonsgegeven.

Geen van de bronnen noemt IP-binding als oplossing. In combinatie met hardwarebinding (F) wordt het
wel gebruikt als extra signaal.

### C. Korte registratie

- **Voldoet niet aan de eis**, maar verkleint het venster: een kopie werkt hooguit tot het einde van
  de registratie.
- **Kosten:** de gebruiker logt even vaak opnieuw in met DigiD als de registratie kort is.
- Altijd zinvol als aanvulling, net als het bewijs niet langer laten gelden dan de registratie.

### D. Pin, getoetst door de App Manager

Bij het activeren kiest de gebruiker een pin. Een gebruiksperiode begint met de pin; de App Manager
toetst hem en trekt de registratie in na vijf fouten. Binnen de periode vernieuwt de app stil.

- **Voldoet aan de eis**: de kopie heeft sleutel en token, maar geen pin. Raden kan alleen online,
  dus de limiet houdt het tegen.
- **Werkt in elke browser.**
- **Kosten voor de gebruiker:** een pin per bezoek, zoals de DigiD-app en bank-apps. Pin vergeten is
  opnieuw activeren.
- **Kosten in de bouw:** de App Manager bewaart per registratie een pin-hash (bijvoorbeeld Argon2) en
  een teller; het bewijs gaat alleen nog in het geheugen (zie "Bij elke optie").

### E. Passkey bij de App Manager

Zoals D, maar met een passkey (WebAuthn, met verificatie van de gebruiker) in plaats van een pin: een
vingerafdruk, gezicht of Windows Hello per bezoek.

- **Voldoet aan de eis**: de passkey staat niet in de profielmap van de browser, maar in Windows Hello,
  de iCloud-sleutelhanger, Google Wachtwoordbeheer of op een telefoon.
- **Werkt in alle grote browsers**, en is voor de gebruiker sneller dan een pin. Zonder passkey op het
  apparaat: via de telefoon (QR-code), of terugvallen op D.
- **Kanttekening:** gesynchroniseerde passkeys gaan via de cloud naar andere apparaten van dezelfde
  gebruiker. Dat is een ander risico dan een gekopieerd profiel: het vraagt het account van de
  gebruiker bij Apple of Google.
- **Verhouding tot het ontwerp:** de verkenning bij #1213 wees passkeys af voor het ondertekenen bij
  honderd magazijnen (honderd gebaren). Een passkey als inlogmiddel bij de App Manager stond daar als
  optie voor later. Dit is die optie: één gebaar per bezoek, de magazijnen merken er niets van.
- **Afwijking van de standaard:** FSC voor Burgers kent bij het vernieuwen geen handeling van de
  gebruiker. Die stap komt er bij de App Manager bij.

### F. Device Bound Session Credentials (DBSC)

De browser maakt een sleutel in de TPM of Secure Enclave; de App Manager geeft alleen een nieuwe
kortlevende sessiecookie als de browser bewijst dat hij die sleutel heeft. Een gekopieerd profiel kan
dat niet.

- **Voldoet aan de eis, maar niet landelijk:**

  | Browser | Stand |
  |---|---|
  | Chrome | Algemeen beschikbaar op Windows sinds 145/146; macOS volgt |
  | Edge | Chromium; de bronnen verschillen over versie en beschikbaarheid |
  | Firefox | Mozilla is negatief (`mozilla/standards-positions#912`, gesloten) |
  | Safari | Geen standpunt (`WebKit/standards-positions#281`, open, `concerns: usability`) |

  Zonder TPM valt DBSC terug op gewone cookies. De specificatie is een Editor's Draft.
- **Wel een goede extra laag** waar het beschikbaar is, zonder handeling van de gebruiker.

### G. Een native app

Waar FSC voor Burgers voor bedoeld is: de sleutel in de Secure Enclave of StrongBox, met attestation.
Niet te kopiëren. Buiten deze demo, die bewust een webapp is.

## Bij elke optie die de eis haalt (D, E, F)

- **Het bewijs alleen in het geheugen** en niet in IndexedDB. Anders heeft een kopie nog steeds een
  bewijs dat tot een uur werkt.
- **Het bewijs niet langer dan de registratie.**
- **Een eigen melding bij intrekken** ("mogelijk is deze app gekopieerd"), in plaats van dezelfde
  afwijzing als bij een verlopen registratie.

## Advies

E, met D als terugval voor wie geen passkey kan gebruiken, plus het bewijs alleen in het geheugen. A
als tweede laag. F later, als extra laag waar het beschikbaar is.

## Vragen voor het team

1. Is één gebaar (passkey) of pin per bezoek acceptabel voor ondernemers? Hoe lang mag een
   gebruiksperiode duren?
2. Is het risico van gesynchroniseerde passkeys acceptabel, of willen we alleen passkeys die aan het
   apparaat gebonden zijn? Dat laatste kost dekking.
3. Hoort de extra stap bij de App Manager (dus bij VORijk en de standaard), of bij de app? En koppelen
   we de afwijking terug aan de auteurs van FSC voor Burgers, net als de andere afwijkingen?
4. Gaat A (rotatie) door als tweede laag, of wachten we tot E of D er is?
5. Hoe verhoudt dit zich tot revocatie (Token Status List), die nu buiten de eerste sprint staat?

## Bronnen

- Een gekopieerd profiel maakt een niet-exporteerbare sleutel weer bruikbaar, zonder vraag om
  authenticatie: [Burrow #78](https://github.com/Froussios/burrow-storage/issues/78).
- Niet-exporteerbaar houdt export tegen, geen gebruik:
  [happyview #498](https://github.com/gamesgamesgamesgamesgames/happyview/pull/498),
  [InfoQ, "The DPoP Storage Paradox"](https://www.infoq.com/articles/dpop-key-storage-unsolved-problem/).
- App-bound encryption in Chrome beschermt cookies, niet IndexedDB:
  [Browsertech Digest](https://buttondown.com/browsertech/archive/browsertech-digest-encrypting-offline-storage-for/).
- DBSC: [Chrome-blog](https://developer.chrome.com/blog/dbsc-windows-announcement),
  [W3C Editor's Draft](https://www.w3.org/TR/dbsc-1),
  [Mozilla standards-positions #912](https://github.com/mozilla/standards-positions/issues/912),
  [WebKit standards-positions #281](https://github.com/WebKit/standards-positions/issues/281).
