# Rollen voor beheerders van de beheerportalen

Uitzoekwerk voor MinBZK/MijnOverheidZakelijk#1798: welke rollen de beheerportalen nodig hebben, wat
elke rol mag zien en doen, waar de rollen vandaan komen, en hoe dat aansluit op de autorisatie voor
de hele keten. Het bouwen zelf is een vervolgticket (hoofdstuk 5).

## Samenvatting

- **Drie rollen per portaal:** meekijker, beheerder en logboekinzage. Logboekinzage staat los van
  beheren, want alleen daar komen persoonsgegevens van ondernemers in beeld.
- **De rollen zijn een stelselafspraak, de toekenning niet.** Welke drie rollen er zijn en in welke
  claim ze staan, ligt voor het hele stelsel vast. Wie welke rol krijgt, beslist elke organisatie
  zelf, in haar eigen identity provider. Het portaal bouwt geen eigen gebruikersbeheer.
- **Het portaal is het handhavingspunt (PEP)** volgens AuthZEN NL GOV; het beleid hoort bij het
  beslispunt (PDP) van de keten-autorisatie. Tot die er is, volstaat een vaste regeltabel in het
  portaal met hetzelfde vraag-antwoordpatroon.
- **Nu niets bouwen.** Zolang de portalen demo-applicaties zijn die alleen toestand en meldingen
  tonen, volstaat de inlogmuur van het platform. Twee momenten vragen eerder iets: de eerste
  beheerhandeling (magazijnen in- en uitschrijven, #1485) en het opvragen van verwerkingen (#1494).
- **De rol is aan het portaal gebonden, en de dienst controleert zelf mee.** Een rol voor het ene
  portaal geldt niet in het andere. Bij een beheerhandeling en bij logboekinzage vertrouwt de dienst
  niet alleen op het portaal.

## 1. Welke rollen er nodig zijn

De rollen volgen uit de schermen die op de backlog staan. Er zijn drie soorten werk: toestand
bekijken, een beheerhandeling doen en verwerkingen van één ondernemer opzoeken. Die drie verschillen
in risico en krijgen elk een eigen rol.

| Rol | Omvat meekijken | Stelselportaal | Magazijnportaal | Waarom apart |
|---|---|---|---|---|
| **Meekijker** | ja | Toestand van de uitvraag, de aangesloten magazijnen en het stelseldocument, en de meldingen; de tijdreeksen via een doorlink naar het dashboard (#1479-#1483) | Toestand van het eigen magazijn: aansluitstatus, publicatie-wachtrij, meldingen en de werklijst van afwijkingen in het logboek (#1802-#1804); de tijdreeksen via een doorlink naar het dashboard (#1486-#1490) | Bijvoorbeeld een servicedesk of een leverancier die meedenkt bij een storing. Die mag zien, maar niets veranderen. |
| **Beheerder** | ja | Beheerhandelingen, zoals magazijnen in- en uitschrijven (#1485) | Nog geen handeling op de backlog. Kandidaat: een geval op de werklijst als afgehandeld markeren (#1804), als de refinement daartoe besluit | Een handeling verandert het stelsel en wordt vastgelegd met wie hem deed (#1799). |
| **Logboekinzage** | nee | Verwerkingen uit het logboek van de uitvraag, voor één ondernemer (#1494) | Hetzelfde, uit het logboek van het eigen magazijn | Hier staat het identificatienummer van een ondernemer. Alleen wie een inzageverzoek afhandelt, heeft dat nodig. |

Gevolgen voor de schermen:

- Elk scherm en elke knop hoort bij één rol. Een scherm met toestand en handelingen toont de knoppen
  alleen aan een beheerder.
- Logboekinzage omvat geen meekijken en geen beheerhandelingen, en een beheerder ziet geen
  verwerkingen. Wie meer nodig heeft, krijgt meer rollen.
- **Het spoor van beheerhandelingen** (#1799) bevat wie de handeling deed, en dat is een persoonsgegeven
  van de beheerder. Wie het spoor mag inzien en hoe lang het bewaard blijft, volgt #1799 en #1472. Dat
  vraagt geen vierde rol zolang het spoor bij de beheerders blijft: een beheerder ziet het spoor van
  het eigen portaal.
- Ook buiten logboekinzage kan een persoonsgegeven opduiken, zoals in de laatste fout van een
  aanmelding (#1803). Dat voorkomt het scherm door te filteren; de rol is daar geen vangnet voor.
- **Zolang er geen rollen zijn, ziet een meekijker wat elk rijksaccount mag zien.** De
  beheerportaal-API geeft tot dan alleen gegevens zonder vrije tekst uit een fout en zonder
  bericht-id's ([`beheerportaal-api.md`](beheerportaal-api.md), hoofdstuk 1, punt 4). Heeft een geval
  op de werklijst (#1804) voor het herstel een bericht-id nodig, dan wacht dat deel op deze rollen.

**Rollen gelden per organisatie.** In productie draait elke organisatie haar eigen magazijnportaal,
achter haar eigen inlog, en een rol in het portaal van organisatie A geeft niets in dat van
organisatie B, ook niet als de organisaties één identity provider delen (hoofdstuk 2). Op de
testomgeving kan dat niet: daar komen de portalen van de demomagazijnen in één project (`mpfm-w3h`),
en de inlogmuur van ZAD kent alleen een rol voor het hele project. Tot de rol uit het token komt,
scheidt daar niets de demoportalen van elkaar.

**Dashboards horen bij de rol meekijker.** Een portaal is schermen, dashboards en meldingen voor
één doelgroep (#1365). Grafana krijgt daarom een eigen client met dezelfde drie rolwaarden, en de
anonieme toegang van nu verdwijnt. Een rol in Grafana scheidt de organisaties alleen niet: de
variabele `magazijn` is vrij te kiezen, en een kijker kan zelf query's op de gedeelde Prometheus
doen. Scheiding per organisatie vraagt een eigen Grafana-organisatie en datasource per organisatie
met een proxy die het label afdwingt, of een eigen monitoring per organisatie. Wie de
beheergegevens van welke organisatie mag zien, beslist #1472; waar ze terechtkomen, #1473.

Wat er níet bij hoort: een "superbeheerder" die alle magazijnportalen ziet. Mag één partij de
beheergegevens van alle magazijnen zien? Dat beslist #1472. Laat #1472 dat toe, dan wordt het één
centrale installatie met een rol per organisatie, en geen extra rol bovenop deze drie.

## 2. Waar de rollen vandaan komen

### Nu: de inlogmuur van het platform

Op ZAD staat elk portaal achter de `authorization-wall`: een oauth2-proxy met de Keycloak van het
project. Volgens #1798 geeft die de dienst `X-Forwarded-Email` en `X-Forwarded-Preferred-Username`
mee, allebei met het e-mailadres, en geen rollen of groepen; dat is niet in deze repo nagelopen.
Die headers zijn niet ondertekend, en een portaal haalt er de identiteit van de beheerder dus niet
uit; dat kan alleen uit een ondertekend token dat het zelf controleert (`beheerportaal-api.md`,
hoofdstuk 1, punt 5). Of de muur zo'n token doorgeeft (`X-Forwarded-Access-Token`), is evenmin
nagelopen. Zo'n token heeft de projectbrede client van de muur als `aud`, en is dus niet aan het
portaal gebonden. De
enige keuze op het platform is `restrict-access.realm-role`. Die geldt voor het hele project, want
de Keycloak-configuratie kent alleen de laag `project` (zie `demo/environment/zad-demo/README.md`,
"Wie er binnenkomt is een projectbrede keuze"). Daarmee is "in of uit" per project te regelen, en
geen rol per scherm.

- **`fb-m6c` (het stelselportaal)** staat nu op `restrict-access.enabled=false`: iedereen met een
  rijksaccount komt binnen. Er staat geen ander component achter de muur, dus daar kan een rol.
- **`mpfm-w3h` (straks de magazijnportalen)** staat bewust open, voor de stakeholders van de demo. Een
  rol eisen sluit hen ook buiten, en geeft elke rolhouder elk magazijnportaal in het project. Een
  eigen project voor de magazijnportalen lost dat op; `beheerportaal-api.md` vraagt daarover een
  besluit.

### Straks: de identity provider van de organisatie

In productie loggen beheerders in bij de identity provider van hun eigen organisatie, en de
beheerders van de stelselbeheerder bij die van de stelselbeheerder. De rol staat dan als claim in het
token (OpenID Connect, NL GOV-profiel), met de drie vaste waarden uit hoofdstuk 1 als stelselafspraak,
bijvoorbeeld in een `roles`-claim. De organisatie beheert alleen wie welke rol heeft. Zo hoeft het
portaal geen eigen gebruikersbeheer te hebben, en verliest een medewerker die vertrekt de toegang op
één plek.

De rol is **aan het portaal gebonden**: een client-rol van het portaal, in een token met het portaal
als `aud`, en het portaal controleert `iss` en `aud` (OIDC NL GOV). Omdat de rolwaarden in elk
portaal hetzelfde zijn, scheidt anders alleen de issuer de organisaties, en veel rijksorganisaties
delen een identity provider. Een `beheerder` voor het portaal van magazijn A is zo geen beheerder van
dat van magazijn B. Dat vraagt een eigen client per portaal; de inlogmuur van ZAD biedt dat niet
(zie hierboven).

## 3. Aansluiten op de autorisatie voor de hele keten

Het C4-model kiest voor de berichtenketen het PEP/PDP-patroon van AuthZEN NL GOV (`workspace.dsl`,
`architectuur.autorisatie`): een PDP per organisatie of een gedeelde, met het beleid van de deelnemende
organisatie. De keten heeft nog geen oplossingsrichting gekozen (`docs/aansluiten-eigen-magazijn.md`).
De portalen sluiten daarop aan:

- **Het portaal is PEP.** Bij elk scherm en elke handeling stelt het een AuthZEN-vraag met de
  beheerder als subject (met de rol uit het token als eigenschap van dat subject), het scherm of de
  handeling als action en het magazijn of de dienst als resource.
- **Het beleid** zegt welke rol bij welke action hoort. Het minimumbeleid per soort portaal
  (stelselportaal, magazijnportaal) is een stelselafspraak, net als de rollen; een organisatie mag
  strenger zijn. Elke beslissing wordt vastgelegd volgens de Authorization Decision Log, door de PDP;
  tot die er is, door de regeltabel in het portaal. Dat overlapt met het spoor uit #1799.
- **De dienst achter het portaal controleert zelf mee, behalve bij toestand.** Het portaal roept de
  dienst aan via de beheerportaal-API ([`beheerportaal-api.md`](beheerportaal-api.md), #1800), met
  een eigen token per instantie van de dienst. Voor toestand volstaat dat de dienst het portaal aan
  dat token herkent. Voor een beheerhandeling en voor logboekinzage niet: de dienst voert die alleen
  uit als het verzoek de identiteit en de rol van de beheerder meedraagt in een vorm die de dienst zelf
  kan controleren (een token dat aan de dienst gebonden is, via token exchange of een eigen client
  per portaal), of stelt zelf de PEP-vraag.
  Anders is het portaal de enige handhaving, en kan alles met het token van het portaal handelen of
  verwerkingen opvragen. Bij een beheerhandeling is dat net zo gevoelig: wie een magazijn inschrijft
  of zijn adres wijzigt, bepaalt waarheen de uitvraag verzoeken met het identificatienummer van een
  ondernemer stuurt.

Tot de PDP er is, handhaaft het portaal de tabel uit hoofdstuk 1 als vaste regel in de code: rol uit
het token, scherm of handeling erbij. Dat is bewust een dunne laag met het vraag-antwoordpatroon van
AuthZEN. Wordt de PDP gekozen, dan vervangt één aanroep die laag.

## 4. Advies

| Wanneer | Advies |
|---|---|
| Nu, zolang de portalen demo-applicaties zijn | Niets bouwen. De inlogmuur van het platform volstaat. De portalen tonen alleen toestand en meldingen, zonder persoonsgegevens van ondernemers. |
| Vóór de eerste beheerhandeling (#1485) | Hoe het beheer voorlopig wordt afgeschermd, besluit #1484; het voorstel staat in [`magazijnregister-beheren.md`](magazijnregister-beheren.md), hoofdstuk 4. Advies daarvoor: minstens `restrict-access.realm-role` op `fb-m6c`, zodat niet elk rijksaccount magazijnen kan in- of uitschrijven. Dat is een tijdelijke maatregel voor "in of uit": wie de rol heeft, kan alles, ook wie alleen zou moeten meekijken. Harde voorwaarden uit `beheerportaal-api.md` (hoofdstuk 1, punten 4 en 5): de dienst legt vast wie de handeling deed (#1799), en haalt die identiteit uit een token dat aan de dienst gebonden is (token exchange, of een eigen client per portaal), niet uit de headers van de muur. De dienst neemt de handeling alleen aan van het portaal: de beheerportaal-API is niet publiek en vraagt een eigen token per instantie. Neem in #1484 ook het risico mee dat een in- of uitschrijving bepaalt waarheen de uitvraag verzoeken stuurt. |
| Vóór logboekinzage (#1494) | Advies aan de refinement van #1494: dat scherm pas bouwen als de rol logboekinzage uit een token komt, en de dienst die zelf controleert (hoofdstuk 3). De inlogmuur alleen is daar niet genoeg. Het issue spreekt van "een beheerder"; in deze indeling is dat wie de rol logboekinzage heeft. |
| Zodra de keten-autorisatie gekozen is | Het portaal als PEP met het beleid in de PDP (hoofdstuk 3). |

## 5. Vervolgticket voor de bouw

Voorstel. Aanmaken met `/nieuw-issue` en koppelen aan #1801 (Basis voor de beheerportalen, onder epic
#1365). Die groep hangt niet onder #238, dus `/nieuw-issue` biedt hem niet vanzelf aan.

> **Titel:** Beheerders zien en doen in een beheerportaal alleen wat bij hun rol hoort
>
> **Aanleiding:** In een beheerportaal ziet iedereen die door de inlogmuur komt alles. Voor
> toestand en meldingen is dat genoeg. Voor beheerhandelingen en voor het opvragen van verwerkingen
> uit het logboek niet: daar moet het portaal weten wie de gebruiker is en welke rol die heeft.
>
> **Wenselijk gedrag:** Elk portaal kent drie rollen: meekijker, beheerder en logboekinzage. Een
> gebruiker van het portaal ziet alleen de schermen en knoppen die bij de eigen rollen horen. De rol komt van de inlog
> van de eigen organisatie. Het portaal houdt geen eigen lijst van gebruikers bij.
>
> **Acceptatiecriteria:**
> - Een meekijker ziet de toestand, maar geen knop voor een beheerhandeling. Een rechtstreeks
>   verzoek om zo'n handeling wordt geweigerd.
> - Een beheerder kan beheerhandelingen doen en ziet geen verwerkingen uit het logboek. Zonder die rol
>   wordt een beheerhandeling geweigerd, ook als iemand de dienst rechtstreeks aanroept.
> - Alleen met de rol logboekinzage zijn verwerkingen op te vragen, ook als iemand de dienst
>   rechtstreeks aanroept. Elke opvraging komt in het verwerkingenlogboek van de dienst; wie het
>   deed, legt #1799 vast.
> - Een rol in het portaal van de ene organisatie geeft geen toegang tot het portaal van een andere,
>   en ook niet tot haar gegevens op het dashboard. Op de testomgeving van ZAD kan dat niet; daar
>   geldt dit criterium niet.
> - Zonder rol ziet een ingelogde gebruiker alleen dat er geen toegang is.
> - De rollen komen uit de inlog. Er is geen beheerscherm voor gebruikers in het portaal.
>
> **Afhankelijkheden:** na #1472; samen met #1799; vóór #1494. Bouwt op de beheerportaal-API
> (#1800). Verwant: de autorisatie voor de hele keten (AuthZEN), die de vaste regeltabel later
> vervangt; #1484 voor de afscherming tot dan.
>
> **Technische context:** de rol als claim in het OIDC-token, met drie vaste waarden als
> stelselafspraak, gebonden aan het portaal (client-rol, `aud`). Op ZAD geeft de oauth2-proxy nu
> alleen e-mail en gebruikersnaam door; uitzoeken of het token of de groepen mee kunnen
> (`X-Forwarded-Access-Token`, `X-Forwarded-Groups`). Dat token heeft de proxy als `aud`; doorsturen
> naar de dienst vraagt token exchange met de dienst als `aud`. Het portaal als AuthZEN-PEP met een
> vaste regeltabel tot de PDP er is; de dienst controleert zelf bij beheerhandelingen en
> logboekinzage (token met de dienst als `aud`, of een eigen PEP-vraag). Grafana: eigen client met
> dezelfde rollen; scheiding per organisatie hangt aan #1472 en #1473. Zie
> `docs/analyse-rollen-beheerportalen.md` en, voor het verkeer tussen portaal en dienst,
> `docs/beheerportaal-api.md`.
