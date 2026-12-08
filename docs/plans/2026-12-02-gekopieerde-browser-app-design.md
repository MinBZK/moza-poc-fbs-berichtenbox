# Een gestolen browserprofiel onbruikbaar maken voor de Berichten-app

**Status:** Concept, ter bespreking in het team

Ontwerpnotitie, nog zonder code. Hoort bij rechtstreeks ophalen
([ontwerp](2026-10-27-rechtstreeks-ophalen-design.md), MinBZK/MijnOverheidZakelijk#1213).

Deze notitie is gegenereerd met AI (Claude, van Anthropic): het onderzoek, de reviews en de tekst.
De opdrachtgever heeft de richting en de keuzes bepaald. Bronnen zijn grotendeels door AI-agents
gelezen; "(P)" betekent dat een agent de primaire bron las, niet dat een mens die heeft nagekeken.

Achter beweringen uit onderzoek staat hoe zeker ze zijn: **(P)** primaire bron gelezen, **(S)**
secundaire bron, **(R)** eigen redenering. Niets is in een browser getest.

## Kort

**Het idee.** Rechtstreeks ophalen maakt de Berichten-app de brievenbus van de gebruiker: de
berichten gaan zonder uitvraagsysteem ertussen naar de gebruiker, en die heeft ze bij zich. Met een
mobiele app werkt dat. Deze notitie zoekt of het in een browser ook kan.

**Het probleem.** De Berichten-app bewaart haar sleutel en tokens in het browserprofiel. Wie dat
profiel steelt, heeft een tweede app die uren tot dagen blijft werken. Zo'n diefstal is geen
theorie: infostealers doen het op grote schaal (zie "Hoe gewoon dit is").

**De uitgangspunten.** Het moet in een browser, en landelijk werken, dus in elke browser. De
gebruiker logt in op het portaal (MijnOverheid Zakelijk), en de Berichten-app is daar een onderdeel
van; een losstaande webapp is niet voorzien. Dat is een uitgangspunt van de opdrachtgever, nieuwer
dan het architectuurmodel en het ontwerp van 27 oktober; zie "Aanleiding". Uit de opdracht voor de
beproeving (MinBZK/MijnOverheidZakelijk#1213): "demo-ondernemers" halen rechtstreeks op, terwijl de
rest via de berichtenuitvraag blijft werken; "zo zijn beide inrichtingen naast elkaar te laten zien
en te vergelijken". Daarbij: "Web, geen mobiele app; authenticatie blijft uitgesteld".

**Twee maten.**

- **De eis:** een gestolen profiel is onbruikbaar, wat de echte gebruiker ook doet, ook als
  diens laptop uit staat.
- **De portaalmaat:** een profiel dat *na* de sessie is gestolen, is onbruikbaar, wat de echte
  gebruiker ook doet. Een profiel dat *tijdens* een sessie is gestolen, werkt in elk portaal tot
  die sessie eindigt, ook bij een bank.

**De kern.** Het model van FSC voor Burgers (één keer inloggen, daarna stil vernieuwen) is veilig
met een sleutel in hardware, zoals in een mobiele app. In een browser is de sleutel te kopiëren, en
geen enkele onderzochte dienst lost dat op zonder handeling van de gebruiker of binding aan
hardware. Zonder handeling en zonder hardware is op het web daarom alleen de portaalmaat haalbaar.

Met een handeling kan meer. Bindt de App Manager elke inlog aan één sleutel die alleen in het
geheugen van de pagina staat (H+, maatregel h), dan heeft een gestolen profiel de cookie maar
niet de sleutel. H+ haalt dan de eis voor wie alleen het profiel steelt. De prijs is een nieuwe
inlog bij elke paginalading. Tegen wie het geheugen meeleest, helpt het niet (R, niet getest).

**Twee wegen op het web.** Beide halen de portaalmaat, onder dezelfde voorwaarden aan inlog en
sessie (H+, voorwaarde 1 en 3): het inlogmiddel vraagt elke keer een factor buiten de browser
(vraag 9), en de keten honoreert een gevraagde nieuwe inlog (niet uitgezocht).

| | H+. Rechtstreeks, afgeschermd | J. Via de berichtenuitvraag |
|---|---|---|
| Wie haalt op | De browser, met een bewijs van 5 minuten | De berichtenuitvraag, op de server |
| Wie kan de berichten zien | De browser; wie de code van de Berichten-app levert of haar domein beheert; de App Manager als uitgever. Script in het portaal niet als de App Manager zelf laat inloggen (koppeling 1), wel met de inlogs die het portaal doorgeeft (koppeling 2) | De berichtenuitvraag en het portaal dat de berichten toont, tijdens de sessie |
| Waar de toegang wordt bewaakt | Bij elk magazijn apart, elk met een ingang aan het internet; elk magazijn ziet het IP-adres en de bezoektijden van de gebruiker | Op één plek; de magazijnen zien alleen de berichtenuitvraag |
| Berichten bij de gebruiker | Ja, in een versleutelde cache, als Logius die toestaat; anders nee | Nee |
| Profiel gestolen tijdens de sessie | Met maatregel h niets: de dief heeft de cookie, niet de sleutel. Zonder h alles tot het plafond (voorstel: 1 uur) plus 5 minuten, rechtstreeks bij de magazijnen | Alles in het portaal tot de sessie eindigt |
| XSS in de rest van het portaal | Bereikt niets via de pagina; bij koppeling 1 helemaal niets | Leest alles zolang het script draait, niet daarna |
| XSS in de Berichten-app zelf | Haalt op buiten het apparaat zolang het script draait, plus 5 minuten, en leest zolang de hele cache. Draait het tijdens het vrijgeven van de cachesleutel, dan houdt het die tot hij gewisseld of vernietigd is | Niet van toepassing: er is geen aparte app |
| Na uitloggen | Een staart van hooguit 5 minuten als de App Manager het uitloggen hoort (maatregel g); anders tot zijn plafond. Bij koppeling 1 is dat kanaal nog een keuze | Niets in de browser; de berichtenuitvraag wist de berichten als het portaal het einde meldt, anders na haar eigen timers |
| Binnen criterium D2 van DigiD | Open (vraag 7): de staart, de koppeling, de cache | Naar onze lezing ja (R): er is geen bewijs in de browser. Het doorgeven van de identiteit aan de berichtenuitvraag is dezelfde vraag 7 |
| De webstandaard (RFC 10017) | Token-mediating backend: het tweede patroon, alleen aanbevolen als een BFF niet kan. Een bewuste afwijking van de aanbeveling | BFF (backend for frontend: alle tokens op de server): "strongly recommended" voor persoonsgegevens |
| Het idee van de brievenbus | Twee van de drie eigenschappen met cache, anders één; de tweede alleen online en zolang de sleuteldienst meewerkt | Geen |

De voorwaarden, de koppelingen en de maatregelen a tot en met h staan onder "H+"; de letters van de
andere opties onder "De overige opties". DBSC (Device Bound Session Credentials) bindt een
sessiecookie aan het apparaat; zie optie F. Criterium D2 van DigiD verbiedt gebruik van gegevens uit
een DigiD-inlog na die sessie zonder nieuwe authenticatie; zie "Normen die meewegen".

**Twee voorgestelde besluiten.**

- **Voor de beproeving: H+ naast J.** Dat is wat de beproeving wil laten zien en vergelijken, en H+
  is de best verdedigbare vorm van rechtstreeks ophalen in een browser. Omdat de beproeving zonder
  authenticatie draait, toont zij het verloop van H+, niet de bescherming.
- **Voor productie op het web: J, of H+ als het team de afwijking aanvaardt** voor het idee van de
  brievenbus. Met maatregel h heeft H+ iets wat J niet heeft: de eis, voor wie alleen het profiel
  steelt. Rechtstreeks ophalen als brievenbus blijft in beide gevallen mogelijk in een mobiele
  app. Die haalt technisch alles als de App Manager de binding aan hardware controleert (key
  attestation), maar is evenmin landelijk: er blijven mensen zonder smartphone.

**Nog open.** Hoe de inlog bij de App Manager komt (vraag 5), of een inlog per paginalading
aanvaardbaar is (vraag 6), of een cache en de staart van een bewijs na de sessie mogen (vraag 7,
Logius en DICTU), en wat eHerkenning toestaat (vraag 8). De vragen 7 en 8 gelden ook voor een
mobiele app.

## Te besluiten

Voor het team:

1. **Voor de beproeving H+ naast J?** Voorstel: ja.
2. **Voor productie op het web: J, of H+?** H+ is rechtstreeks, houdt de berichten bij de gebruiker,
   en haalt met maatregel h de eis voor wie alleen het profiel steelt. Daar staat tegenover: een
   bewuste afwijking van de aanbeveling in RFC 10017 (§6.1.4.3), het restrisico van XSS in de
   Berichten-app, en toegang die elk magazijn apart bewaakt. J volgt de aanbeveling, maar is geen
   brievenbus van de gebruiker. Voorstel: J, tenzij het team de afwijking aanvaardt voor het idee
   van de brievenbus.
3. **Welke waarden?** Het portaal is de klok van de sessie; de 15 minuten inactiviteit zijn de
   grens van DigiD. Te kiezen: een vast maximum dat we van het portaal eisen, en, bij H+, een eigen
   plafond bij de App Manager en de looptijd van het bewijs. Voorstel: 1 uur, 1 uur, 5 minuten.

Alleen bij H+:

4. **De cache.** Mag een cache volgens Logius (vraag 7), komt de sleutel dan alleen vrij bij een verse
   inlog, aan de sleutel van die inlog (maatregel h), en daarna hooguit op een sessie die de
   sleuteldienst zelf met DBSC heeft gebonden? Wie draait de sleuteldienst? Voorstel: ja, en de App
   Manager.
5. **Hoe komt de inlog bij de App Manager?** Koppeling 1: de App Manager laat de gebruiker zelf
   inloggen; het portaal kan dan niets, maar de gebruiker logt twee keer in of de App Manager heeft
   een eigen aansluiting. Koppeling 2: het portaal draagt de inlog over, met een eenmalige code; één
   inlog, maar het portaal houdt macht. Geen voorstel; zie maatregel a.
6. **Eén sleutel per inlog (maatregel h)?** De App Manager geeft dan alleen bewijzen uit aan de
   sleutel die de Berichten-app na de inlog in het geheugen maakte. Een gestolen profiel heeft
   die sleutel niet, ook niet tijdens de sessie. De prijs: herladen of een nieuw tabblad vraagt een
   nieuwe inlog bij DigiD of eHerkenning. Voorstel: ja, na een proef in een browser; het is de enige
   gevonden manier om op het web de eis te halen.

Voorstel om te parkeren: rotatie van het `registration_token` (optie A, zie "Afgevallen"), tot een
registratie die de sessie overleeft is toegestaan.

Voor Logius en DICTU:

7. In deze vraag is een *assertion* de verklaring die DigiD na de inlog afgeeft (SAML), en een
   *bewijs* het credential dat de App Manager daarna aan de Berichten-app geeft.
   - Mag het portaal een DigiD-inlog overdragen aan de App Manager? In een assertion is de
     identiteit versleuteld voor de bedoelde dienstverlener (Stelsel Toegang SAML, P). Geldt dat ook
     voor het huidige koppelvlak van DigiD, en kan de App Manager zo'n assertion dan controleren?
   - Wanneer komt een assertion voor meer dan één audience (Stelsel Toegang SAML: "(future)")?
   - Mag de App Manager zelf afnemer zijn naast het portaal, en wat vraagt dat?
   - Vallen het bewijs, de staart van een bewijs met het BSN tot 5 minuten na de sessie, en een
     versleutelde cache van berichten onder criterium D2 van de Checklist aansluiten?
   - Is het doorgeven van de identiteit tijdens de sessie "propagatie" in de zin van D2? Dat raakt
     ook J, waar het portaal de identiteit aan de berichtenuitvraag geeft.
   - Telt een passkey of DBSC als nieuwe authenticatie? Maakt een inlog bij elke paginalading
     (maatregel h) de vraag over de staart kleiner?
   - Is er ruimte voor apps volgens FSC voor Burgers, ook mobiele?

Voor de beheerder van eHerkenning:

8. Kan dienstbemiddeling, het doorgeven van een identiteitsbevestiging aan een andere
   dienstaanbieder, voor de App Manager, en voor wie staat zij open? En mag één machtiging voor het
   portaal gelden als bevoegdheid bij elk magazijn?

Voor de opdrachtgever:

9. Welk betrouwbaarheidsniveau vraagt inzage in berichten? Wie na de sessie een profiel steelt,
   wordt bij de inlog alleen tegengehouden door een factor buiten de browser; dat is een eis aan het
   inlogmiddel. En: kloppen de drie eigenschappen waarin wij het idee van de brievenbus hebben
   uitgewerkt? De keuze tussen H+ en J hangt eraan.

Voor VORijk en de auteurs van FSC voor Burgers:

10. Hoe verhoudt het hergebruik van het `registration_token` (4.4.1) zich tot criterium D2 en de
   sessieregels van DigiD? Mag een portaal de identiteitsbron van de App Manager zijn (§2.3 noemt het
   niet)? Welke claims draagt een bewijs voor een ondernemer die met eHerkenning inlogt? Hoort er voor
   een webapp in een portaal een profiel bij zonder registratie die de sessie overleeft?

## Advies

Voor beide wegen:

1. **Niets bruikbaars op schijf na de sessie.** Geen sleutel, token of bewijs in het profiel; een
   sessie die op de server sterft.
2. **Een inlog met een factor buiten de browser, elke keer**, zonder SSO bij de inlogdienst, en
   gecontroleerd door de hele keten (zie H+, voorwaarde 1).
3. **De sessiecookie van het portaal zo sterk als kan:** met het voorvoegsel `__Host-Http-`,
   `Secure`, `HttpOnly` en `SameSite=Strict` (RFC 10017 §6.1.3.2, P), zonder `Expires` of `Max-Age`
   (R), en gebonden aan het apparaat met DBSC waar dat bestaat.
4. **Een overzicht van sessies met uitloggen, en logging** (zie "Bij elke optie").

Bij H+:

5. **De maatregelen a tot en met h.** De keuze voor de koppeling (a) en voor één sleutel per inlog
   (h) ligt bij het team (vraag 5 en 6).
6. **Een cache pas na het antwoord van Logius.**

Verder:

- Geen registratie die de sessie overleeft vóór het antwoord van Logius.
- Een pin niet als enige handeling.
- De sleutel van de app niet bij een server (optie K).
- Versleuteling van de schijf is een voorwaarde aan het apparaat die wij niet kunnen afdwingen; zij
  helpt niet bij een back-up of bij malware onder het account van de gebruiker.
- Vóór de notitie naar Logius en DICTU gaat: de diefstal van een profiel en maatregel h naspelen in
  een browser (zie "Verificatie"). De aanleiding en de hoofdconclusie rusten nu op redenering.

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

Dat laatste is een uitgangspunt van de opdrachtgever dat nog niet in de rest van de repository
staat. In het architectuurmodel (`docs/architecture/workspace.dsl`) is de Berichten-app een eigen
systeem "zonder Interactielaag of Berichten Uitvraag Systeem ertussen", gaan burger en ondernemer er
rechtstreeks heen, en laat de App Manager zelf inloggen bij DigiD en eHerkenning: dat is koppeling 1
van H+. Het ontwerp van 27 oktober zet de app op een eigen host. Blijft het uitgangspunt, dan volgen
het model en dat ontwerp.

"Niet-exporteerbaar" betekent alleen dat script de sleutel niet kan uitlezen. Firefox schrijft hem
zonder inpakken naar het profiel op schijf (P, broncode). Bij Chromium is het opslagformaat niet in
de broncode nagelezen: het genoemde bestand geeft het schrijven door aan een ander. Wel kreeg een
project dat het testte, de sleutel na het kopiëren van het profiel weer aan de praat, in Chromium
binnen hetzelfde OS-account (P). Een gestolen profiel werkt dus naar verwachting ook op een andere
machine (R). Safari pakt de sleutel in met een sleutel uit de Keychain (P, broncode); een gestolen
profiel zonder de Keychain is daar naar verwachting onbruikbaar (R).

Cookies zijn in Chromium beter beschermd dan deze sleutel: Chromium versleutelt ze met een sleutel
van het besturingssysteem (DPAPI en App-Bound Encryption op Windows, de Keychain op macOS), zodat
een gestolen profiel zonder die sleutel ze op een andere machine niet leest. In Firefox, en in
Chromium op Linux zonder keyring, zijn ze wel leesbaar (R, niet getest). De huidige opzet is op
Chromium onder Windows en macOS dus zwakker dan een gewone sessiecookie. Die bescherming geldt voor
wie alleen de bestanden heeft: malware op de machine zelf omzeilt App-Bound Encryption wel (zie "Hoe
gewoon dit is").

Wat een gestolen profiel nu oplevert:

| | Hoe lang |
|---|---|
| Berichten ophalen met het gestolen bewijs | Tot het bewijs verloopt: standaard 1 uur, instelbaar van 2 minuten tot 24 uur |
| Zelf een vers bewijs halen | Tot de registratie verloopt: standaard 1 dag, op ZAD nu 1 uur, instelbaar tot 30 dagen |
| Daarna | Opnieuw activeren. In de doelsituatie is dat inloggen; in de demo een persona-keuze zonder authenticatie |

Niets houdt een dief nu tegen: `/credential` toetst het token en de thumbprint van de sleutel. De
dief heeft beide en opent met de sleutel zelf een sessie.

Stoppen kan nu alleen per toeval: opnieuw activeren met dezelfde sleutel verdringt de oude
registratie, en een herstart van de App Manager wist ze allemaal. De knop **Activering wissen** helpt
juist niet: die wist alleen lokaal, en de volgende activering maakt een nieuwe sleutel, zodat de oude
registratie voor de dief blijft gelden.

## De eis en de dreiging

**De eis.** Een gestolen profiel moet onbruikbaar zijn, **wat de echte gebruiker ook doet**.
Het mag er dus niet van afhangen wie het eerst vernieuwt, de echte app of de dief. En het moet ook
gelden als de laptop van het slachtoffer uit staat: dan kan de echte app niets merken en niets
tegenhouden.

**De portaalmaat.** De gebruiker is ingelogd op het portaal, en die sessie staat als cookie in het
profiel. Een profiel dat tijdens een sessie is gestolen, werkt in het hele portaal tot de sessie
eindigt, waar de dief de cookie kan lezen; zie "Aanleiding" voor het verschil per browser. Voor wie
ook het geheugen of het account van de gebruiker heeft (aanvaller 2), geldt het in elk portaal. Voor
de Berichten-app in het portaal is de maat die zonder verdere handeling haalbaar is daarom: een
profiel dat na de sessie is gestolen, is onbruikbaar, wat de echte gebruiker ook doet. DBSC verkort
het venster van een diefstal tijdens de sessie. Een eigen inlog bij elk bezoek aan de berichten
sluit het alleen als de bevoegdheid daarna niet in een cookie zit, maar aan een sleutel in het
geheugen hangt; dat is maatregel h van H+.

Drie soorten aanvaller, oplopend:

1. **Alleen het profiel.** Bijvoorbeeld uit een back-up, van een schijf die iemand in handen
   krijgt, of van een fileserver waar het profiel doorlopend heen wordt gekopieerd (roaming
   profiles en profielcontainers bij een werkgever; beheerders kunnen daar lezen).
2. **Het profiel plus wat één keer is meegelezen.** Malware die eenmaal draait, zoals een
   infostealer, leest ook toetsaanslagen, opgeslagen wachtwoorden, cookies en het geheugen van de
   browser, en gebruikt dat later. Hetzelfde geldt voor wie een kopie van de hele schijf heeft met
   het wisselbestand, de slaapstand of een crashdump erop: "de laptop staat uit" is vaak de
   slaapstand.
3. **Malware die blijft draaien, script in het portaal (XSS), een kwaadwillende of gekaapte
   extensie, wie in het profiel kan schrijven, of iemand achter de ontgrendelde laptop.** Die kijkt
   mee met elke sessie. Geen enkele optie houdt dat tegen; wel bepaalt de optie hoe lang de toegang
   daarna nog duurt, en hoe ver die reikt.

De opties zijn beoordeeld op niveau 1 en 2. De vergelijking tussen H+ en J gaat daarnaast over XSS,
dat onder niveau 3 valt: daar verschilt niet of de aanvaller binnenkomt, maar hoe ver hij reikt.

**Hoe gewoon dit is.** Wat deze notitie een gestolen profiel noemt, is een bekende aanval. Wie een
sessiecookie steelt en hergebruikt, doet aan *session hijacking*; Google spreekt van *cookie theft*.
De gebruikelijke dader is een *infostealer*: malware die cookies, opgeslagen wachtwoorden en andere
gegevens uit de browser naar een server stuurt, waarna de buit (een *stealer log*) wordt verkocht.
Diefstal na het inloggen omzeilt elke tweede factor (S, Google). De schaal:

- Recorded Future vond in 2025 ongeveer 276 miljoen buitgemaakte inloggegevens met een actieve
  sessiecookie, zo'n 31% van wat malware stal (S).
- NordVPN telde van juni 2025 tot juni 2026 ruim 52 miljard gestolen cookies, waarvan zo'n 405
  miljoen van Nederlandse apparaten. Van die Nederlandse cookies werkte nog 7,41% (S).
- ESET zag in 2024 ruim 33.000 aanvallen met infostealers in Nederland, 17% meer dan in 2023, en
  schat het werkelijke aantal besmettingen veel hoger (S).
- Volgens de Verizon DBIR 2025 was 46% van de besmette systemen met zakelijke inloggegevens niet
  door de werkgever beheerd (S; uit samenvattingen, het rapport zelf is niet gelezen).

De cijfers komen van leveranciers die er een product voor verkopen, tellen niet hetzelfde en lopen
uiteen; de orde van grootte is wat telt. Een bekend geval: in maart 2023 opende een medewerker van
Linus Tech Tips een nep-pdf, nam malware de sessietokens uit Chrome en Edge mee, en werden de
YouTube-kanalen zonder wachtwoord of tweede factor overgenomen (S). Gevallen bij DigiD of
MijnOverheid zijn niet gevonden; dat zegt niet dat ze er niet zijn.

Twee lessen voor deze notitie (R):

- **Een sessie die verloopt, maakt de buit waardeloos.** Een stealer log wordt doorverkocht en vaak
  pas later gebruikt; van de Nederlandse cookies werkte nog geen 8%. Een sleutel met
  een registratie van dagen houdt zijn waarde wel. Daarom doet de eis ertoe, en daarom is het bewijs
  kort (maatregel c). Tegen malware die live meekijkt (aanvaller 3) helpt een korte looptijd niet.
- **Software in de browser houdt het niet tegen.** App-Bound Encryption in Chrome 127 (juli 2024)
  was binnen 45 dagen omzeild: via de debug-interface van Chrome, het geheugen van het
  netwerkproces, of SYSTEM-rechten, en later ook zonder verhoogde rechten (S). Google zegt zelf dat
  software alleen het niet kan voorkomen (P); daarom bestaat DBSC (optie F).

## Het idee: de brievenbus van de gebruiker

Bij de bestaande route haalt de berichtenuitvraag de berichten op en toont het portaal ze; de
berichten staan dan tijdens de sessie bij een centrale dienst. Rechtstreeks ophalen draait dat om. Wij
lezen het idee als drie eigenschappen (R, onze uitwerking van de opdracht; of zij kloppen, is
vraag 9):

1. **Rechtstreeks.** De berichten gaan van het magazijn naar de gebruiker. Geen centraal component
   leest of bewaart ze.
2. **Bij de gebruiker.** De gebruiker heeft zijn berichten op zijn eigen apparaat en kan ze
   teruglezen, ook als een magazijn niet antwoordt.
3. **Zelf te openen.** De gebruiker kan zijn berichten lezen zonder dat een centrale dienst daaraan
   meewerkt.

De derde eigenschap botst in een browser met de eis: wat zonder server te openen is, heeft zijn
sleutel op het apparaat, en wat op het apparaat staat, is te kopiëren.

In een browser geldt bij alle drie een voorbehoud: de server die de app levert, kan bij elk bezoek
andere code leveren en zo meelezen. En wie voor de identiteit instaat, kan een bewijs laten uitgeven
en zelf ophalen. Een mobiele app heeft het eerste niet per bezoek.

## Het principe

Zonder handeling van de gebruiker en zonder binding aan hardware kan de App Manager een dief niet
onderscheiden van de echte app zodra die stil ligt. Alles wat op het apparaat staat, kan
gekopieerd worden. Alles wat de app automatisch doet, kan de dief ook.

De omkering is de uitweg: wat niet op het apparaat staat, is niet te kopiëren. Een sleutel die
alleen in het geheugen van de pagina leeft, komt niet in een gestolen profiel, maar overleeft
ook geen paginalading; elke lading vraagt dan een handeling, de inlog. Dat is maatregel h.

**"De verbinding beveiligen" lost dit niet op.** De verbinding ís al gebonden: het bewijs noemt de
sleutel van de app (`cnf.jwk`), en elke sessie begint met een handtekening van die sleutel. Dat is
hetzelfde idee als DPoP (RFC 9449) en de certificaatgebonden tokens van FSC. Binding helpt tegen een
gestolen token, niet tegen een gestolen sleutel: de dief zet met dezelfde sleutel een eigen,
geldige verbinding op. Binden aan de TLS-verbinding zelf kan vanuit een browser niet meer; Token
Binding (RFC 8471) is uit Chrome (S) en Edge (P) verdwenen.

**Korte looptijden helpen niet tegen XSS.** Script op de pagina vraagt gewoon een nieuw token aan;
daarom zijn "short access token lifetimes … ineffective", en DPoP is "equally ineffective, since the
attacker can use their own key pair" (RFC 10017 §5.1.3, P). Een kort bewijs helpt tegen een gestolen
profiel dat later wordt gebruikt, niet tegen script dat nu draait.

**Er blijft altijd een staart.** Een magazijn toetst alleen het bewijs en een handtekening van de
sleutel. Wat er bij de App Manager ook voor staat, het beschermt de uitgifte van een bewijs, niet het
ophalen. Een uitgegeven bewijs geldt tot het verloopt, en een magazijnsessie nooit langer dan het
bewijs (P, `Verifier.kt`). De looptijd van het bewijs is dus de staart, gemeten op de klok van elk
magazijn; zie maatregel c.

**Mobiele app tegenover browser.**

| | Mobiele app | Webapp in de browser |
|---|---|---|
| Waar de sleutel staat | In de Secure Enclave of StrongBox | In het browserprofiel op schijf |
| Te kopiëren? | Nee; de sleutel verlaat de chip niet | Ja, in Chromium en Firefox |
| Wat een aanvaller nodig heeft | Het toestel zelf, ontgrendeld | Eén keer leestoegang tot de schijf |
| Lang blijven werken na één inlog | Technisch veilig: vernieuwen kan alleen op dat toestel | Onveilig: de dief vernieuwt ook |
| Handeling per gebruik | Via het toestel: vingerafdruk, gezicht of pin | De inlog op het portaal |
| Berichten bewaren | In de afgeschermde opslag van de app | In IndexedDB; leesbaar voor wie het profiel steelt, tenzij versleuteld met een sleutel van elders |

De eigenschappen van de mobiele app komen uit algemene kennis (R); ze gelden alleen als de App
Manager de binding aan hardware controleert (key attestation), en niet op een toestel waar malware
beheerrechten heeft: die gebruikt de sleutel ter plekke. De tabel verklaart waarom de standaard
geen maatregel tegen kopiëren heeft: de OpenID4VCI-variant gaat uit van een sleutel die aan hardware
gebonden is (4.4.2, stap 21); de variant die de demo volgt (4.4.1), zegt niets over de opslag (P).

Technisch veilig is nog niet toegestaan: criterium D2 en de sessieregel A4 gelden ook voor een
mobiele app die met DigiD werkt (vraag 7).

**Hoe anderen het doen.**

| Dienst | Werkt een gestolen profiel? | Waarmee beschermd |
|---|---|---|
| Internetbankieren (web) | Nee na afloop van de sessie; tijdens de sessie minuten | Niets blijvends in de browser. De sessie verloopt op de server (PSD2: 5 minuten inactiviteit, P), en elk bezoek vraagt een middel buiten de browser (S). De blijvende activering zit in de mobiele app |
| Google-account in Chrome op Windows | Nee, zodra de kortlevende cookie verlopen is | DBSC (P) |
| Proton Mail (web) | Ja (P broncode, R conclusie) | Hun threat model sluit een gecompromitteerd apparaat uit (P). Wel een sessieoverzicht met intrekken |

In andere browsers vertrouwt Google op detectie achteraf (P). Microsoft beperkt de binding van
tokens tot geregistreerde apparaten (P); dat het daarbuiten op detectie achteraf leunt, is onze
lezing (R). Google zegt zelf dat software alleen het stelen van cookies niet kan voorkomen (P). Het
bankenprofiel FAPI 2.0 staat alleen confidential clients toe, dus geen client die alleen in de browser
draait (P). Geen van de onderzochte diensten haalt de eis in een willekeurige browser zonder handeling
van de gebruiker.

## Twee wegen op het web

### H+. Rechtstreeks, afgeschermd

De gebruiker logt in op het portaal. De Berichten-app draait op een eigen origin, als één pagina, en
bewaart geen sleutel, token of bewijs. Zij maakt een sleutel in het geheugen en krijgt daarop van de
App Manager een bewijs van 5 minuten zolang de sessie loopt. Daarmee haalt zij zonder verdere inlog op bij
alle magazijnen. Er is geen registratie die de sessie overleeft. Met maatregel h geeft de App
Manager alleen bewijzen uit aan die ene sleutel.

In de webstandaard heet dit een "token-mediating backend" (RFC 10017 §6.2): een backend regelt het
token, de browser roept de diensten zelf aan. Het is het tweede van de drie patronen van de
standaard. De standaard raadt het alleen aan als een BFF niet kan (§6.2.4.4), en noemt als
restrisico diefstal van het token en verzoeken via de browser van de gebruiker (§6.2.4.1), en code
die de app nabootst (§6.2.4.3.1). Het binden van het bewijs aan de sleutel van de browser valt
buiten de scope van de standaard (§6.2.4.3.2) (P). H+ blijft dus binnen de standaard, maar wijkt
bewust af van haar aanbeveling voor persoonsgegevens (§6.1.4.3), omdat de berichten rechtstreeks
moeten gaan.

Wat een gestolen profiel dan oplevert:

| Gestolen | Zonder maatregel h | Met maatregel h |
|---|---|---|
| Na de sessie | Niets uit het profiel: er staat geen sleutel, token of bewijs, en de cache is zonder verse inlog niet te openen. Dat geldt zodra ook de sessie bij de App Manager is beëindigd (maatregel g); tot dan haalt de dief met de cookie nog bewijzen | Niets, ook als de sessie bij de App Manager nog loopt: de cookie alleen is niet genoeg |
| Tijdens een sessie | Alles wat de gebruiker in het portaal kan, ook een bewijs op een eigen sleutel. Tot de sessie eindigt (uitloggen, 15 minuten inactiviteit, of het plafond zolang de dief of de echte gebruiker actief blijft), plus de staart van het bewijs. Ook de cache, als de dief de vrijgave van de sleutel eerder opeist dan de echte app. Met DBSC op de sessie van de App Manager korter: tot de kortlevende cookie verloopt | In het portaal alles wat de cookie daar toelaat. Bij de berichten niets: geen bewijs en geen cachesleutel zonder de sleutel van de inlog. Uitzondering: een dief die de sleutel eerder claimt dan de echte app (zie h) |

Van een kopie van de hele schijf kan ook de sleutel van de app of van de cache in het
wisselbestand, de slaapstand of een crashdump staan, en gedownloade bijlagen staan buiten het
profiel. Versleuteling van de schijf is daarom een voorwaarde aan het apparaat (R). Afdwingen kunnen
wij haar niet.

H+ haalt de portaalmaat onder drie voorwaarden:

1. **De inlog vraagt een factor buiten de browser, elke keer.** Met alleen een wachtwoord logt
   malware die het wachtwoord heeft, daarna zelf in. Dat geldt ook voor wie alleen het profiel
   steelt: Firefox bewaart opgeslagen wachtwoorden in het profiel met de sleutel ernaast, tenzij er een
   hoofdwachtwoord is ingesteld (R). Het portaal registreert zijn dienst zonder SSO
   (bij eHerkenning: GVDV art. 17.2) en vraagt bij elke sessie een nieuwe authenticatie
   (`ForceAuthn` of `prompt=login`), door de hele keten heen. Bij terugkomst controleert het dat het
   tijdstip van de inlog ná het verzoek ligt en dat het niveau voldoet; anders geen sessie. EH2+ heeft
   twee factoren (sms of token) (P), maar die zijn niet bestand tegen phishing (R). Welk niveau
   nodig is, is vraag 9. Of de keten een gevraagde nieuwe inlog honoreert, is niet uitgezocht.
2. **Het bewijs geldt 5 minuten, en nooit voorbij het plafond.** Eindigt de sessie eerder, door
   uitloggen of inactiviteit, dan blijft er een staart van hooguit die minuten, mits de App Manager
   het einde hoort (maatregel g).
3. **De sessie sterft op de server**, en de App Manager houdt een eigen plafond aan. Het portaal is
   de klok van de sessie: het verlengt en beëindigt haar, en de timers van FBS zijn alleen vangnet
   (bij de berichtenuitvraag nu 15 minuten inactiviteit en een plafond van 12 uur; het portaal kan
   bij de start al een eerder plafond meegeven, `uiterlijkGeldigTot`). De App Manager krijgt daarom
   het tijdstip van de inlog mee, en geeft daarna niet langer dan zijn plafond een bewijs uit, wat
   het portaal ook doet. Voorstel: 1 uur. Dat plafond is, zonder maatregel h, het venster van een
   diefstal tijdens een sessie.

**De maatregelen.** De voorwaarden zijn nodig voor de portaalmaat. De maatregelen a tot en met g
schermen H+ af tegen script in het portaal en tegen XSS; maatregel h houdt een diefstal tijdens de
sessie tegen.

**a. Hoe de inlog bij de App Manager komt** (vraag 5). Twee koppelingen, geen voorstel:

- *Koppeling 1: de App Manager laat de gebruiker zelf inloggen.* De App Manager is zelf de
  dienstverlener bij DigiD of eHerkenning, en de Berichten-app stuurt de gebruiker daarheen. Zo
  tekent het architectuurmodel het nu. Er gaat niets via het portaal: de toepassing van het portaal
  kan geen bewijs laten uitgeven, en script in het portaal (XSS) bereikt niets. Dat geldt niet voor
  wie het domein, de DNS, het certificaat of de hosting van de Berichten-app beheert: die kan het
  subdomein omleiden of andere code leveren (R). Is dat de organisatie achter het portaal, dan
  scheidt koppeling 1 script van script, niet partij van partij. Wij rekenen ook deze vorm tot de
  token-mediating backend van RFC 10017 (§6.2), omdat de App Manager het token regelt; de standaard
  bedoelt daar een OAuth-client, en de App Manager is zelf uitgever (R). De prijs: een tweede inlog,
  of een eigen aansluiting. Zonder tweede inlog kan het alleen met SSO binnen één dienstverlener
  (Stelsel Toegang SAML §7.3.1.1, P), en SSO botst met voorwaarde 1: een dief logt dan stil in. Bij
  DigiD ziet de gebruiker de naam van de App Manager (checklist, C2), en wordt de App Manager
  afnemer, met een eigen aansluiting en assessment (P).
- *Koppeling 2: het portaal draagt de inlog over.* Direct na de inlog stuurt het portaal de browser
  met een eenmalige code naar de App Manager. Die wisselt de code server tot server in, krijgt de
  inlog, zet een eigen sessiecookie en stuurt terug. De code en de inlog komen nooit in de pagina van
  het portaal, in `postMessage` of in een antwoord dat script van het portaal kan lezen. De App
  Manager neemt elke inlog één keer aan (R).
  - *De code is aan de browser gebonden* (R). Eenmalig stopt alleen herspelen na gebruik. De code
    reist in de URL: wie hem daar of in de geschiedenis leest voor hij is ingewisseld, wisselt hem
    in vanuit een eigen browser. En een aanvaller kan de browser van een slachtoffer met zijn eigen
    code naar de App Manager sturen, zodat het slachtoffer onder de inlog van de aanvaller werkt
    (login-CSRF); dat raakt de cache en de logging. Daarom zet de App Manager vóór de inlog een
    `__Host-`-cookie op zijn eigen origin, of geeft de Berichten-app een challenge mee zoals bij
    PKCE; de code geldt kort, en alleen samen daarmee.
  - *De overdracht gebeurt pas als de gebruiker de Berichten-app opent*, niet bij elke inlog op het
    portaal. Anders ligt er na elke portaalinlog een recht op bewijzen klaar dat de gebruiker niet
    heeft gevraagd (R).
  - *Wat het portaal kan.* Een SAML-assertion is niet aan een sleutel gebonden; de App Manager
    koppelt de sleutel pas later, op zijn eigen sessie. Het verzoek-id kan alleen het portaal
    toetsen, want het portaal deed het verzoek. Een gecompromitteerd portaal krijgt dus elke
    gebruiker die tijdens het lek inlogt, telkens tot het plafond van de App Manager, ook na
    uitloggen (R).
  - *Bij DigiD* is de identiteit in de assertion versleuteld voor de bedoelde dienstverlener:
    "encrypted so that only the intended DV(s) can obtain the plain text value" (Stelsel Toegang
    SAML, P), en de assertion is aan het portaal gericht. De App Manager kan haar dan niet zelf
    lezen onder de handtekening van DigiD; ontsleutelt het portaal, dan is het een verklaring van
    het portaal (R). Versleutelen voor meer dan één ontvanger is al beschreven (§7.1.2.4.6.2); een
    assertion voor meer dan één audience staat er als "(future)" (P). Of dit voor het huidige
    koppelvlak van DigiD geldt, is niet vastgesteld. Tot die tijd is koppeling 2 bij DigiD een
    verklaring van het portaal, en kan het portaal voor iedereen een bewijs laten uitgeven.
    Vraag 7.
  - *Bij eHerkenning* heet doorgeven dienstbemiddeling: de bemiddelaar stuurt de verklaringen
    "verbatim" door, en de dienstaanbieder "MUST verify" ze (P, interface-specificatie tussen
    dienstbemiddelaar en dienstaanbieder). Voor wie dat openstaat, is vraag 8.
  - Een eigen verklaring van het portaal, server tot server, is token exchange (RFC 8693). OIDC NL GOV
    §7.1 beveelt token exchange aan voor tokens met een minimale scope en audience; een NL GOV-profiel
    voor dit gebruik is er niet (OAuth NL §2.1 laat andere grant types buiten het profiel) (P).
- *Of het portaal is zelf de App Manager.* Dan staat het als uitgever in het stelseldocument en heeft
  het zelf de plichten van FSC voor Burgers §2.2.7. Het uitgifte-endpoint hoort dan op de origin van
  de Berichten-app, anders vervalt maatregel b.
- In alle vormen is de App Manager uitgever en legalisator (§2.2.7). FSC voor Burgers noemt een
  portaal niet als identiteitscontrole (§2.3); dat hoort bij vraag 10.

**b. De Berichten-app op een eigen origin, als één pagina.** Een subdomein van het domein van het
portaal: dezelfde site, maar een andere origin. Niet de origin van het portaal zelf, en niet een
gedeeld hostingdomein: op ZAD is elk project dezelfde site, want `rijksapps.nl` staat niet op de
Public Suffix List (P). Een apart registreerbaar domein scheidt sterker, maar kost de eenheid van het
portaal (R).

- Een strikte CSP, Trusted Types, geen scripts van derden.
- Alleen cookies met het voorvoegsel `__Host-` of `__Host-Http-`: het portaal kan cookies op het
  bovenliggende domein zetten (`Domain=`), en alleen dat voorvoegsel houdt die buiten (R).
- Op dezelfde site scheidt `SameSite` portaal en Berichten-app niet. De endpoints van de App
  Manager en de sleuteldienst die de Berichten-app aanroept, staan daarom op haar eigen origin. Ze
  weigeren elk verzoek zonder `Sec-Fetch-Site: same-origin`, en eisen bij een wijzigend verzoek ook
  `Origin` gelijk aan die origin; op een GET binnen dezelfde origin stuurt een browser geen `Origin`
  mee. CORS staat dan uit. Staan die endpoints toch op een andere origin, dan is de waarde
  `same-site`, en die heeft het portaal ook: dan blijft alleen `Origin` over, met CORS voor precies
  die ene origin (R). De cookie van de App Manager hoort in elk geval op dezelfde site als de
  Berichten-app, anders is het een cookie van derden.
- `Cross-Origin-Opener-Policy: same-origin` en `Origin-Agent-Cluster: ?1`, zodat de pagina ook in
  het geheugen van de browser van het portaal gescheiden blijft. Dat tweede is een verzoek aan de
  browser, geen garantie op een eigen proces; Firefox en Safari scheiden hooguit per site, zodat
  een subdomein daar een proces met het portaal kan delen. Dat pleit voor het aparte domein (R).
- Vast te leggen: wie de DNS, het certificaat en de hosting van het subdomein beheert. Die partij
  kan alles wat de Berichten-app kan (zie a).

Zo bereikt een XSS in de rest van het portaal niets, bij koppeling 1 helemaal niet, bij koppeling 2
niet via de pagina. Een extensie met toegang tot het hele domein bereikt wel beide origins; een CSP
en Trusted Types binden haar niet (R). Omdat het één pagina is, blijft de sleutel in het geheugen
zolang het tabblad openstaat.

- *Eén portaal voor de gebruiker.* Een eigen origin gaat niet in tegen het idee van een portaal,
  zolang het portaal één ervaring is en niet één applicatie (R). De Berichten-app gebruikt hetzelfde
  designsysteem, dezelfde kop en navigatie, en een subdomein van hetzelfde domein. Dit past bij
  platformdenken (Platformland, Common Ground): een dienst samengesteld uit bouwstenen met duidelijke
  grenzen (S). GOV.UK brengt steeds meer diensten op een eigen adres onder één designsysteem en één
  inlog (GOV.UK One Login) (S); zo'n inlog voor meerdere organisaties bestaat in Nederland niet. De
  grens van de bouwsteen is hier ook de veiligheidsgrens. Wringen doet het alleen als het portaal
  alles in één applicatie op één origin bouwt, bijvoorbeeld met micro-frontends: dan gaat de
  afscherming verloren.
- *Niet in een iframe* (R). Technisch kan het: op een subdomein van het portaal gaan cookies met
  `SameSite=Strict` mee, en werken opslag en DBSC. Maar de Berichten-app moet dan framen door een
  andere origin toestaan, en de NCSC-richtlijnen bevelen `frame-ancestors` 'none' of 'self' aan
  (U/PW.03, P). Script van het portaal kan de iframe niet lezen, maar wel vervangen, laten navigeren
  of overdekken; en krijgt de iframe iets van het portaal, via `postMessage`, dan kan een XSS in het
  portaal dat vervangen door een eigen sleutel. Op een andere site komt daar bij dat Safari cookies
  van derden blokkeert, Firefox de iframe een eigen, lege cookie- en opslagbak geeft, en alle grote
  browsers de opslag per site scheiden (S).

**c. Een bewijs van 5 minuten, robuust gemaakt.** Uit de code (P) en een rekenmodel (R):

- Een magazijn eist 60 seconden resterende geldigheid (`Credential.kt`); van 2 minuten blijft dus
  hooguit 1 minuut over (P).
- Een ronde langs de 98 gesimuleerde magazijnen op ZAD kost naar schatting 23 seconden lokaal, 33 via
  internet en 55 onder last. Bij 2 minuten mislukt onder last ongeveer de helft van de rondes aan het
  eind; bij 5 minuten alleen bij uitzonderlijk lange rondes (R, model; niet gemeten). De app loopt
  alle organisaties uit het stelseldocument af; op ZAD zijn dat er 100, waarvan 98 met de tweede
  ingang.
- De app rekent het verloop nu af tegen de klok van de laptop zonder marge, en vernieuwt het bewijs
  nergens automatisch. Elke vernieuwing houdt bij de App Manager 10 minuten een plek bezet, met
  standaard 20 per IP-adres. Op ZAD zijn dat er 100, gedeeld door alle bezoekers, omdat de App
  Manager daar alleen het adres van de router ziet (P).
- Daarom, in de code: het verloop rekenen vanaf het moment van ontvangst, zodat de klok van de laptop
  er niet toe doet; automatisch vernieuwen halverwege, en één keer opnieuw bij een 401; timeouts op de
  aanroepen van de App Manager en `Retry-After` volgen; het quotum per sessie bij de App Manager in
  plaats van per IP-adres, met per IP-adres alleen een ruime bovengrens (een sleutel kost niets, dus
  per sleutel tellen helpt niet); daarna kan de eis van 60 seconden bij het magazijn omlaag.
- De staart loopt op de klok van elk magazijn. Een magazijn toetst het verloop tegen zijn eigen
  klok en kent geen bovengrens aan het verschil (P, `Credential.kt`, `Verifier.kt`); loopt het
  achter, dan geldt het bewijs daar zoveel langer. De staart is dus 5 minuten plus de achterstand
  van het magazijn. Dat vraagt een eis aan tijdsynchronisatie bij de magazijnen (R).
- Een looptijd onder de minuten is nergens gangbaar gevonden; 5 tot 15 minuten met automatisch
  vernieuwen wel (R).

**d. Geen statuslijst.** Een Token Status List (hierna: statuslijst) maakt intrekken niet direct:
FSC voor Burgers §4.5.1.3 verplicht magazijnen de lijst te cachen zolang de `ttl` aangeeft (P). De
winst is de looptijd min de `ttl`; bij 5 minuten vrijwel niets. De Europese wallet-architectuur
behandelt een kort bewijs als alternatief voor een statuslijst, niet als aanvulling (P). De
specificatie is goedgekeurd, maar nog niet als RFC verschenen: versie 21 staat in de wachtrij van de
RFC Editor, en FSC voor Burgers verwijst naar versie 12 (P). Pas bij een bewijs van 10 minuten of
langer weegt een statuslijst op.

**e. Elk bewijs naspeurbaar.** De App Manager logt elke uitgifte met een id en de inlog waarbij hij
hoort; de magazijnen leggen het id vast in het Logboek Dataverwerkingen. Het overzicht van
uitgegeven bewijzen toont de Berichten-app op haar eigen origin, rechtstreeks van de App Manager, en
niet het portaal: een gecompromitteerd portaal kan het dan niet verbergen. Verdacht zijn een inlog
waarbij de echte Berichten-app geen sessie kreeg, en meer dan één sessie per inlog; met maatregel h
weigert de App Manager dat tweede. Een insider die echte inlogs gebruikt, vangt dit niet altijd (R).

**f. Een bewijs voor ondernemers.** Ons bewijs gebruikt de claim `ontvanger` in plaats van `bsn`.
Die draagt `KVK:…`, `RSIN:…` of `BSN:…`: bij een burger en bij een eenmanszaak staat het BSN er dus
nog in (P, `CredentialUitgifte.kt` en de demo-persona's). Daar komen bij: `acr` voor het niveau (zoals OIDC NL GOV
§5.2.5), een pseudoniem van de handelende persoon, en een verwijzing naar de machtiging. Pas met dat
pseudoniem in plaats van het BSN wordt de vraag over de staart bij D2 kleiner. Een voorstel voor het
toepassingsprofiel (vraag 10).

**g. De App Manager volgt de sessie.** De App Manager hoort niet vanzelf dat de gebruiker uitlogt of
inactief wordt. Daarom (R):

- Bij koppeling 2 meldt het portaal uitloggen en verlopen server tot server (back-channel logout), en
  vraagt de App Manager bij elke uitgifte de status van de portaalsessie na.
- Bij koppeling 1 gaat er niets via het portaal, dus het portaal kent de sessie bij de App Manager
  niet. Er zijn drie vormen, elk met een prijs:
  1. De Berichten-app meldt het uitloggen zelf aan de App Manager. Dat loopt via de browser, en
     werkt dus niet als het tabblad dicht is of het netwerk weg.
  2. Portaal en App Manager delen bij de start een willekeurig id van de sessie, zodat het portaal
     het einde server tot server kan melden. Dan gaat er toch iets via het portaal, maar geen
     identiteit en geen recht op een bewijs.
  3. De sessies lopen los. De App Manager bewaakt zelf de 15 minuten inactiviteit en zijn plafond.
     De portaalmaat geldt dan voor de sessie bij de App Manager: een profiel dat na de
     portaalsessie is gestolen, werkt nog tot die sessie eindigt.
- Als afnemer van DigiD moet de App Manager bij koppeling 1 de 15 minuten inactiviteit in elk geval
  zelf bewaken (checklist, T10). Alleen de Berichten-app kent de activiteit van de gebruiker en
  meldt die. Het automatisch vernieuwen van het bewijs (c) telt niet als activiteit.
- Omgekeerd ziet het portaal de activiteit in de Berichten-app niet, en laat het de sessie verlopen
  terwijl de gebruiker berichten leest. De Berichten-app verlengt de portaalsessie dus via een eigen
  endpoint van het portaal, of de twee sessies lopen los en het portaal waarschuwt.

Zonder deze koppeling is de staart het plafond van de App Manager, niet de looptijd van het bewijs.
Met maatregel h heeft een gestolen profiel niets aan een sessie die bij de App Manager nog
loopt; g blijft dan nodig voor criterium D2 en tegen wie achter de laptop zit.

**h. Eén sleutel per inlog** (vraag 6). Zonder deze maatregel neemt de App Manager bij elke uitgifte
elke sleutel aan, op vertoon van de cookie. Daarom werkt een profiel dat tijdens de sessie is
gestolen, en daarom haalt H+ zonder h alleen de portaalmaat. Met deze maatregel (R, niet getest):

- *Wat het is.* De Berichten-app maakt haar sleutel in het geheugen, niet-exporteerbaar, en bewaart
  hem nergens. Bij de eerste aanroep na de inlog legt de App Manager de thumbprint van die sleutel
  vast bij de sessie. Daarna eist elke aanroep een handtekening van die sleutel over een verse nonce
  van de App Manager: de uitgifte van een bewijs, de vrijgave van de cachesleutel en het overzicht
  van bewijzen. Een tweede sleutel op dezelfde inlog weigert hij.
- *Wat het oplevert.* Een gestolen profiel heeft de cookie, maar niet de sleutel: die stond
  nooit in het profiel. Opnieuw inloggen kan de dief niet (voorwaarde 1). Daarmee haalt H+ de eis
  voor aanvaller 1: in elke browser, ook als de laptop van het slachtoffer uit staat, en zonder dat
  het ertoe doet wie het eerst vernieuwt. RFC 10017 noemt opslag alleen in het geheugen als patroon:
  het "limits the exposure of the tokens to the current execution context only" (§8.4, P).
- *De prijs.* De sleutel overleeft geen paginalading. Herladen, een nieuw tabblad of een vastgelopen
  pagina vraagt een nieuwe inlog bij DigiD of eHerkenning. De cache vroeg dat al (zie "een
  versleutelde cache"); nu geldt het ook voor het ophalen. Een tweede tabblad kan de sleutel van het
  eerste krijgen zolang dat openstaat: een `CryptoKey` gaat tussen pagina's van dezelfde origin over
  een `BroadcastChannel`, zonder dat hij exporteerbaar wordt (R, niet getest).
- *De inlog zelf verlaat de pagina.* Bij de omleiding naar de inlogdienst gaat het geheugen
  verloren. Er zijn twee vormen:
  1. De inlog loopt in een pop-up, en de pagina met de sleutel blijft open. De sleutel bestaat dan
     vóór de inlog, en de App Manager bindt de inlog er direct aan. Een pop-up opent alleen na een
     klik van de gebruiker, en moet samengaan met `Cross-Origin-Opener-Policy` uit maatregel b.
  2. De pagina maakt de sleutel na terugkeer en claimt de sessie meteen. Tussen de inlog en de
     claim kan wie de cookie al heeft, eerder claimen. Bij koppeling 1 zijn dat milliseconden. Bij
     koppeling 2 loopt dat venster vanaf de overdracht; daarom gebeurt de overdracht pas bij het
     openen van de Berichten-app (zie a). Claimt een ander eerst, dan merkt de echte app het
     direct, want haar eigen claim wordt geweigerd: de App Manager beëindigt dan de sessie en
     meldt het.
- *Wat het niet doet.* Tegen aanvaller 2 helpt het niet. Wie het geheugen leest, vindt de sleutel
  daar, of in het wisselbestand, de slaapstand of een crashdump. Malware die blijft, en XSS in de
  Berichten-app, gebruiken de sleutel ter plekke zolang ze draaien; meenemen kunnen ze hem niet, dus
  hun toegang eindigt met het script plus de staart. Een bewijs dat al is uitgegeven en een
  magazijnsessie die al openstaat, blijven geldig tot ze verlopen.
- *Wat het raakt.* De cache: de vrijgave van de cachesleutel hangt aan dezelfde sleutel, en daarmee
  vervalt de vraag wie de vrijgave het eerst opeist. Maatregel e: een tweede sessie op één inlog
  wordt geweigerd in plaats van alleen gelogd. Maatregel g: zie daar. Criterium D2: een inlog bij
  elke paginalading ligt dichter bij "een nieuwe authenticatie"; of dat de vraag over de staart
  kleiner maakt, is vraag 7.
- *Bij J.* Hetzelfde kan alleen als het portaal één pagina is die elk verzoek met zo'n sleutel
  ondertekent. Het portaal bouwt de berichtenbox nu pagina voor pagina op de server op; dan vraagt
  elke klik een inlog. Zonder herbouw haalt J de eis dus niet (R).

**Restrisico, bewust aanvaard.**

- **XSS in de Berichten-app zelf** haalt een bewijs en haalt daarmee op buiten het apparaat, zolang
  het script draait plus 5 minuten: zonder maatregel h op een eigen sleutel, met h door de sleutel
  van de pagina te laten tekenen en de magazijnsessie mee te nemen. Ook kan het via de browser van de
  gebruiker ophalen (RFC 10017 §5.1.4); daar helpt geen maatregel op applicatieniveau (P). Bij het
  openen van elke magazijnsessie staat de AES-sleutel bovendien kort als leesbare bytes in JavaScript
  (P, `activeren.js`).
- **XSS terwijl de cachesleutel geladen is** laat de pagina de hele cache ontsleutelen en stuurt de
  leesbare tekst weg, zolang het script draait (R).
- **XSS tijdens het vrijgeven van de cachesleutel** geeft zelf de sleutel op waarmee de server inpakt,
  en houdt de cachesleutel. Daarmee is elk later gestolen profiel leesbaar, tot de sleutel
  gewisseld of vernietigd is (R). Tegenmaatregel: de cachesleutel periodiek wisselen en de cache
  opnieuw versleutelen, en hem vernietigen bij een vermoeden van XSS.
- **Malware op het bestandssysteem** gaat om met een sleutel in WebCrypto zoals met een gestolen
  sessie (RFC 10017 §9.2, P).
- **Een extensie met toegang tot het domein** kan wat XSS in de Berichten-app kan (R).
- **Het portaal** als toepassing kan bij koppeling 1 niets, bij koppeling 2 de inlogs gebruiken die
  tijdens een lek binnenkomen, en met een eigen verklaring alles. Wie het domein of de hosting van
  de Berichten-app beheert, kan in elke vorm alles (zie a).
- **Toegang wordt op veel plekken bewaakt.** Elk magazijn toetst zelf, heeft een ingang aan het
  internet, en ziet het IP-adres en de bezoektijden van de gebruiker. Eén magazijn dat slordig
  toetst of waarvan de klok achterloopt, is een zwakke plek voor de berichten van dat magazijn (R).

**Verder.**

- **Criterium D2 is open op drie punten** (vraag 7). De staart: het bewijs wordt tijdens de sessie
  uitgegeven, maar geldt tot 5 minuten na het einde van de sessie, door uitloggen of inactiviteit.
  De koppeling: het overdragen van de inlog bij koppeling 2. En de cache.
- **De server ziet het sluiten van alle browserschermen niet**, terwijl de regels van DigiD de
  sessie dan laten vervallen (checklist, T10). Dat geldt voor het hele portaal.
- **In de demo is er geen portaalinlog:** de persona-keuze is geen authenticatie. De demo toont het
  verloop, niet de bescherming.
- **Wat er gebouwd moet worden:** de koppeling, een eigen origin voor de Berichten-app,
  de sleutel in het geheugen in plaats van in IndexedDB, de binding van de inlog aan die sleutel
  (h), het bewijs van 5 minuten met de wijzigingen uit c, het plafond en het volgen van de sessie
  (g), logging, en de cache.

### J. Via de berichtenuitvraag

De bestaande route: de gebruiker logt in op het portaal, en de berichtenuitvraag haalt de berichten
op. In de browser staat geen sleutel en geen bewijs, alleen de portaalsessie.

- **Volgt de webstandaard.** Dit is een "backend for frontend" (BFF): alle tokens blijven op de
  server, en de browser praat alleen met de eigen backend. RFC 10017 §6.1.4.3: "strongly recommended
  for business applications, sensitive applications, and applications that handle personal data"
  (P).
- **Haalt de portaalmaat**, onder dezelfde voorwaarden 1 en 3 als H+: een factor buiten de browser
  bij elke inlog, en een sessie die op de server sterft.
- **Haalt de eis niet.** Een profiel dat tijdens de sessie is gestolen, werkt tot de sessie eindigt,
  waar de dief de cookie kan lezen; DBSC verkort dat. Binden aan een sleutel in het geheugen, zoals
  maatregel h, kan alleen als het portaal één pagina wordt (zie h).
- **Criterium D2.** Er is geen bewijs in de browser, en dus geen staart. Naar onze lezing past J
  daarmee binnen D2 (R). Wel geeft het portaal de identiteit door aan de berichtenuitvraag, en die
  aan de magazijnen; of dat "propagatie" is, is dezelfde vraag 7, zeker als een andere organisatie
  de berichtenuitvraag draait dan het portaal.
- **Na uitloggen** staat er niets in de browser. De berichtenuitvraag wist de berichten als het
  portaal het einde van de sessie meldt; blijft die melding uit, dan pas na haar eigen timers (15
  minuten inactiviteit, plafond 12 uur). Dat is dezelfde afhankelijkheid als maatregel g bij H+.
- **Wie de berichten ziet:** de berichtenuitvraag, en het portaal dat ze toont.
- **Eén plek bewaakt de toegang.** De magazijnen hebben geen ingang aan het internet voor
  gebruikers, en zien alleen de berichtenuitvraag, niet het IP-adres van de gebruiker.
- **XSS in het portaal** leest alle berichten via de sessie en kan ze wegsturen, zolang het script
  draait (RFC 10017 §5.1.4, P); daarna niet, want er is niets buiten de browser te gebruiken.
- **Zo werkt ook MijnOverheid voor burgers:** MijnOverheid is zelf de DigiD-afnemer, en organisaties
  leveren berichten bij hem af (S).
- **Geen brievenbus van de gebruiker.** De berichtenuitvraag leest de berichten en bewaart ze tijdens
  de sessie. Berichten op het apparaat van de gebruiker horen daar niet bij.

### Bij H+: een versleutelde cache van berichten

De app bewaart nu geen berichten. Voor het idee van de brievenbus zou zij ze bewaren in IndexedDB,
versleuteld. De vraag is waar de sleutel van die cache staat:

| Waar de sleutel staat | Gestolen profiel | Zelf te openen, zonder server? | Dekking |
|---|---|---|---|
| In het profiel, zoals de sleutel van de app nu | Leest alles | Ja | Alles |
| Afgeleid van een pin | Offline te raden | Ja | Alles |
| Bij een server, vrijgegeven op elke portaalsessie | Alleen versleutelde tekst; een diefstal tijdens een sessie leest alles | Nee | Alles |
| Bij een server, vrijgegeven bij een verse inlog, en daarna op een sessie met DBSC | Alleen versleutelde tekst, als de vrijgave aan de sleutel van de inlog hangt (maatregel h); anders kan wie tijdens de sessie steelt de vrijgave eerder opeisen | Nee | Alles; zonder DBSC vraagt herladen een nieuwe inlog |
| Afgeleid van een passkey (PRF-extensie) | Alleen versleutelde tekst, waar de passkey zelf een dief tegenhoudt | Ja, met een gebaar, maar niet overal | Ongelijk |

**De sleutel bij een server, vrijgegeven bij een verse inlog** is het voorstel. De server heeft de
sleutel maar niet de berichten; de laptop de berichten maar niet de sleutel. Lezen kan alleen online en
na de inlog: eigenschap 1 en 2, niet 3. En eigenschap 2 met een voorbehoud: teruglezen kan alleen
zolang de sleuteldienst en het inlogmiddel werken. Wat erbij hoort (R):

- **Vrijgave bij een verse inlog, niet op elke sessie.** Omdat de Berichten-app één pagina is (b),
  blijft de sleutel in het geheugen zolang het tabblad openstaat. Eén vrijgave per inlog is op
  zichzelf niet genoeg: wie de cookie heeft en de vrijgave eerder opeist dan de echte app, krijgt
  haar, en dat is de afhankelijkheid van wie het eerst komt die de eis uitsluit. Daarom hangt de
  vrijgave aan de sleutel van de inlog (maatregel h): de sleuteldienst pakt de cachesleutel alleen
  in voor die sleutel.
- **Na herladen** vraagt de cache met maatregel h een nieuwe inlog, net als het ophalen. Zonder h
  kan de sleutel na herladen weer vrijkomen op een sessie die de sleuteldienst zelf met DBSC heeft
  gebonden; de DBSC-sessie van het portaal helpt daar niet. Een dief kan de sleutel dan hooguit
  halen zolang de kortlevende cookie geldt. DBSC kent geen attestation: de sleuteldienst kan niet
  vaststellen dat de sleutel in hardware staat ("no attestation or guarantees about the method
  used to secure the binding key", in Mozilla standards-positions #912, P). "Gebonden
  aan het apparaat" is dus een aanname over de browser. Proton geeft de sleutel vrij op de bewaarde
  sessie (P); die sessie blijft daar lang geldig, en daarom werkt een gestolen profiel bij Proton (R;
  de levensduur is niet nagelezen).
- **De sleutel komt nooit als leesbare bytes in de pagina.** De server pakt hem in met een sleutel die
  de pagina in het geheugen maakt, en de pagina importeert hem met `unwrapKey` als niet-exporteerbaar.
  Een kopie van de hele schijf kan hem nog in het wisselbestand, de slaapstand of een crashdump
  vinden.
- **Ook de metadata versleuteld:** afzender, onderwerp, datum, status. Dus geen indexen op leesbare
  velden; de app bouwt de lijst na het ontsleutelen in het geheugen. Aantal en grootte blijven
  zichtbaar.
- **Eén sleutel per cache, niet per gebruiker**, met een willekeurig id in het profiel. De vrijgave
  hangt aan de ingelogde identiteit, niet aan dat id.
- **De sleuteldienst kent de gebruiker onder een pseudoniem**, niet onder het BSN: het
  BSNk-pseudoniem per dienst, of bij eHerkenning het pseudoniem van de handelende persoon. Een eigen
  BSNk-pseudoniem vraagt een eigen aansluiting als dienst (R). Bewaart hij
  toch een identificerend nummer na de sessie, dan valt hij onder D1 en D2 van de Checklist
  aansluiten, en geldt het DigiD-assessment ook voor hem (R).
- **De sleuteldienst is één doelwit**, net als bij optie K (zie "De overige opties"), maar zijn
  sleutels zijn alleen bruikbaar samen met een gestolen profiel. Elke vrijgave wordt gelogd.
- **De sleuteldienst beslist mee.** Is hij de App Manager (vraag 4), dan bepaalt de partij die ook
  zelf bewijzen kan uitgeven, bij elke inlog of de gebruiker zijn bewaarde berichten mag lezen. Dat
  schuurt met eigenschap 1 van de brievenbus (R).
- **De server kan de sleutel vernietigen en wisselen.** Dat geeft een bewaartermijn, wissen op
  afstand na een vastgestelde diefstal, een uitweg voor een gedeelde computer, en een grens aan wat een
  ooit uitgelekte sleutel opent.

**De sleutel uit een passkey** is een optionele verbetering. Geen server van ons heeft de sleutel, en
de gebruiker opent zijn berichten met een gebaar. Nieuwe berichten ophalen vraagt nog steeds een
inlog. De voorbehouden:

- **Niet overal.** De PRF-extensie werkt niet op Windows 10 en niet bij elke wachtwoordmanager (S,
  stand augustus 2026). Bitwarden gebruikt haar op het web om de kluis te openen (P).
- **Zonder verbinding alleen waar de passkey op het apparaat zelf staat** (Windows Hello,
  iCloud-sleutelhanger, security key). Bij Google Wachtwoordbeheer op de desktop loopt elk gebruik
  via Google (S). De app moet dan ook zelf zonder verbinding laden, en dat vraagt een service worker.
- **Een gesynchroniseerde passkey** legt de sleutel ook bij de aanbieder. Een passkey in een extensie
  kan met het profiel meegaan (zie optie E).
- **Niet in te trekken en niet te wisselen.** Wie de sleutel één keer uit het geheugen leest, houdt
  hem.
- **Of het na DigiD mag,** is dezelfde vraag 7.

Voor elke vorm van bewaren geldt:

- **Het vergroot de schade van meegelezen geheugen.** Wie één keer de sleutel uit het geheugen
  leest en de cache kopieert, leest alles wat er op dat moment in staat, ook later. Zonder cache
  krijgt hij alleen wat hij in dat venster zelf ophaalt. Hetzelfde geldt voor wie in het profiel kan
  schrijven: een geplante service worker wacht op de volgende inlog.
- **Lezen uit een gestolen cache laat geen spoor na.** Na een vastgestelde diefstal geldt de hele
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

Een vergelijkbaar project koos een andere kant: de kern bewaart niets op schijf, met daarnaast een
optionele, onversleutelde offline-cache die op de bescherming van het apparaat leunt. Het voorstel
voor een versleutelde cache achter een passkey is daar afgewezen of uitgesteld, in afwachting van
een herontwerp (P, Froussios/burrow-storage#78).

## De overige opties

De letters volgen de volgorde waarin de opties zijn onderzocht. H was de eerste vorm van H+, met een
eigen verklaring van het portaal als enige identiteitsbron en zonder de maatregelen a tot en met h;
H+ vervangt hem.

| | Optie | Alleen het profiel | Profiel plus meegelezen invoer | Handeling van de gebruiker | Rechtstreeks? | Dekking |
|---|---|---|---|---|---|---|
| D | Pin, getoetst door de App Manager | Tegengehouden | Niet | Pin per bezoek | Ja | Alles |
| E | Passkey bij de App Manager | Tegengehouden, niet overal | Deels | Gebaar per bezoek | Ja | Breed |
| F | DBSC | Tegengehouden na de cookie | Deels | Geen | Ja | Chrome en Edge met TPM of Secure Enclave |
| G | Mobiele app | Tegengehouden | Tegengehouden | Via het toestel | Ja | iOS, Android |
| H+ | Rechtstreeks, afgeschermd | Tegengehouden na de sessie; met maatregel h ook tijdens | Zo sterk als de inlog | De portaalinlog; met maatregel h een inlog per paginalading | Ja | Alles |
| J | Via de berichtenuitvraag | Tegengehouden na de sessie | Zo sterk als de inlog | De portaalinlog | Nee | Alles |
| K | De sleutel van de app bij een server | Tegengehouden na de sessie | Zo sterk als de inlog | De portaalinlog | Ja, maar het component kan zelf ophalen | Alles |

Elke cel "tegengehouden" geldt na de staart. D, E, F, G en K laten een registratie bestaan die de
sessie overleeft; of dat na DigiD mag, is vraag 7.

**D. Pin, getoetst door de App Manager.** De gebruiker kiest bij het activeren een pin; de App
Manager toetst hem en trekt de registratie in na vijf fouten (dezelfde grens als PSD2, RTS art.
4(3)(b), P).

- Houdt alleen wie het profiel steelt tegen. Malware die het profiel steelt, logt vaak ook
  toetsaanslagen (R), en een pin in de wachtwoordmanager van hetzelfde profiel gaat mee met het profiel.
- Alleen de server mag toetsen. Een pin die lokaal iets ontsleutelt, is offline te raden; bij de
  extensie van Bitwarden viel een pin van vier cijfers zo in seconden (P, 2023).
- De teller: zet een goede pin de teller terug, dan raadt de dief vier keer per bezoek van het
  slachtoffer. Nodig is een tweede teller over de hele looptijd.
- De opslag: een hash van een korte pin is na een lek te kraken. De verifier hoort ook een geheim van
  het apparaat of een sleutel in een HSM nodig te hebben.

**E. Passkey bij de App Manager.** Zoals D, met een passkey (WebAuthn): vingerafdruk, gezicht, of de
pin van het apparaat. De App Manager eist verificatie van de gebruiker (`userVerification: required`).
Een passkey houdt een dief tegen omdat het gebruik iets vraagt dat niet in het profiel staat, niet
omdat de passkey zelf erbuiten staat:

| Waar de passkey staat | Tegen een gestolen profiel? |
|---|---|
| Windows Hello, iCloud-sleutelhanger, security key | Ja; buiten het profiel (R) |
| Google Wachtwoordbeheer in Chrome, Windows of macOS | Ja met een TPM of Secure Enclave. Zonder TPM gebruikt Chrome op Windows de software-opslag van Windows (P, broncode) |
| Google Wachtwoordbeheer in Chrome op Linux | Alleen door een pin die Google toetst (S, Unit 42); de apparaatsleutel staat in het profiel (P, broncode) |
| Extensie van een wachtwoordmanager | Niet als die ontgrendeld blijft; de App Manager ziet het verschil niet (R) |
| Firefox op Linux | Geen platform-passkey; een losse security key of een extensie (S; de bron noemt Ubuntu, niet Firefox apart) |

- Bij een gesynchroniseerde passkey van Google is een gestolen sessie niet genoeg: een nieuw apparaat
  heeft ook de pin van Wachtwoordbeheer nodig (S, Unit 42).
- Een passkey afdwingen die aan het apparaat vastzit, vraagt attestation met een lijst van toegestane
  authenticators. Dat kost dekking en privacy.
- De sterkste vorm is de passkey als inlog op het portaal, bovenop H+ of J: dan is voorwaarde 1
  overal gehaald, ook zonder DigiD-middel buiten de browser. Of een eigen middel na DigiD mag, is
  vraag 7. Het ontwerp noemde een passkey al als inlog bij de App Manager, in plaats van DigiD bij
  herregistratie.

**F. Device Bound Session Credentials (DBSC).** De browser maakt een sleutel in de TPM of Secure
Enclave; de server geeft alleen een nieuwe kortlevende cookie als de browser bewijst dat hij die
sleutel heeft.

- Dekking: Chrome op Windows vanaf 145, algemeen in 146 (P); macOS gefaseerd vanaf 147 (S); Edge 147
  (P). Mozilla is negatief, WebKit heeft geen standpunt (P). Zonder TPM valt het terug op gewone
  cookies (P). De specificatie is een First Public Working Draft van augustus 2025 (P).
- Stil: wie achter de ontgrendelde laptop zit, is binnen. De cookie zelf staat op schijf en werkt tot
  hij verloopt.
- Als laag onder H+ of J bindt DBSC de portaalsessie aan het apparaat. Het verkort het venster van
  een diefstal tijdens de sessie tot de looptijd van de kortlevende cookie; het sluit het niet, en
  het helpt niet tegen XSS. DBSC bindt alleen cookies van de site waar de sessie is geregistreerd
  (R).
- In H+ geeft niet de portaalcookie recht op een bewijs, maar de sessie bij de App Manager. DBSC op
  het portaal verkort daar dus niets: de App Manager en de sleuteldienst moeten zelf een DBSC-sessie
  registreren (R). Met maatregel h is dat niet meer nodig voor de berichten.
- Geen attestation: de server kan niet vaststellen dat de sleutel in hardware staat (P, zie bij de
  cache).

**K. De sleutel van de app bij een server.** Een centraal component bewaart de sleutel en de
registratie, en ondertekent namens de gebruiker. De browser kiest de sessiesleutel zelf, dus de
berichten gaan rechtstreeks en versleuteld van het magazijn naar de browser (R).

- In het profiel staat geen sleutel, en het component ziet elke ophaalronde.
- Het component zou zelf kunnen ophalen: de handtekening op de challenge is niet aan de sessiesleutel
  van de browser gebonden. Dat kan de uitgever van het bewijs in elke optie ook. K zet er een partij
  met die macht bij, met een voorraad sleutels die bij een lek direct bruikbaar is.
- De sessie bij het component is een cookie in het profiel: een dief gebruikt het component als
  ondertekenaar tot die sessie vervalt.
- Het component ziet welke magazijnen de gebruiker bevraagt, en valt het uit, dan kan niemand ophalen.
- Een afwijking van FSC voor Burgers, waar de sleutel bij de app hoort.

**Afgevallen:**

- **A. Een nieuw `registration_token` bij elke vernieuwing.** Het oude vervalt; biedt iemand met de
  juiste sleutel een vervallen token aan, dan zijn er twee exemplaren en wordt de registratie
  ingetrokken. Dan hangt het ervan af wie het eerst vernieuwt: staat het origineel uit, dan vernieuwt
  alleen de dief, en valt er niets op tot het origineel terugkomt. Dan biedt het origineel een
  vervallen token aan, en volgt intrekking. Rotatie begrenst het venster dus tot die terugkeer en
  geeft een signaal, maar haalt de eis niet. Wel nodig zodra een registratie de sessie overleeft; de
  NL GOV-profielen vragen het bij public clients (P, OIDC NL GOV §7.2). Een eerste opzet is gebouwd
  en stilgelegd; die staat niet in de repository.
- **B. Het netwerkadres.** Het adres van de echte gebruiker wisselt vaak, malware kan via de laptop
  van het slachtoffer naar buiten, en op ZAD ziet de App Manager alleen het adres van de router.
- **C. Een korte registratie.** Laat een venster van uren, in plaats van minuten.
- **I. Een clientcertificaat (mTLS).** Bindt alleen met de sleutel in een TPM of op een smartcard,
  en een website kan zo'n certificaat niet zelf uitgeven (R).
- **Eén inlogdienst bij de App Manager waarvan het portaal afnemer wordt.** Dan geeft de App Manager
  de identiteit door aan het portaal: propagatie in de zin van D2, en een inlogdienst voor meerdere
  organisaties, die in Nederland niet bestaat; TVS en de routeringsvoorziening zijn routers, geen
  inlogdienst (P). Dat de App Manager zelf laat inloggen voor de Berichten-app, is koppeling 1 van H+.
- **Een bewijs van 2 minuten met een statuslijst.** Zie H+, maatregel c en d.

## Normen die meewegen

- **Geen propagatie of afgeleide of verlengde toegang na DigiD.** De persoonsgegevens uit het
  Besluit digitale overheid (art. 6 en 7) die na een DigiD-authenticatie beschikbaar komen, mogen
  alleen tijdens die sessie gebruikt worden. Later hergebruik, ook in afgeleide vorm, vraagt een
  nieuwe authenticatie op ten minste hetzelfde niveau én een systeem dat aan de
  beveiligingsrichtlijnen van DigiD voldoet (P, Checklist aansluiten op DigiD en DigiD Machtigen
  v1.0, criterium D2; bindend via de Aansluitvoorwaarden, art. 4.7 en 5.2; voor aansluitingen vanaf
  1 december 2022). Onze lezing (R): token, bewijs en cache zijn zo'n afgeleide vorm, in de browser
  én in een mobiele app. "Besluit digitale overheid" is de citeertitel die het Besluit verwerking
  persoonsgegevens GDI heeft gekregen (Stb. 2023, 390, art. 26, P); het is dus hetzelfde besluit.
  Artikel 7 en de hoofdstuknummering waar de checklist naar verwijst, zijn niet nagelopen.
- **Aansluiten op DigiD.** Het inlogscherm van DigiD toont de naam van de afnemer (C2). Aanroep en
  terugkeer gaan zonder tussenliggende domeinen; een subdomein mag (T4, T6). Elke aansluiting heeft
  een jaarlijks assessment (Aansluitvoorwaarden 5.5, 5.6), en rechten overdragen kan alleen met
  toestemming van Logius en op naam van de afnemer (3.7, 4.4) (P). TVS biedt geen SSO (TVS §3.5), en
  Stelsel Toegang SAML staat SSO alleen toe binnen één dienstverlener (§7.3.1.1) (P). Stelsel
  Toegang SAML is een "Logius Guide" en zegt van zichzelf geen normatieve bron voor audits te zijn
  (P); wij gebruiken het als beschrijving, en wat bindt, is vraag 7.
- **Sessieduur bij DigiD.** Hooguit 15 minuten inactiviteit; de sessie vervalt ook bij uitloggen en
  als alle browserschermen of de app gesloten worden (P, dezelfde checklist, T10 voor web en A4 voor
  apps). Dezelfde 15 minuten gelden voor eHerkenning en eIDAS bij aansluiting via TVS (TVS §3.6, P).
- **eHerkenning.** Een regel zoals D2 is niet gevonden; het doelbindingsartikel in de
  gebruiksvoorwaarden voor dienstverleners (GVDV 1.24, art. 22) richt zich op de deelnemers, niet op
  de dienstverlener. SSO is een keuze per dienst (art. 17), nooit bij niveau 4, en eist de
  dienstverlener een nieuwe authenticatie, dan moet de lopende worden beëindigd (P, afsprakenstelsel
  eToegang). Dienstbemiddeling, het doorgeven van een identiteitsbevestiging aan een andere
  dienstaanbieder, bestaat (P); voor wie zij openstaat, is niet vastgesteld (vraag 8).
- **Betrouwbaarheidsniveau.** eIDAS (2015/1502, bijlage 2.2.1) eist voor "substantieel" twee
  factoren uit verschillende categorieën, en voor "hoog" bescherming tegen duplicatie (P). Een
  kopieerbare sleutel is één factor (R). De Berichtenbox voor bedrijven vraagt eHerkenning 2+ (P);
  dat is eIDAS-niveau laag, met twee factoren: "EH2+ (eIDAS: laag met 2FA)" (P, eherkenning.nl).
- **Webstandaard.** RFC 10017 (OAuth 2.0 for Browser-Based Applications, BCP 212, augustus 2026)
  zet drie patronen "in decreasing order of security": BFF, token-mediating backend, browser-only
  (§6). Een BFF is "strongly recommended" voor applicaties met persoonsgegevens (§6.1.4.3); een
  token-mediating backend alleen als een BFF niet kan (§6.2.4.4); een client die alleen in de browser
  draait, is voor zulke applicaties "not recommended" (§6.3.4.3) (P). OIDC NL GOV 1.0.1 §4.1.2: een
  browser-app "SHOULD follow" deze BCP (P).
- **NL GOV-profielen**, naar analogie, want de App Manager is geen OpenID Provider. OIDC NL GOV 1.0.1
  §7.2: refresh tokens bij public clients "SHOULD be avoided when possible"; anders roterend. §5.2.8:
  eenmalig of aan de afzender gebonden, verlopen bij inactiviteit, hooguit 6 uur. §7.1: token
  exchange voor tokens met een minimale scope. §7.3.1: het doorgeven van een identiteit via een
  tussenpersoon valt buiten het profiel. OAuth NL 1.1.0 §3.4: bij voorkeur een refresh token van
  hooguit 24 uur en, voor public clients, een access token van hooguit 15 minuten (P).
- **FSC voor Burgers** (werkversie 12 november 2026). De paragraafnummers hier zijn in die versie
  nagelezen. De code en het ontwerp van 27 oktober verwijzen naar de werkversie van 13 oktober; de
  twee zijn niet naast elkaar gelegd, en de werkversie heeft geen vaste link per versie. §2.2.7: de
  legalisator MOET de identiteit van de gebruiker controleren, de gebruiker inzage geven, laten intrekken, en zelf intrekken bij gegronde
  signalen van misbruik. §2.3 noemt als identiteitscontrole DigiD, een digitale identiteit en
  controle in persoon. §4.3.1: het bewijs draagt `bsn`, `given_name` en `family_name`. §4.3.4.1: de
  app ververst het bewijs als het binnen een minuut verloopt. §4.5.1 beschrijft revocatie met een
  Token Status List, die magazijnen cachen zolang de `ttl` aangeeft (§4.5.1.3) (P). De gebruiker is een
  natuurlijk persoon; eHerkenning komt er niet in voor.
- **NCSC, U/WA.08:** sessies hebben een beperkte levensduur, en de server bewaakt de time-out (P).
  Voor een afnemer van DigiD is deze richtlijn verplicht (checklist, D1). **U/PW.03:**
  `frame-ancestors` 'none' of 'self' (P). De toets van internet.nl is ruimer: die laat ook
  `frame-ancestors 'self'` met een of meer andere origins slagen (P, broncode van internet.nl).

## Bij elke optie

- **Een overzicht van sessies, met uitloggen elders.** Dat is de invulling van inzage en intrekken
  uit §2.2.7 zolang er geen registratie de sessie overleeft; uitloggen beëindigt de sessie, en daarmee
  de uitgifte van nieuwe bewijzen (bij H+: maatregel g). Bij opties met een registratie: een
  overzicht van activeringen.
- **Logging** van elke uitgifte, en per ophaalactie in het Logboek Dataverwerkingen (bij H+:
  maatregel e). Nu is na een vastgestelde diefstal niet te zeggen welke berichten de dief ophaalde.
- **Een melding aan de gebruiker bij een inlog vanaf een nieuw apparaat**, buiten de browser om.
- **Het betrouwbaarheidsniveau in het bewijs** (bij H+: maatregel f). Voorstel: het stelseldocument
  krijgt een vereist niveau, en de uitgever geeft geen bewijs uit onder dat niveau. Nu kent het
  stelseldocument geen niveau.
- **Intrekken heeft een reactietijd:** de looptijd van een bewijs.
- **Bij het verlaten van de pagina wist de app geheugen en scherm**, en de app stuurt
  `Cache-Control: no-store`.

## Privacy

De wetsartikelen in deze sectie zijn uit kennis aangehaald en niet opnieuw nagelezen (R).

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
- **Een vastgestelde diefstal is mogelijk een datalek** (AVG art. 4 lid 12 en art. 33: melden binnen 72
  uur; art. 34 voor de betrokkene). Vast te leggen: wie beoordeelt, en wie meldt.
- **Passkey:** de App Manager krijgt geen biometrische gegevens, alleen een publieke sleutel, een
  id en de vlag dat de gebruiker geverifieerd is.

## Toegankelijkheid en gebruikers

- **Einde van de sessie:** waarschuwen en laten verlengen (WCAG, succescriterium 2.2.1); dat doet het
  portaal. Het vaste maximum is niet te verlengen.
- **Overgang naar de eigen origin van de Berichten-app (H+):** voor de gebruiker zichtbaar; de
  overgang hoort met toetsenbord en schermlezer te volgen te zijn.
- **Een inlog bij elke paginalading (maatregel h):** herladen, een tweede tabblad of een vastgelopen
  pagina vraagt opnieuw DigiD of eHerkenning. Dat weegt zwaar voor wie inloggen moeite kost, en voor
  wie met een schermlezer of vergroting vaker herlaadt. De app moet vooraf zeggen wat herladen kost,
  en mag bij het terugkomen niets kwijt zijn behalve de inlog. Niet onderzocht bij gebruikers.
- **Pin:** een pin onthouden is een cognitieve functietest (WCAG 2.2, succescriterium 3.3.8, P; dat
  het criterium nog niet wettelijk verplicht is, is niet nagelezen, R). Het pinveld moet dan werken
  met een wachtwoordmanager; dat botst met het doel van de pin.
- **Nog niet onderzocht bij ondernemers:** hoe vaak en met wie zij het portaal gebruiken. Denk aan
  gedeeld gebruik binnen een onderneming, een passkey in het privé-account van een medewerker die
  vertrekt, en kantoor-pc's zonder TPM.

## Verificatie

Er is nog niets gebouwd of getest. Wat getoetst moet worden, en wanneer:

1. **Vóór de notitie naar Logius en DICTU gaat: een profieldiefstal naspelen.** In Chromium en
   Firefox, op Windows, macOS en Linux: het profiel kopiëren naar een andere machine en naar een ander
   account, en vaststellen of de sleutel in IndexedDB werkt en of de sessiecookie leesbaar is. Dat
   toetst de aanleiding en de portaalmaat.
2. **Maatregel h naspelen.** Een sleutel die alleen in het geheugen staat; een profiel dat tijdens de
   sessie is gestolen, krijgt geen bewijs; herladen vraagt een inlog; een tweede tabblad krijgt de
   sleutel over een `BroadcastChannel`; de inlog in een pop-up naast `Cross-Origin-Opener-Policy`.
3. **Rondetijden meten** langs de magazijnen, lokaal, via internet en onder last, in plaats van het
   model bij maatregel c.
4. **In de beproeving:** H+ naast J voor dezelfde demo-ondernemers. Zonder authenticatie toont dat
   het verloop, niet de bescherming.

## Niet uitgezocht

- Of een gestolen profiel op een andere machine werkt, per browser en besturingssysteem, voor de
  sleutel en voor cookies.
- Of maatregel h in elke browser werkt zoals beschreven: de sleutel alleen in het geheugen, het
  doorgeven tussen tabbladen, en de inlog in een pop-up.
- Welke gegevens criterium D2 precies dekt.
- Of DigiD en eHerkenning een gevraagde nieuwe authenticatie (`ForceAuthn`) door de hele keten
  honoreren.
- Of DigiD Eenmalig Inloggen nog wordt aangeboden.
- Of wat Stelsel Toegang SAML zegt over versleuteling voor de bedoelde dienstverlener, ook voor het
  huidige koppelvlak van DigiD geldt.
- Of de paragraafnummers van FSC voor Burgers gelijk zijn tussen de werkversies van 13 oktober en
  12 november.
- Voor wie dienstbemiddeling bij eHerkenning openstaat.
- Echte rondetijden langs de magazijnen en de capaciteit van de App Manager: de tijden bij maatregel c
  komen uit een model.
- Hoe ING en de DigiD-app het precies doen, en hoe de Berichtenbox voor bedrijven technisch berichten
  ontvangt.
- Het aandeel ondernemers met Chrome of Edge op hardware met een TPM.
- Of infostealers naast cookies en wachtwoorden ook IndexedDB van een website meenemen.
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
  [Stelsel Toegang SAML 1.0.0](https://gitdocumentatie.logius.nl/publicatie/st/saml/1.0.0/),
  [Functionele beschrijving TVS v1.1](https://www.dictu.nl/sites/default/files/2025-06/Functionele-beschrijving-TVS-v1.1.pdf),
  [Checklist Testen TVS 2.1](https://www.dictu.nl/sites/default/files/2025-10/Checklist-Testen-TVS-2.1.pdf),
  [Stb. 2023, 390 (routeringsvoorziening)](https://zoek.officielebekendmakingen.nl/stb-2023-390.html).
- eHerkenning: [Afsprakenstelsel eToegang](https://afsprakenstelsel.etoegang.nl/) (GVDV 1.24,
  [aansluiten als dienstbemiddelaar](https://afsprakenstelsel.etoegang.nl/Startpagina/as/aansluiten-als-dienstbemiddelaar),
  [interface-specificatie dienstbemiddelaar en dienstaanbieder](https://afsprakenstelsel.etoegang.nl/Startpagina/as/interface-specifications-db-da),
  [use cases Single Sign-On](https://afsprakenstelsel.etoegang.nl/Startpagina/as/use-cases-single-sign-on)),
  [eHerkenning en eIDAS](https://www.eherkenning.nl/en/service-providers/clients-in-europe-eidas),
  [eHerkenning, betrouwbaarheidsniveaus](https://www.eherkenning.nl/nl/betrouwbaarheidsniveaus).
- Niveaus: [eIDAS 2015/1502](https://eur-lex.europa.eu/eli/reg_impl/2015/1502/oj),
  [Berichtenbox voor bedrijven](https://ondernemersplein.overheid.nl/berichtenbox-voor-bedrijven/berichtenbox-voor-bedrijven-aanmaken/).
- Standaarden: [RFC 10017 (OAuth 2.0 for Browser-Based Applications)](https://www.rfc-editor.org/rfc/rfc10017.txt),
  [RFC 8693 (Token Exchange)](https://www.rfc-editor.org/rfc/rfc8693.txt),
  [RFC 9449 (DPoP)](https://www.rfc-editor.org/rfc/rfc9449.txt),
  [draft-ietf-oauth-status-list](https://datatracker.ietf.org/doc/draft-ietf-oauth-status-list/),
  [OAuth NL 1.1.0](https://gitdocumentatie.logius.nl/publicatie/api/oauth/),
  [OIDC NL GOV 1.0.1](https://gitdocumentatie.logius.nl/publicatie/api/oidc/),
  [FSC voor Burgers](https://docs.fsc4b.nl/specs/protocol/),
  [FAPI 2.0 Security Profile](https://openid.net/specs/fapi-security-profile-2_0-final.html),
  [EUDI ARF, bijlage 2](https://github.com/eu-digital-identity-wallet/eudi-doc-architecture-and-reference-framework)
  (`docs/annexes/annex-2/annex-2.02-high-level-requirements-by-topic.md`, VCR_01),
  [NCSC, ICT-beveiligingsrichtlijnen voor webapplicaties](https://www.ncsc.nl/api/media/sites/default/files/Richtlijn%20ICT%20beveiligingsrichtlijnen%20webapplicaties%2007-24_0.pdf),
  [WCAG 2.2, 3.3.8](https://www.w3.org/WAI/WCAG22/Understanding/accessible-authentication-minimum.html),
  [WCAG 2.2, 2.2.1](https://www.w3.org/WAI/WCAG22/Understanding/timing-adjustable.html),
  [Public Suffix List](https://publicsuffix.org/list/public_suffix_list.dat),
  [internet.nl, `http_headers.py`](https://github.com/internetstandards/Internet.nl/blob/main/checks/tasks/http_headers.py),
  [MDN, State Partitioning](https://developer.mozilla.org/en-US/docs/Web/Privacy/Guides/State_Partitioning).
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
- Infostealers:
  [Google, "Fighting cookie theft using device bound sessions"](https://blog.google/chromium/fighting-cookie-theft-using-device/),
  [Recorded Future, 2025 Identity Threat Landscape Report](https://www.recordedfuture.com/blog/identity-trend-report-march-blog),
  [NordVPN, gestolen cookies](https://nordvpn.com/nl/blog/onderzoek-gestolen-cookies/),
  [ESET, infostealers in Nederland](https://www.eset.com/nl/over/newsroom/persberichten-overzicht/persberichten/explosieve-groei-infostealers-in-nederland-eset-detecteert-meer-dan-33000-aanvallen-in-een-jaar/),
  [SecurityWeek over de Verizon DBIR 2025](https://www.securityweek.com/inside-the-verizon-2025-dbir-five-trends-that-signal-a-shift-in-the-cyber-threat-economy/),
  [SpyCloud over App-Bound Encryption](https://spycloud.com/blog/infostealers-bypass-new-chrome-security-feature/),
  [Elastic, "Katz and Mouse Game"](https://www.elastic.co/security-labs/katz-and-mouse-game),
  [Unit 42 over C4](https://unit42.paloaltonetworks.com/c4-bomb-blowing-up-chromes-appbound-cookie-encryption/),
  [CyberArk over Linus Tech Tips](https://www.cyberark.com/resources/endpoint-security/ltt-attack-targets-session-cookies-to-push-crypto-scam).
- Passkeys en pin:
  [Chromium, `unexportable_key_utils.cc`](https://github.com/chromium/chromium/blob/main/chrome/browser/webauthn/unexportable_key_utils.cc),
  [passkeys.dev](https://passkeys.dev/device-support/),
  [Corbado over PRF](https://www.corbado.com/blog/passkeys-prf-webauthn),
  [Yubico over PRF](https://developers.yubico.com/WebAuthn/Concepts/PRF_Extension),
  [Bitwarden, inloggen met passkeys](https://bitwarden.com/help/login-with-passkeys.md),
  [Unit 42 over Google Wachtwoordbeheer](https://unit42.paloaltonetworks.com/passwordless-authentication/),
  [Bitwarden-pin offline geraden](https://ambiso.github.io/bitwarden-pin).

Zonder bron in deze lijst, en dus niet na te lopen: dat een bank bij elk bezoek een middel buiten de
browser vraagt; Platformland, Common Ground en GOV.UK One Login bij maatregel b; en dat MijnOverheid
zelf de DigiD-afnemer is. Die beweringen dragen (S).
