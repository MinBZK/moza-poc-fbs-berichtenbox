# Cryptografie in het berichtenstelsel

Dit document zegt waar het berichtenstelsel handtekeningen, sleuteluitwisseling en certificaten
gebruikt, welk algoritme daar zit, wie die keuze maakt en wat de standaard toestaat. Daarna: wat er
gebeurt als de 256-bits elliptische curves niet meer veilig zijn, in welke volgorde we dat
aanpakken, en hoe het stelseldocument naar een ander ondertekenalgoritme overstapt zonder dat de
controle bij afnemers stopt.

| | |
|---|---|
| Stand | 11 december 2026 |
| Aanleiding | issue MinBZK/MijnOverheidZakelijk#1756 |
| Samenhang | MinBZK/MijnOverheidZakelijk#1703 (versleuteling bij rechtstreeks ophalen), #1704 (TLS op ZAD), #1555 (Java 25) |
| Ontwerp rechtstreeks ophalen | PR #410 in deze repository |

Issuenummers zonder repository verwijzen naar MinBZK/MijnOverheidZakelijk; PR-nummers naar deze
repository.

**Gemeten of gelezen.** Wat hier "gemeten" heet, is op de genoemde datum met OpenSSL 3.5.7 tegen
de `test`-omgeving op ZAD gemeten. De rest komt uit de code op `main`, het ontwerp in PR #410 en
de geciteerde standaarden. Plekken die niet zijn bekeken, staan als zodanig in de tabel.

## Twee dreigingen, niet één

- **Quantumcomputers** breken later elliptische curves en RSA. Voor **versleuteling** is dat nu al
  een probleem: verkeer dat vandaag wordt opgeslagen, is later te lezen. Voor **handtekeningen**
  niet: een vervalsing moet lukken op het moment dat iemand haar controleert. Daarom gingen
  #1703 en #1704 alleen over versleuteling.
- **Een klassieke verzwakking van de 256-bits curves** (P-256, en Curve25519 in X25519 en
  Ed25519) raakt handtekeningen wél meteen. Het NSA-advies van 1 december 2026
  (`CSA_Immediate_Actions_Push_Toward_PQC.PDF`) sluit die curves uit. Filippo Valsorda leest dat als
  een teken dat ze "likely broken or significantly weaker than we thought" zijn, door een gewone
  aanval ([analyse](https://words.filippo.io/nsa-advisory/)). Dat is zijn interpretatie; de NSA zegt
  niet dat ze gebroken zijn. Het advies zelf is hier niet gelezen, alleen via die analyse.

Wat het advies volgens die analyse vraagt: inventariseer sleuteluitwisseling, handtekeningen en
certificaten; ECDH/ECDSA alleen op P-384 of P-521; geen EdDSA; hybride sleuteluitwisseling volgens
RFC 10024 (`X25519MLKEM768`) mag; roots op RSA 3072 of P-384. Het eindbeeld is ML-DSA en ML-KEM.

De [TLS-richtlijnen van het NCSC](https://www.ncsc.nl/transport-layer-security/ict-beveiligingsrichtlijnen-voor-transport-layer-security)
(versie 2026-12, informatie tot en met 27 november 2026, dus van vóór het NSA-advies) waarderen
ECDHE-MLKEM als **Goed** en `X25519MLKEM768` als de groep om te configureren. ECDHE op
`secp256r1` en `x25519`, en ECDSA op `secp256r1`, zijn er **Voldoende**. RSA van 2048 tot 3071 bit
is **Uit te faseren**. ML-DSA in TLS raden ze nog niet aan: het is wel voor X.509, maar niet voor
TLS zelf gestandaardiseerd.

## Overzicht

"Wie kiest" is wie het algoritme kan veranderen: wijzelf, een standaard, de stelselbeheerder of het
platform. De standaarden zijn [FSC voor Burgers](https://docs.fsc4b.nl/specs/protocol/)
(werkversie 12 november 2026; de opvolger van BK Connect, waarvan het oude adres er nu naar
doorverwijst) en [FSC Core 2.0.0](https://gitdocumentatie.logius.nl/publicatie/fsc/core/2.0.0/) van
Logius.

### Handtekeningen

| Plek | Nu | Wie kiest | Wat de standaard toestaat | Waar |
|---|---|---|---|---|
| Handtekening op het stelseldocument | JWS `ES256`: ECDSA op P-256 met SHA-256. Vastgezet in de spec (`enum: [ES256]`), bij het ondertekenen en bij elke afnemer | wij, in het toepassingsprofiel | FSC voor Burgers 3.1: ECDSA op P-256, P-384 of "P-512", of EdDSA op Ed25519 of Ed448. Geen RSA, geen ML-DSA | `Ondertekensleutel.kt`, `StelseldocumentOndertekenaar.kt`, `stelselregister-api.yaml`; afnemers: `Stelseldocumentlezer.kt` (beheerconsole), `Afnemer.kt` (test) |
| Root en tussencertificaten van het stelseldocument | demo: root en ondertekensleutel op P-256 (`maak-keten.sh`, `prime256v1`); de wegwerpketen in ontwikkel- en testmodus ook (`Wegwerpketen.kt`, `secp256r1`). Productie: nog niet ingericht | de stelselbeheerder | geen eis in FSC voor Burgers; het NSA-advies vraagt RSA 3072 of P-384 voor roots | `demo/environment/stelselregister/pki/`, `docs/stelseldocument-toepassingsprofiel.md` |
| Browsersleutel bij rechtstreeks ophalen | ontwerp: ECDSA P-256 (`ES256`), WebCrypto, niet-exporteerbaar | wij binnen de standaard | 3.1 als hierboven. De variant HTTPS-JWT (4.4.1), die het ontwerp volgt, noemt `ES256` alleen in voorbeelden. De variant OpenID4VCI eist voor het bewijs van sleutelbezit `ES256` met een P-256-sleutel (4.4.2, stap 22 en 29). De standaard wijst erop dat de beveiligde chip van iPhones en Android-telefoons alleen P-256 kent | ontwerp in PR #410 |
| Bewijs van de App Manager (VC) | ontwerp: JWS `ES256`, sleutel op P-256 in `app_managers` van het stelseldocument | wij binnen de standaard | 3.1 | PR #410 |
| Challenge van het magazijn | ontwerp: JWS `ES256` met de magazijnsleutel uit het stelseldocument | wij binnen de standaard | 3.1 | PR #410 |
| FSC-contracten en access tokens | het algoritme volgt de sleutel van het certificaat van de peer. Demo-testnet: RSA 4096 | Logius (de lijst), de groep en de organisatie (het certificaat) | FSC Core 4.2 en 4.3: `RS256`, `RS384`, `RS512`, `ES256`, `ES384`, `ES512` | `demo/environment/*/pki/` |

### Sleuteluitwisseling en versleuteling

| Plek | Nu | Wie kiest | Wat de standaard toestaat | Waar |
|---|---|---|---|---|
| TLS naar alle publieke diensten op ZAD | gemeten: TLS 1.3 met `X25519`. Met alleen `X25519MLKEM768` aangeboden weigert de ingress (alert 40); met alleen `secp384r1` aangeboden onderhandelt hij die | het platform (ZAD, OpenShift Router) | FSC voor Burgers 3.5: minstens TLS 1.3. NCSC: `X25519MLKEM768` Goed | #1704 |
| Versleuteling bij rechtstreeks ophalen | ontwerp: JWE `ECDH-ES` op P-256 naar een tijdelijke sleutel, daarna `dir` met `A256GCM` | wij binnen de standaard | 3.3: ECIES (`ECDH-ES`) op een curve uit 3.1, of hybride `ML-KEM-768+ECDH-ES`, en die laatste "ZOU MOETEN". 3.2 en 3.4: AES-256 | #1703, PR #410 |
| mTLS tussen organisaties (FSC) | demo-testnet: RSA 4096 voor root, intermediate en peers. Groepen en cipher suites niet vastgelegd | de groep (group rules), de organisatie (PKIoverheid-certificaat) | FSC Core 1.3.2 en 4.1.6: de groep bepaalt TLS-versies en cipher suites | `demo/environment/*/pki/*.json` |
| TLS op Fundament | certificaat van cert-manager via een `Issuer` in de namespace; het sleutelalgoritme is niet gezet, dus de standaard van cert-manager (RSA 2048) | wij in de chart, het platform voor de Gateway | als ZAD | `charts/`, niet gemeten |
| Verbindingen binnen een omgeving: Redis, PostgreSQL van magazijn en logboek, Profiel, notificatie, uitvraag naar magazijn | TLS waar het profiel dat eist (`rediss://`, TLS naar het logboek, `https`); groepen en certificaten bepaalt de server | het platform of de tegenpartij | — | `RedisVerbindingValidator`, `LdvEndpointValidator`, `OutboundTlsValidator`, `OutwayTlsValidator`; niet gemeten |

### Certificaten

| Plek | Nu | Wie kiest | Waar |
|---|---|---|---|
| Servercertificaat op ZAD | gemeten: Let's Encrypt, eindcertificaat met een **P-256-sleutel**; tussencertificaat en root op P-384 (`YE2`, `Root YE`, `ISRG Root X2`) | het platform | — |
| Certificaten in FSC | demo-testnet: eigen CA op RSA 4096. Productie: PKIoverheid, het sleuteltype ligt bij uitgever en organisatie | de organisatie | `demo/environment/*/pki/` |
| Testketens in tests en scripts | P-256 en RSA 2048, zelfondertekend, kort geldig | wij | `Testketens.kt`, `test-federatie-helpers.sh`, `test-consume-service.sh`, `test-fsc-harness.sh` |

### Niet geraakt

Hashfuncties en symmetrische cryptografie vallen buiten het advies: een quantumcomputer halveert
hooguit hun sterkte, en 256 bits blijft dan genoeg.

- SHA-256 voor cache-sleutels, pseudoniemen, het sessie-id in het register, de `kid` (RFC 7638)
  en `version` van het stelseldocument, en het achtervoegsel van `Bsn.toString`.
- AES-256-GCM voor de sessie bij rechtstreeks ophalen.
- Tokens voor de beheerpoort en voor meldingen: een vergelijking in constante tijd, geen handtekening.
- `HmacSHA256` in het demopaneel, `SecureRandom` voor sessie-id's en wachtwoorden.
- De UUIDv5 van een CloudEvent gebruikt SHA-1; die id is reproduceerbaar en geen beveiliging.

**Buiten dit overzicht:** inloggen (DigiD, eHerkenning; uitgesteld met de rest van de keten-brede
authenticatie), het portaal met de Berichtenbox, en de bouwketen. Container-images worden niet
ondertekend.

## Wat er gebeurt als de 256-bits curves vallen

Uitgangspunt is het slechtste geval: wie een publieke sleutel op P-256 of Curve25519 kent, kan de
private sleutel uitrekenen. Een publieke sleutel is per definitie bekend.

| Plek | Gevolg | Hoe erg nu |
|---|---|---|
| Root en ondertekensleutel van het stelseldocument | Een aanvaller ondertekent een eigen stelseldocument met een nepmagazijn of een eigen App Manager erin, en elke afnemer accepteert het. Een nieuw algoritme voor het ondertekencertificaat helpt niet zolang de root op P-256 staat: met de rootsleutel maakt de aanvaller zelf een nieuw certificaat | hoog zodra er apps zijn; nu leest alleen de beheerconsole het document |
| Servercertificaat op ZAD | Met de private sleutel van het eindcertificaat doet een aanvaller met een plek in het netwerk zich voor als de dienst, zonder een nieuw certificaat nodig te hebben. Dat raakt elke dienst, en ook de aanname in het toepassingsprofiel dat een app een magazijn vertrouwt via TLS | hoog, maar niet door ons op te lossen |
| Sleuteluitwisseling `X25519` op ZAD | Verkeer is te ontsleutelen, opgeslagen verkeer ook. Met `X25519MLKEM768` blijft het geheim zolang ML-KEM standhoudt | hoog; #1704 lost het op |
| Browsersleutel, VC, challenge (ontwerp) | Een aanvaller doet zich voor als de app van een ondernemer (browsersleutel), geeft zichzelf een identiteit (sleutel van de App Manager), of doet zich voor als magazijn (magazijnsleutel) | nog niet gebouwd; nu aanpassen kost alleen tekst |
| `ECDH-ES` bij rechtstreeks ophalen (ontwerp) | Presentatie en sessiesleutel zijn te lezen, en daarmee de berichten | nog niet gebouwd; #1703 |
| FSC tussen organisaties | Met RSA-certificaten niet geraakt door een verzwakking van de curves. Een peer met een P-256-certificaat wel: dan is een contract of access token namens die peer te maken | laag zolang RSA; afhankelijk van de PKIoverheid-certificaten in productie |
| Fundament | Niet geraakt door de curves (RSA 2048), wel door het advies om RSA 2048 uit te faseren | laag; alleen de demo draait daar |

### Volgorde

De volgorde weegt het gevolg tegen wat het kost en wie het kan doen. Wat nu nog niets kost omdat
het niet gebouwd of ingericht is, gaat voor.

1. **De productie-root van het stelseldocument op P-384.** Die root is nog niet ingericht, dus
   kiezen kost nu niets en later een nieuwe build van elke app. RSA 3072 mag ook, maar een
   ondertekencertificaat op P-384 past bij `ES384`. Bij een uitgever als PKIoverheid is te toetsen
   of die een certificaat op P-384 levert met de OIN in `subject.serialNumber`.
2. **Het ontwerp voor rechtstreeks ophalen.** Het algoritme komt per sleutel in het
   stelseldocument te staan, zodat magazijnen en App Managers kunnen wisselen zonder nieuwe
   afspraak. Voor magazijnen en App Managers kan P-384 meteen, binnen de standaard. Voor de
   browsersleutel ook: de variant HTTPS-JWT schrijft geen curve voor, en WebCrypto maakt ook een
   niet-exporteerbare sleutel op P-384. Een app die haar sleutel in de beveiligde chip van een
   telefoon bewaart, blijft wel op P-256 aangewezen; het magazijn moet dus allebei kunnen
   accepteren, elk vastgelegd per sleutel (vraag 3 en 5 hieronder).
3. **De ingress van ZAD.** `X25519MLKEM768` (#1704), en een eindcertificaat op P-384 of RSA 3072.
   Let's Encrypt geeft eindcertificaten op P-384 uit; de vraag is of de router van ZAD daarom kan
   vragen. Dat tweede is een nieuw verzoek aan het platformteam.
4. **Het stelseldocument naar `ES384`,** volgens de overstap hieronder. Uiterlijk bij het
   inrichten van productie, en eerder zodra er een afnemer buiten de beheerconsole is. De demo-root
   gaat dan mee.
5. **De verbindingen binnen een omgeving meten:** Redis, PostgreSQL, Profiel en de FSC-outway.
6. **ML-DSA als eindbeeld,** na de overstap naar Java 25 (#1555, JEP 497) en zodra FSC voor
   Burgers en JOSE het toestaan. Bouncy Castle kan ML-DSA ook op Java 21. Welk JOSE-`alg` erbij
   hoort, staat nog in een IETF-draft. In de browser zit ML-DSA niet in WebCrypto; met een
   JavaScript-bibliotheek is de sleutel niet meer niet-exporteerbaar.

## Stelseldocument: overstappen op een ander ondertekenalgoritme

Elke afnemer zet nu `alg` vast op `ES256` en legt één root vast. Dat is bewust: een afnemer die het
algoritme uit de header overneemt, laat de aanvaller kiezen. De overstap moet die eigenschap houden.

### Ontwerp: één algoritme per versie

Een nieuw ondertekenalgoritme is voor een afnemer een brekende wijziging: zijn stap 1 en zijn root
veranderen. Volgens de API Design Rules hoort daar een nieuwe major versie bij, met een
aangekondigde einddatum en een vaste overgangsperiode.

| Pad | Algoritme | Root |
|---|---|---|
| `GET /api/v1/stelseldocument` | `ES256`, P-256 | de huidige |
| `GET /api/v2/stelseldocument` | `ES384`, P-384 | een nieuwe root op P-384 |

- **Dezelfde inhoud.** Beide paden leveren dezelfde payload met dezelfde `version` en `iat`;
  alleen de envelop verschilt. De zes verificatiestappen blijven, met per versie een eigen
  waarde in stap 1 en een eigen root.
- **Een afnemer kent één versie.** Een app die v2 leest, legt alleen `ES384` en de nieuwe root
  vast, en accepteert `ES256` niet. Een aanvaller die P-256 breekt, kan zo'n app dus niets
  wijsmaken, ook niet door een v1-document aan te bieden.
- **De sleutelset** (`/.well-known/jwks.json`) toont tijdens de overgang de sleutels van beide
  versies, elk met zijn eigen `alg`.
- **Aankondigen.** Vanaf het moment dat v2 er is, draagt elk v1-antwoord `Deprecation` (RFC 9745)
  en `Sunset` (RFC 8594) met de einddatum. Na die datum antwoordt v1 met `410 Gone`.

### Stappen

1. **v2 publiceren naast v1.** De dienst laadt twee sleutels en ondertekent elk exemplaar twee
   keer. Niemand leest v2 nog; voor afnemers verandert er niets.
2. **Afnemers stappen over.** Een nieuwe build van de app bevat de nieuwe root en leest v2. Oude
   builds lezen v1 en blijven werken.
3. **Einddatum aankondigen,** met een vaste overgangsperiode, in de headers en bij de deelnemers.
4. **v1 uitzetten.** Een app die dan nog v1 leest, krijgt geen geldig document meer. Dat is het
   einde van de overgangsperiode, niet een onderbreking ervan.

Tijdens stap 1 tot en met 3 werken het oude en het nieuwe algoritme allebei, elk voor zijn eigen
afnemers. Bij een volgende wissel, naar ML-DSA, herhaalt hetzelfde zich met v3.

### Wat we niet doen, en waarom

- **Meer algoritmen toestaan in één versie,** met `alg` uit de header. Een afnemer die `ES256` en
  `ES384` allebei accepteert, is zo sterk als `ES256`: de aanvaller levert een `ES256`-document.
  Dat is precies wat de vastzetting nu voorkomt.
- **Twee handtekeningen in één document** (JWS JSON-serialisatie, `application/jose+json`). Elke
  afnemer vertrouwt er toch maar één, en de regels voor de header en de compacte vorm veranderen
  voor iedereen. Het levert hetzelfde op als twee versies, met meer werk aan de kant van de afnemer.
- **Alleen een nieuw ondertekencertificaat.** Dat is onzichtbaar voor afnemers, maar zolang `alg`
  en de root op P-256 staan, verandert er niets aan het risico.

### Wat het in code vraagt

Niet in deze wijziging gebouwd. `Ondertekensleutel` accepteert dan naast P-256 ook P-384 en leidt
`alg` af uit de curve; `StelseldocumentOndertekenaar` ondertekent per versie; er komt een v2-pad in
`stelselregister-api.yaml`, een Bruno-request en een v2-sleutel in de keystore. De lezer in de
beheerconsole krijgt per versie een root en een algoritme in zijn configuratie.

## Vragen aan de beheerders van de standaarden

**FSC voor Burgers** (opvolger van BK Connect). Redactie: Team Mijn Betaaloverzicht van het CJIB;
contact via [digilab.overheid.nl/chat](https://digilab.overheid.nl/chat). Een openbare issuetracker
staat niet in de standaard.

1. Komt ML-DSA in 3.1, en zo ja met welke parameterset en welk JOSE-`alg`?
2. 3.1 noemt "P-512 (ook bekend als secp512r1)". Die curve bestaat niet; is P-521 (`secp521r1`)
   bedoeld?
3. De variant OpenID4VCI eist `ES256` en een P-256-sleutel voor het bewijs van sleutelbezit
   (4.4.2, stap 22 en 29). Kan dat een lijst worden, zodat een app zonder beveiligde chip P-384 kan
   gebruiken?
4. Hoe ziet de standaard een algoritmewissel voor het stelseldocument en voor de sleutels van
   organisaties en App Managers? Staat het algoritme per sleutel in het document, en is er een
   afgesproken overgangsperiode?
5. Hoe weegt de standaard het NSA-advies van 1 december 2026, nu P-256 voor sleutels in de
   beveiligde chip van telefoons de enige optie is? Wat is het plan als P-256 vervalt?
6. Wordt hybride `ML-KEM-768+ECDH-ES` in 3.3 een MOET, en komt er een eis voor hybride
   sleuteluitwisseling in TLS (3.5)?

**FSC Core** (Logius), voor de groep van het berichtenstelsel:

7. Komen er group rules voor TLS-groepen en sleutels van certificaten, bijvoorbeeld hybride
   sleuteluitwisseling en minimaal P-384 of RSA 3072? Komt ML-DSA in de lijst voor contracten en
   access tokens (4.2, 4.3)?

Deze vragen zijn opgesteld maar nog niet uitgezet. Waar ze te volgen zijn, komt bij
MinBZK/MijnOverheidZakelijk#1756 te staan.
