# Cryptografie in het berichtenstelsel

Dit document zegt waar het berichtenstelsel handtekeningen, sleuteluitwisseling en certificaten
gebruikt, welk algoritme daar zit, wie die keuze maakt en wat de standaard toestaat. Daarna: wat er
gebeurt als de 256-bits elliptische curves niet meer veilig zijn, en in welke volgorde we dat
aanpakken.

Het stelsel kent twee routes naar een bericht, en die staan hier los van elkaar:

- **[Deel 1: de BUS-route](#deel-1-de-bus-route).** De standaardroute. Het portaal vraagt berichten
  op bij het Berichten Uitvraag Systeem (BUS), dat ze via FSC bij de magazijnen ophaalt.
- **[Deel 2: de route FSC voor Burgers](#deel-2-aanvullend-de-route-fsc-voor-burgers).** Een
  aanvullende route, in de architectuur "Rechtstreeks ophalen": een app haalt berichten zonder
  portaal en BUS bij de magazijnen op. Alleen het stelselregister, dat het stelseldocument
  publiceert, is gebouwd; de rest is ontwerp.

Deel 1 is zonder deel 2 te lezen en uit te voeren. Deel 2 noemt alleen wat er bij die route bijkomt.

- **Stand:** 11 december 2026
- **Aanleiding:** issue [MinBZK/MijnOverheidZakelijk#1756](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1756)
- **Samenhang BUS-route:** [#1704](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1704) (TLS op ZAD), [#1555](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1555) (Java 25)
- **Samenhang FSC voor Burgers:** [#1703](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1703) (versleuteling bij rechtstreeks ophalen), het ontwerp in
  [PR #410](https://github.com/MinBZK/moza-poc-fbs-berichtenbox/pull/410)

Issuenummers zonder repository verwijzen naar MinBZK/MijnOverheidZakelijk; PR-nummers naar deze
repository.

**Gemeten of gelezen.** Wat hier "gemeten" heet, is op de genoemde datum met OpenSSL 3.5.7 tegen
de `test`-omgeving op ZAD gemeten. De rest komt uit de code op `main`, het ontwerp in [PR #410](https://github.com/MinBZK/moza-poc-fbs-berichtenbox/pull/410) en
de geciteerde standaarden. Plekken die niet zijn bekeken, staan als zodanig in de tabel.

"Wie kiest" is in de tabellen wie het algoritme kan veranderen: wijzelf, een standaard, de
stelselbeheerder, een organisatie of het platform.

## Twee dreigingen, niet één

- **Quantumcomputers** breken later elliptische curves en RSA. Voor **versleuteling** is dat nu al
  een probleem: verkeer dat vandaag wordt opgeslagen, is later te lezen. Voor **handtekeningen**
  niet: een vervalsing moet lukken op het moment dat iemand haar controleert. Daarom gingen
  [#1703](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1703) en [#1704](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1704) alleen over versleuteling.
- **Een klassieke verzwakking van de 256-bits curves** (P-256, en Curve25519 in X25519 en
  Ed25519) raakt handtekeningen wél meteen. Het NSA-advies van 1 december 2026
  (`CSA_Immediate_Actions_Push_Toward_PQC.PDF`) vraagt volgens de analyse hieronder om alles te
  inventariseren wat buiten CNSA valt, met curves anders dan P-384 en P-521 en EdDSA als voorbeeld; daarmee vallen ze erbuiten.
  Filippo Valsorda leest dat als een teken dat ze "likely broken or significantly weaker than we thought" zijn, door een gewone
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

## Deel 1: de BUS-route

Van de browser naar het portaal, van het portaal naar het BUS, en van het BUS naar de magazijnen; ook
aanleveren, aanmelden, notificeren en het profiel horen hierbij. De standaard voor het verkeer
tussen organisaties is [FSC Core 2.0.0](https://gitdocumentatie.logius.nl/publicatie/fsc/core/2.0.0/)
van Logius. Per verbinding is in te stellen of het verkeer door FSC loopt; zonder die instelling gaat
het rechtstreeks, buiten ontwikkelen en testen over HTTPS.

Onze eigen code ondertekent op deze route niets: dat doet de FSC-implementatie. Het zwaartepunt ligt
dus bij de sleuteluitwisseling, want daarmee is opgeslagen verkeer met persoonsgegevens later te
lezen.

### Sleuteluitwisseling en versleuteling

| Plek | Nu | Wie kiest | Wat de standaard toestaat | Waar |
|---|---|---|---|---|
| TLS naar alle publieke diensten op ZAD | gemeten: TLS 1.3 met `X25519`. Met alleen `X25519MLKEM768` aangeboden weigert de ingress (alert 40); met alleen `secp384r1` aangeboden onderhandelt hij die | het platform (ZAD, OpenShift Router) | NCSC: `X25519MLKEM768` Goed | [#1704](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1704) |
| mTLS tussen organisaties (FSC) | demo-testnet: certificaten op RSA 4096. De sleuteluitwisseling is ECDHE, met de groep die de implementatie (OpenFSC) kiest; niet gemeten | de groep (group rules), de implementatie, de organisatie (PKIoverheid-certificaat) | FSC Core 1.3.2 en 4.1.6: de groep bepaalt TLS-versies en cipher suites; over groepen zegt de standaard niets | `demo/environment/*/pki/*.json` |
| Verbindingen die onze diensten opzetten, waar TLS aan staat | Redis: `rediss://` met certificaatcontrole verplicht buiten dev/test (`RedisVerbindingValidator`). Logboek: TLS verplicht tenzij de klep aanstaat, maar `sslmode=require` volstaat, en dat controleert het certificaat niet (`OutboundTlsValidator`). Database van het magazijn: geen eis in de code; het voorbeeld voor CloudNativePG zet `verify-full` met een eigen CA van CloudNativePG. Profiel, notificatie, magazijnen: `https` verplicht (`OutboundTlsValidator`, `OutwayTlsValidator`). De client is Java 21, met de groepen hierboven | wij voor de eis; de server en de JDK voor de groep en het certificaat | NCSC: `X25519MLKEM768` Goed | niet gemeten |
| TLS die een dienst zelf termineert (`app`) | de standaard in `%prod`, maar nu nergens in gebruik. De JVM kiest de groep. Java 21, en ook Java 25, biedt `X25519MLKEM768` niet aan; welke groepen hij aanbiedt is wel in te stellen met `jdk.tls.namedGroups` | wij, met de JDK | NCSC: `X25519MLKEM768` Goed | `HttpTlsValidator.kt` |
| Binnen een omgeving op ZAD en Fundament | de diensten termineren zelf geen TLS (`HTTP_TLS_TERMINATION=mesh`): het stuk van de ingress of Gateway naar de pod is platte HTTP. Op ZAD lopen ook Redis (`redis://`) en het logboek (klep `FBS_LDV_UNSAFE_ALLOW_PLAINTEXT_ENDPOINT`) zonder TLS, en de database van het magazijn zonder `sslmode`, waarmee pgJDBC terugvalt op `prefer`. Op Fundament loopt Redis als `redis://` (klep `FBS_REDIS_UNSAFE_ALLOW_PLAINTEXT`); database en logboek staan daar op `verify-full` | het platform (pod-netwerk), wij (de kleppen) | geen cryptografische eis: dit verkeer heeft geen TLS. BIO 13.2.1 vraagt versleuteling van persoonsgegevens over het netwerk | `.github/workflows/deploy.yml`, `demo/environment/zad-demo/`, `charts/README.md` |
| TLS op Fundament | certificaat van cert-manager via een `Issuer` in de namespace, zonder sleutelalgoritme, dus de standaard van cert-manager (RSA 2048) | wij in `charts/demo-op-fundament/`, het platform voor de Gateway | als ZAD | `charts/demo-op-fundament/lib.sh`; niet gemeten |

### Handtekeningen

| Plek | Nu | Wie kiest | Wat de standaard toestaat | Waar |
|---|---|---|---|---|
| FSC-contracten en access tokens | het algoritme volgt de sleutel van het certificaat van de peer. Demo-testnet: RSA 4096 | Logius (de lijst), de groep en de organisatie (het certificaat) | FSC Core 4.2.3 en 4.3: `RS256`, `RS384`, `RS512`, `ES256`, `ES384`, `ES512` | `demo/environment/*/pki/` |

### Certificaten

| Plek | Nu | Wie kiest | Wat de standaard toestaat | Waar |
|---|---|---|---|---|
| Certificaten in FSC | demo-testnet: eigen CA op RSA 4096. Productie: PKIoverheid, het sleuteltype ligt bij uitgever en organisatie | de organisatie | FSC Core: geen eis; de group rules en PKIoverheid | `demo/environment/*/pki/` |
| Servercertificaat op ZAD | gemeten: Let's Encrypt, eindcertificaat met een **P-256-sleutel**; tussencertificaat en root op P-384 (`YE2`, `Root YE`, `ISRG Root X2`) | het platform | NCSC: ECDSA op `secp256r1`, `secp384r1`, `secp521r1` Voldoende; RSA vanaf 3072 bit Voldoende, 2048 tot 3071 Uit te faseren | — |
| Testcertificaten in tests en scripts | P-256 en RSA 2048, zelfondertekend, kort geldig; de lokale CA van het Fundament-testcluster op P-256 | wij | n.v.t.: alleen tests en lokale proeven | `HttpsMagazijnResource.kt`, `test-federatie-helpers.sh`, `test-consume-service.sh`, `test-fsc-harness.sh`, `charts/fundament-testcluster/lib.sh` |

### Niet geraakt

Hashfuncties en symmetrische cryptografie vallen buiten het advies: een quantumcomputer halveert
hooguit hun sterkte, en 256 bits blijft dan genoeg.

- SHA-256 voor cache-sleutels, pseudoniemen, het sessie-id in het register en het achtervoegsel van
  `Bsn.toString`.
- Tokens voor de beheerpoort en voor meldingen: een vergelijking in constante tijd, geen handtekening.
- `HmacSHA256` in het demopaneel, `SecureRandom` voor sessie-id's en wachtwoorden.
- De UUIDv5 van een CloudEvent gebruikt SHA-1; die id is reproduceerbaar en geen beveiliging.

**Buiten dit overzicht:** het portaal met de Berichtenbox, de bouwketen (container-images worden niet
ondertekend), en inloggen met wat daaruit volgt: DigiD, eHerkenning, het token van de Interactielaag
en het pseudoniem van BSNk. Dat laatste is uitgesteld met de rest van de keten-brede authenticatie.
Het doelbeeld geeft het token en het pseudoniem wel een handtekening, zonder algoritme; bij het
inrichten horen ze in dit overzicht.

### Gevolgen als de 256-bits curves vallen

Uitgangspunt is het slechtste geval: wie een publieke sleutel op P-256 of Curve25519 kent, kan de
private sleutel uitrekenen. Een publieke sleutel is per definitie bekend.

| Plek | Gevolg | Hoe erg nu |
|---|---|---|
| Sleuteluitwisseling `X25519` op ZAD | Verkeer is te ontsleutelen, opgeslagen verkeer ook. Met `X25519MLKEM768` blijft het geheim zolang ML-KEM standhoudt | hoog; voor verkeer van browsers lost [#1704](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1704) het op. Waar onze eigen dienst de client is, biedt Java 21 geen hybride groep aan (punt 3 van de volgorde) |
| FSC tussen organisaties | De certificaten op RSA zijn niet geraakt, de sleuteluitwisseling wel: zonder hybride groep is het verkeer tussen organisaties te ontsleutelen, ook opgeslagen verkeer. Een peer met een P-256-certificaat kan bovendien worden nagedaan. Contracten binden de outway aan de vingerafdruk van zijn publieke sleutel (FSC Core 4.1.6.2): een ander sleuteltype vraagt nieuwe contracten | hoog voor de vertrouwelijkheid, want hier gaan persoonsgegevens over; niet gemeten; punt 2 van de volgorde |
| Aanroepen van onze diensten via een publieke route | Op ZAD lopen uitvraag naar Profiel en naar de magazijnen, en magazijn naar notificatie en aanmelding, via de publieke route op 443, met het BSN in `X-Ontvanger`. De client is Java 21 zonder hybride groep: opgeslagen verkeer is later te ontsleutelen, en bij een verzwakte curve meteen | hoog; persoonsgegevens; punt 3 van de volgorde |
| Servercertificaten op het web | Een aanvaller met een plek in het netwerk doet zich voor als de dienst. Daarvoor is het eindcertificaat van ZAD niet eens nodig: elke vertrouwde CA met een P-256-sleutel kan dan een certificaat voor het domein uitgeven, en zulke roots staan in de gangbare trust stores. Tussen organisaties geldt dat niet: FSC vertrouwt alleen de CA's op de lijst van de groep (FSC Core 4.1.5) | hoog, en niet door ons op te lossen |
| Verbindingen binnen een deployment | Op ZAD en Fundament lopen ze nu al grotendeels zonder TLS; een zwakkere curve verandert daar niets, de bescherming ligt bij het pod-netwerk. Waar wel TLS loopt, is het verkeer te ontsleutelen zolang de JDK `x25519` of `secp256r1` kiest. Een database- of logboekverbinding zonder certificaatcontrole is bovendien over te nemen, ook zonder verzwakte curve | los van dit advies: zonder TLS binnen een deployment vraagt productie een versleuteld pod-netwerk |
| Fundament | Zoals ZAD voor de sleuteluitwisseling; het NCSC waardeert certificaten op RSA 2048 als Uit te faseren | laag; alleen de demo draait daar |

### Volgorde voor de BUS-route

De volgorde weegt het gevolg tegen wat het kost en wie het kan doen.

1. **Sleuteluitwisseling op de ingress van ZAD:** `X25519MLKEM768` ([#1704](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1704)). Een eindcertificaat op
   P-384 of RSA 3072 volgt het advies, maar beschermt niet tegen overname zolang er vertrouwde CA's
   op P-256 bestaan. Dat tweede is een nieuw verzoek aan het platformteam.
2. **Sleuteluitwisseling tussen organisaties:** de FSC-verbinding tussen inway en outway meten, en
   daarna in de groep afspreken welke groepen en sleuteltypen mogen (vraag 1).
3. **Sleuteluitwisseling van onze eigen diensten.** Voor onze eigen clients, en waar een dienst zelf
   TLS termineert, kan nu al `jdk.tls.namedGroups` met alleen `secp384r1` en `secp521r1`. Staan
   `x25519` of `secp256r1` er nog in, dan kan een server toch daarop uitkomen; een server die alleen
   die groepen kent, weigert dan, en dat is de bedoeling. De ingress van ZAD accepteert `secp384r1`
   (gemeten). Het dekt de sleuteluitwisseling bij een klassieke verzwakking, niet de authenticatie en
   niet de quantumcomputer. Hybride sleuteluitwisseling vraagt een andere TLS-implementatie (Bouncy
   Castle JSSE) of een latere JDK: Java 25 ([#1555](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1555)) biedt `X25519MLKEM768` niet aan.
4. **De logboekverbinding naar `verify-full`.** Dat staat los van het advies, maar zonder
   certificaatcontrole helpt een sterkere sleuteluitwisseling niet tegen overname.
5. **ML-DSA als eindbeeld** voor contracten, access tokens en certificaten, zodra FSC Core, de
   FSC-implementatie en de uitgever van de certificaten het ondersteunen (vraag 2).

### Vragen aan de beheerders van FSC Core

Aan Logius, voor de groep van het berichtenstelsel. Opgesteld, nog niet uitgezet; waar ze te volgen
zijn, komt bij [MinBZK/MijnOverheidZakelijk#1756](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1756) te staan.

1. Komen er group rules voor de **groepen** van de sleuteluitwisseling, bijvoorbeeld
   `X25519MLKEM768` of `SecP384r1MLKEM1024`, en voor sleutels van certificaten, bijvoorbeeld
   minimaal P-384 of RSA 3072? FSC Core 1.3.2 en 4.1.6.1 noemen alleen TLS-versies en cipher
   suites, en in TLS 1.3 bepaalt een cipher suite de sleuteluitwisseling niet.
2. Komt ML-DSA in de lijst voor contracten en access tokens (4.2.3, 4.3)? En hoe ziet FSC Core een
   wissel van sleuteltype, nu contracten aan de vingerafdruk van de publieke sleutel hangen
   (4.1.6.2) en zo'n wissel dus nieuwe contracten vraagt?

## Deel 2: aanvullend, de route FSC voor Burgers

De app haalt het stelseldocument op, leest daaruit welke magazijnen er zijn, en haalt de berichten
daar zelf op. De standaard is [FSC voor Burgers](https://docs.fsc4b.nl/specs/protocol/) (werkversie
12 november 2026; de opvolger van BK Connect, waarvan het oude adres er nu naar doorverwijst).
Ondanks de naam loopt deze route niet via de inways, outways en contracten uit deel 1.

Het BUS leest het stelseldocument niet: het kent de magazijnen uit zijn eigen configuratie. Nu leest
alleen de beheerconsole het document.

**Wat gelijk is aan deel 1.** De app bereikt het stelselregister en de magazijnen via dezelfde
publieke TLS, dus de rijen over de ingress en het servercertificaat van ZAD gelden ook hier, net als
punt 1 van die volgorde. FSC voor Burgers 3.5 eist minstens TLS 1.3; dat is er.

**Wat anders is.** Het ontwerp gebruikt gewone TLS, zonder clientcertificaat (de standaard laat mTLS
wel toe), en er is geen groep met een eigen lijst van CA's. Het vertrouwen hangt hier dus aan de
handtekeningen, en een klassieke verzwakking van de curves maakt die meteen te vervalsen.

### Handtekeningen in FSC voor Burgers

| Plek | Nu | Wie kiest | Wat de standaard toestaat | Waar |
|---|---|---|---|---|
| Handtekening op het stelseldocument | JWS `ES256`: ECDSA op P-256 met SHA-256. Vastgezet in de spec (`enum: [ES256]`), bij het ondertekenen en bij elke afnemer | wij, in het toepassingsprofiel | FSC voor Burgers 3.1: ECDSA op P-256, P-384 of "P-512", of EdDSA op Ed25519 of Ed448. Geen RSA, geen ML-DSA | `Ondertekensleutel.kt`, `StelseldocumentOndertekenaar.kt`, `stelselregister-api.yaml`; afnemers: `Stelseldocumentlezer.kt` (beheerconsole), `Afnemer.kt` (test) |
| Root van het stelseldocument | demo: root op P-256 die het ondertekencertificaat direct uitgeeft, zonder tussencertificaat (`maak-keten.sh`, `prime256v1`); de wegwerpketen in ontwikkel- en testmodus ook (`Wegwerpketen.kt`, `secp256r1`). Productie: nog niet ingericht | de stelselbeheerder; bij een publieke uitgever als PKIoverheid kiest die het algoritme van root en tussencertificaten | geen eis in FSC voor Burgers; het NSA-advies vraagt volgens die analyse RSA 3072 of P-384 voor roots | `demo/environment/stelselregister/pki/`, `docs/stelseldocument-toepassingsprofiel.md` |
| Browsersleutel bij rechtstreeks ophalen | ontwerp: ECDSA P-256 (`ES256`), WebCrypto, niet-exporteerbaar | wij binnen de standaard | 3.1 als hierboven. De variant HTTPS-JWT, die het ontwerp volgt, noemt `ES256` alleen in voorbeelden (4.3.4). De variant OpenID4VCI eist voor het bewijs van sleutelbezit `ES256` met een P-256-sleutel (4.4.2, stap 22 en 29). Volgens de standaard kennen de beveiligde chips van iPhones en Android-telefoons alleen P-256 | ontwerp in [PR #410](https://github.com/MinBZK/moza-poc-fbs-berichtenbox/pull/410) |
| Bewijs van de App Manager (VC) | ontwerp: JWS `ES256`, sleutel op P-256 in `app_managers` van het stelseldocument | wij binnen de standaard | 3.1 | [PR #410](https://github.com/MinBZK/moza-poc-fbs-berichtenbox/pull/410) |
| Challenge van het magazijn | ontwerp: JWS `ES256` met de magazijnsleutel uit het stelseldocument | wij binnen de standaard | 3.1 | [PR #410](https://github.com/MinBZK/moza-poc-fbs-berichtenbox/pull/410) |
| Testketens in tests | P-256, P-384 en RSA 2048, zelfondertekend, kort geldig | wij | n.v.t.: alleen tests | `Testketens.kt` (stelselregister), `Testketen.kt` (beheerconsole) |

### Versleuteling in FSC voor Burgers

| Plek | Nu | Wie kiest | Wat de standaard toestaat | Waar |
|---|---|---|---|---|
| Versleuteling bij rechtstreeks ophalen | ontwerp: JWE `ECDH-ES` op P-256 naar een tijdelijke sleutel, daarna `dir` met `A256GCM` | wij binnen de standaard | 3.3: ECIES (`ECDH-ES`) op een curve uit 3.1, of hybride `ML-KEM-768+ECDH-ES`, en die laatste "ZOU MOETEN". 3.2 en 3.4: AES-256. De variant OpenID4VCI staat voor het credential alleen `ECDH-ES` toe (4.4.2.4.1) | [#1703](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1703), [PR #410](https://github.com/MinBZK/moza-poc-fbs-berichtenbox/pull/410) |

Niet geraakt, om dezelfde reden als in deel 1: AES-256-GCM voor de sessie, en SHA-256 voor de `kid`
(RFC 7638) en `version` van het stelseldocument.

### Gevolgen voor FSC voor Burgers

Met hetzelfde uitgangspunt als in deel 1.

| Plek | Gevolg | Hoe erg nu |
|---|---|---|
| Root en ondertekensleutel van het stelseldocument | Een aanvaller ondertekent een eigen stelseldocument met een nepmagazijn of een eigen App Manager erin, en elke afnemer accepteert het. Een nieuw algoritme voor het ondertekencertificaat helpt niet zolang de root op P-256 staat: met de rootsleutel maakt de aanvaller zelf een nieuw certificaat | hoog zodra er apps zijn; nu leest alleen de beheerconsole het document |
| Servercertificaten op het web | Zoals in deel 1: een aanvaller doet zich voor als de dienst. Een app kan een magazijn dus niet via TLS alleen vertrouwen; de magazijnsleutel in het stelseldocument moet dat dragen | hoog zodra er apps zijn |
| Browsersleutel, VC, challenge (ontwerp) | Een aanvaller doet zich voor als de app van een ondernemer (browsersleutel), geeft zichzelf een identiteit (sleutel van de App Manager), of doet zich voor als magazijn (magazijnsleutel). Het ontwerp (sectie "Post-quantum") gaat ervan uit dat het ontbreken van ML-KEM de handtekeningen niet raakt, omdat een vervalsing op het moment zelf moet lukken. Dat geldt voor een quantumcomputer, niet voor een klassieke verzwakking: dan lukt de vervalsing meteen | nog niet in productie; nu aanpassen is het goedkoopst |
| `ECDH-ES` bij rechtstreeks ophalen (ontwerp) | Presentatie en sessiesleutel zijn te lezen, en daarmee de berichten | nog niet in productie; [#1703](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1703) |

### Volgorde voor FSC voor Burgers

Deze volgorde staat los van die voor de BUS-route en houdt haar niet op. Punt 1 en 2 horen klaar te
zijn vóór de eerste app: nu kosten ze weinig, omdat er nog geen apps zijn en de productie-root niet
is ingericht.

1. **De verificatieregels van het stelseldocument aanpassen,** zoals in de overstap hieronder:
   het algoritme volgt uit de sleutel, de afnemer legt een minimale sterkte vast, gaat nooit terug
   naar een zwakkere sleutel, en controleert de geldigheid van de root zelf. Er zijn nog geen apps, dus dit kost nu alleen de beheerconsole en
   de tests.
2. **De productie-root en het ondertekencertificaat op P-384.** Die root is nog niet ingericht, dus
   kiezen kost nu niets en later een nieuwe build van elke app. Bij een uitgever als PKIoverheid is
   te toetsen of die een certificaat op P-384 levert met de OIN in `subject.serialNumber`, en op
   welke sleutels de root en de tussencertificaten staan. De demo-keten gaat tegelijk naar P-384.
   Kies ook bewust de **looptijd van de root**: na een breuk is dat de enige harde grens aan een
   oude build, en een kortere looptijd betekent vaker een verplichte nieuwe build. Bij een publieke
   uitgever bepaalt die de looptijd; dan legt de afnemer naast de root een eigen datum "vertrouwen
   tot" in de build vast.
3. **Het ontwerp voor rechtstreeks ophalen.** Magazijnen en App Managers kunnen binnen de standaard
   een sleutel op P-384 in het stelseldocument zetten, en de browser kan ook een niet-exporteerbare
   sleutel op P-384 maken; de variant HTTPS-JWT schrijft geen curve voor. Bij ons ligt P-256 wel
   vast in het toepassingsprofiel, de specs en de code; dat is eerst te wijzigen. Het algoritme
   volgt dan uit `crv` van de sleutel, zoals hieronder voor het stelseldocument. Een app die haar
   sleutel in de beveiligde chip van een iPhone bewaart, blijft op P-256 aangewezen (vraag 3 en 5).
4. **ML-DSA als eindbeeld,** na de overstap naar Java 25 ([#1555](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1555), JEP 497) en zodra FSC voor
   Burgers en JOSE het toestaan. Bouncy Castle kan ML-DSA ook op Java 21. Welk JOSE-`alg` erbij
   hoort, staat nog in een IETF-draft. In de browser zit ML-DSA niet in WebCrypto; met een
   JavaScript-bibliotheek is de sleutel niet meer niet-exporteerbaar. ML-DSA vraagt een nieuwe
   root, dus de overstap met een nieuwe versie hieronder.

### Stelseldocument: overstappen op een ander ondertekenalgoritme

Elke afnemer zet nu `alg` vast op `ES256` en legt één root vast. Dat voorkomt dat een aanvaller het
algoritme kiest. Maar een afnemer is zo sterk als de **zwakste sleutel die naar zijn root leidt**,
niet als het algoritme in de header. De overstap begint daarom bij de regels van de afnemer.

#### Regels voor de afnemer

- **Het algoritme volgt uit de sleutel.** Het eerste certificaat in `x5c` bepaalt het algoritme:
  P-256 geeft `ES256`, P-384 geeft `ES384`. Een ander sleuteltype, of een `alg` in de header die er
  niet bij hoort, weigert de afnemer. Zonder die koppeling ondertekent een P-256-sleutel een
  document met `alg` `ES384`: de JCA controleert `SHA384withECDSA` met een P-256-sleutel zonder
  bezwaar. jose4j weigert dat wel, maar de verificatiestappen eisen het niet van een app.
- **Een minimale sterkte voor elk certificaat in het pad, ook de root.** De afnemer legt naast de
  root vast welke sleutels hij accepteert, bijvoorbeeld alleen P-384 voor het ondertekencertificaat
  en P-384 of RSA vanaf 3072 bit voor elke CA, en dat elk certificaat met SHA-256 of sterker is
  ondertekend. Ook de tussencertificaten tellen: een CA op P-256 onder een sterke root kan anders een
  certificaat op P-384 met de OIN van de stelselbeheerder uitgeven. De vastgelegde root toetst hij
  bij de start; padvalidatie doet dat niet, want het trust anchor valt erbuiten.
- **Nooit terug naar een zwakkere sleutel.** Naast `iat` uit stap 6 onthoudt de afnemer de
  sterkste sleutel van een ondertekencertificaat in een geaccepteerd document, in de vaste
  rangorde van zwak naar sterk P-256, P-384, P-521, en weigert daarna een zwakkere. De tussencertificaten vallen
  erbuiten, zodat een andere CA mogelijk blijft. Zo sluit
  het venster na een wissel bij de eerste sterkere uitgifte, en niet pas als het oude certificaat
  verloopt. De prijs: daarna kan de stelselbeheerder niet meer terug zonder nieuwe build.
- **De geldigheid van de root zelf.** Padvalidatie in Java (PKIX) controleert het trust anchor
  niet: een verlopen root met een geldig ondertekencertificaat slaagt. De afnemer controleert de
  einddatum van de root daarom zelf, of een eerdere datum "vertrouwen tot" die in de build ligt;
  die datum is de enige harde grens aan een oude build.

Deze regels beschermen een app waarvan de code niet over het kanaal komt dat ze bewaken. Een
webapp krijgt zijn code, en dus zijn vastgelegde root, via TLS van zijn eigen adres, en zijn
toestand verdwijnt als de opslag van de browser wordt gewist. Valt P-256, dan kan elke CA op P-256
een certificaat voor dat adres uitgeven (zie de gevolgen in deel 1); voor een webapp is de TLS van
zijn herkomst dus de bovengrens.

Deze regels gaan in het toepassingsprofiel en de API-beschrijving **vóór de eerste afnemer buiten
ons eigen beheer**. Een afnemer die nog `alg` exact `ES256` eist, weigert na elke wissel elk
document.

#### Drie soorten wissels

| Wissel | Hoe | Overgang |
|---|---|---|
| Ander algoritme voor het ondertekencertificaat, onder een sterke root die alleen voor het stelseldocument uitgeeft | een nieuw ondertekencertificaat, op alle replica's tegelijk | geen nieuwe build, mits de afnemer het nieuwe algoritme al accepteert; afnemers volgen met de regels hierboven |
| Geplande nieuwe root: ander algoritme (in productie, later ML-DSA) of een root die verloopt | een nieuwe versie van het pad | v1 en v2 naast elkaar tot een aangekondigde einddatum |
| Nieuwe root na een lek van de rootsleutel | een nieuwe build van elke afnemer | de dienst stopt meteen met de oude root, maar dat sluit het lek niet: een oude build accepteert vervalste documenten tot zijn root of datum "vertrouwen tot" verloopt, en weigert de echte |

Bij een lek van de rootsleutel kan een regel helpen die alleen nu, vóór de eerste afnemer buiten ons
beheer, nog goedkoop is: een **intrekking die blijft hangen**. De dienst levert na het lek nog één
document onder de oude root met een intrekkingsmarkering; een afnemer die dat ziet, weigert daarna
alles van die root. Dat helpt niet wie al wordt aangevallen, wel elke afnemer die de dienst eerder
bereikt dan de aanvaller. Dit is een voorstel, geen besluit.

#### Wisselen onder dezelfde root

Dit kan alleen onder een root, of een door de afnemer vastgelegd tussencertificaat, die uitsluitend
certificaten voor het stelseldocument uitgeeft. Onder een gedeelde root, zoals PKIoverheid, blijft de
uitgevende CA andere certificaten met dezelfde OIN uitgeven, ook op P-256; daar kan het pas als het
certificaat ook aan het doel is gebonden (zie "Bekende beperking" in het toepassingsprofiel). Staat
zo'n root op P-384, dan gaat een wissel van P-256 naar P-384 zo:

1. Afnemers accepteren `ES256` en `ES384`, elk alleen met de bijbehorende sleutel.
2. De stelselbeheerder geeft een ondertekencertificaat op P-384 uit en ondertekent daarmee. Een
   nieuw P-256-certificaat kan er niet meer bijkomen: daarvoor is de rootsleutel nodig.
3. Een afnemer die een document met de P-384-sleutel heeft gezien, accepteert geen P-256 meer.
   Een afnemer die nog niets nieuws zag, accepteert het oude certificaat tot het verloopt; de
   looptijd van het ondertekencertificaat bepaalt dat venster. Nieuwe builds leggen P-384 als
   minimum vast.

Voor productie is het eenvoudiger: begin op P-384, met P-384 als minimum. Dan is er geen overgang.

#### Wisselen naar een nieuwe root: een nieuwe versie

Bij een geplande nieuwe root moet elke afnemer die root vastleggen. Dat is een nieuwe build, en voor
afnemers buiten ons eigen beheer een brekende wijziging. Volgens de API Design Rules hoort daar een
nieuwe major versie bij, met een aangekondigde einddatum en een vaste overgangsperiode:

| Pad | Ondertekening | Root |
|---|---|---|
| `GET /api/v1/stelseldocument` | `ES256`, P-256 | de huidige |
| `GET /api/v2/stelseldocument` | `ES384` (of later ML-DSA) | een eigen, nieuwe root, die nooit certificaten voor v1 uitgeeft |

- **Een eigen API-beschrijving per versie,** met `servers` op `/api/v2` en een eigen
  `/api/v2/openapi.json`, zoals de ADR voor een major versie vraagt.
- **Dezelfde inhoud.** Beide paden leveren dezelfde payload met dezelfde `version` en `iat`; alleen
  de envelop verschilt.
- **Een afnemer kent één versie,** met de regels hierboven voor zijn eigen root. Hij valt bij een
  fout op v2 nooit terug op v1. Cache en de toestand uit de regels zijn per versie, en wat hij van
  v1 had, vervalt bij de overstap. Anders laat een vervalst v1-document met een `iat` in de
  toekomst een v2-afnemer echte documenten weigeren.
- **De sleutelset** (`/.well-known/jwks.json`) toont tijdens de overgang de sleutels van beide
  versies, elk met zijn eigen `alg`.
- **Aankondigen.** Elk v1-antwoord draagt `Deprecation` (RFC 9745) en `Sunset` (RFC 8594) met de
  einddatum; daarna antwoordt v1 met `410 Gone`. Dat is een signaal aan eerlijke afnemers, geen
  bescherming: wie de oude root breekt, levert een oude build zelf een vervalst v1-document. Een
  oude build is pas veilig als hij is bijgewerkt of als de oude root, of zijn datum "vertrouwen
  tot", verloopt. De looptijd van een root ligt vast zodra hij gemaakt is; kies hem dus bij het
  maken, of leg een eigen datum in de build vast (Volgorde, punt 2).

Stappen: v2 publiceren naast v1 (niemand merkt iets); afnemers bouwen een versie met de nieuwe root
die v2 leest; de einddatum aankondigen; v1 uitzetten. Tot die einddatum werken het oude en het
nieuwe algoritme allebei, elk voor zijn eigen afnemers.

Zolang de beheerconsole de enige afnemer is, kan de demo zonder tweede versie wisselen: keten,
spec en lezer gaan tegelijk om, want beide kanten zijn van ons. De vingerafdruk van de oude
demo-root, die in het toepassingsprofiel en de operator-handleiding staat, gaat daar dan als
ingetrokken met datum in, en de oude rootsleutel wordt vernietigd: wie hem heeft vastgelegd, blijft
anders tien jaar vervalsbaar (`maak-keten.sh` geeft de root 3650 dagen).

#### Wat we niet doen, en waarom

- **`alg` uit de header overnemen,** of een lijst algoritmen zonder koppeling aan het sleuteltype.
  Dan kiest de aanvaller, zoals hierboven met `ES384` op een P-256-sleutel.
- **Twee handtekeningen in één document** (JWS JSON-serialisatie, `application/jose+json`). Elke
  afnemer vertrouwt er toch maar één, en de regels voor de header en de compacte vorm veranderen
  voor iedereen. Het levert hetzelfde op als twee versies, met meer werk aan de kant van de afnemer.
- **Een nieuwe versie voor elke wissel.** Onder een sterke root die alleen voor het
  stelseldocument uitgeeft, volstaat een nieuw certificaat, mits de afnemers de regels hierboven
  volgen; een nieuwe versie is alleen nodig als de root wisselt.

#### Wat het in code vraagt

Niet in deze wijziging gebouwd.

- **Regels van de afnemer:** stap 1, 2 en 6 in het toepassingsprofiel en in `stelselregister-api.yaml`
  (algoritme uit de sleutel, minimale sterkte, nooit terug, geldigheid van de root); de lezer in de
  beheerconsole en `Afnemer.kt` in de tests volgen.
- **Ondertekenen:** `Ondertekensleutel` accepteert naast P-256 ook P-384, leidt `alg` af uit de
  curve, en weigert bij de start een keten met een zwakkere sleutel dan voor die versie geldt.
- **Alleen bij een nieuwe root:** een tweede API-beschrijving met eigen `GepubliceerdeSpecTest` en
  Bruno-requests, een tweede sleutel in de keystore, en in de beheerconsole een root en toestand per
  versie. De dienst publiceert nu één document: `quarkus.smallrye-openapi.additional-docs-directory`
  voegt alle bestanden in die map samen, en `fbs.openapi.spec` (voor `Allow` bij een `405`) is
  enkelvoudig. Per versie is dus een benoemd document nodig, en een keuze welke versie
  `/openapi.json` levert.

### Vragen aan de beheerders van FSC voor Burgers

Redactie: Team Mijn Betaaloverzicht van het CJIB; contact via
[digilab.overheid.nl/chat](https://digilab.overheid.nl/chat). Een openbare issuetracker staat niet in
de standaard. Opgesteld, nog niet uitgezet; waar ze te volgen zijn, komt bij
[MinBZK/MijnOverheidZakelijk#1756](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1756) te staan.

1. Komt ML-DSA in 3.1, en zo ja met welke parameterset en welk JOSE-`alg`?
2. 3.1 noemt "P-512 (ook bekend als secp512r1)". Die curve bestaat niet; is P-521 (`secp521r1`)
   bedoeld?
3. De variant OpenID4VCI eist `ES256` en een P-256-sleutel voor het bewijs van sleutelbezit
   (4.4.2, stap 22 en 29). Kan dat een lijst worden, zodat een app zonder beveiligde chip P-384 kan
   gebruiken?
4. Hoe ziet de standaard een algoritmewissel voor het stelseldocument en voor de sleutels van
   organisaties en App Managers? Volgt het algoritme uit het sleuteltype, en is er een afgesproken
   overgangsperiode?
5. Hoe weegt de standaard het NSA-advies van 1 december 2026, nu P-256 voor sleutels in de
   beveiligde chip van telefoons de enige optie is? Wat is het plan als P-256 vervalt? En klopt 3.1
   voor Android: volgens onze kennis, niet getoetst, kent alleen StrongBox uitsluitend P-256, en
   de TEE ook P-384.
6. Wordt hybride `ML-KEM-768+ECDH-ES` in 3.3 een MOET? De variant OpenID4VCI staat voor het
   credential nu alleen `ECDH-ES` toe (4.4.2.4.1), wat de hybride vorm daar uitsluit. Komt er een
   eis voor hybride sleuteluitwisseling in TLS (3.5)?
