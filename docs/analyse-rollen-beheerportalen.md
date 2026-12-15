# Rollen voor beheerders van de beheerportalen

Uitzoekwerk voor MinBZK/MijnOverheidZakelijk#1798: welke rollen de beheerportalen nodig hebben, wat
elke rol mag zien en doen, waar de rollen vandaan komen, en hoe dat aansluit op de autorisatie voor
de hele keten. Het bouwen zelf is een vervolgticket (hoofdstuk 5).

## Samenvatting

- **Drie rollen per portaal:** meekijken, beheren en logboekinzage. Logboekinzage staat los van
  beheren, want alleen daar komen persoonsgegevens in beeld.
- **De portalen bouwen geen eigen rolmodel.** De rol komt als claim van de identity provider van
  de organisatie die het portaal draait. De beslissing hoort bij het beslispunt (PDP) van de
  keten-autorisatie, met AuthZEN NL GOV. Het portaal is alleen het handhavingspunt (PEP).
- **Tot die keten-autorisatie er is, volstaat de inlogmuur van het platform.** Dat past bij de
  huidige rol van de portalen: demo-applicaties die laten zien hoe het stelsel werkt, zonder echte
  persoonsgegevens. Eén scherm valt daarbuiten: het opvragen van verwerkingen van één ondernemer
  (#1494). Dat scherm bouwen we pas als de rol logboekinzage er echt is.

## 1. Welke rollen er nodig zijn

De rollen volgen uit de schermen die op de backlog staan. Per portaal zijn er drie soorten werk:
toestand bekijken, een beheerhandeling doen en verwerkingen van één persoon of onderneming opzoeken.
Die drie verschillen in risico. Ze krijgen daarom elk een eigen rol, en de rollen stapelen niet
vanzelf.

| Rol | Stelselportaal | Magazijnportaal | Waarom apart |
|---|---|---|---|
| **Meekijker** | Toestand van de uitvraag, de aangesloten magazijnen, het stelseldocument en de meldingen (#1479-#1483) | Toestand van het eigen magazijn: aansluitstatus, publicatie-wachtrij en meldingen (#1486-#1490, #1802, #1803) | Bijvoorbeeld een servicedesk of een leverancier die meedenkt bij een storing. Die mag zien, maar niets veranderen. |
| **Beheerder** | Wat de meekijker mag, plus beheerhandelingen, zoals magazijnen in- en uitschrijven (#1485) | Wat de meekijker mag, plus beheerhandelingen op het eigen magazijn, zoals een publicatie opnieuw aanbieden | Een handeling verandert het stelsel. Hij wordt vastgelegd met wie hem deed (#1799). |
| **Logboekinzage** | Verwerkingen uit het logboek van de uitvraag, voor één ondernemer (#1494) en als werklijst van afwijkingen (#1804) | Hetzelfde, uit het logboek van het eigen magazijn | Hier staan persoonsgegevens: het identificatienummer van een ondernemer. Alleen wie een inzageverzoek of een afwijking afhandelt, heeft dat nodig. De beheerder heeft het niet nodig. |

Gevolgen voor de schermen:

- Elk scherm hoort bij precies één rol. Een scherm met zowel toestand als handelingen toont de
  knoppen alleen aan een beheerder.
- Logboekinzage geeft geen toegang tot beheerhandelingen, en een beheerder ziet geen verwerkingen.
  Wie allebei nodig heeft, krijgt beide rollen.
- Opvragen bij logboekinzage wordt altijd vastgelegd: wie vroeg wat op (#1494, #1799).
- Een rol geldt binnen één portaal. Een magazijnbeheerder van organisatie A heeft geen rol in het
  portaal van organisatie B. Dat volgt al uit de inrichting: elke organisatie draait haar eigen
  magazijnportaal, achter haar eigen inlog.

Wat er níet bij hoort: een "superbeheerder" die alle magazijnportalen ziet. Mag één partij de
beheergegevens van alle magazijnen zien? Dat beslist #1472. Laat #1472 dat toe, dan wordt het één
centrale installatie met een rol per organisatie, en geen extra rol bovenop deze drie.

## 2. Waar de rollen vandaan komen

### Nu: de inlogmuur van het platform

Op ZAD staat elk portaal achter de `authorization-wall`: een oauth2-proxy met de Keycloak van het
project. Die geeft de dienst `X-Forwarded-Email` en `X-Forwarded-Preferred-Username` mee, allebei
met het e-mailadres. Rollen of groepen geeft hij niet door. De enige keuze is
`restrict-access.realm-role`. Die geldt voor het hele project, want de Keycloak-configuratie kent
alleen de laag `project` (zie `demo/environment/zad-demo/README.md`, "Wie er binnenkomt is een
projectbrede keuze"). Daarmee is "in of uit" per project te regelen, en geen rol per scherm.

Dat is genoeg voor wat er nu staat: alleen toestand, en meldingen zonder persoonsgegevens. Het
magazijnportaal komt in `mpfm-w3h`, naast het demo-paneel. Dat project staat bewust open voor iedereen
met een rijksaccount. Een rol eisen sluit daar dus ook de stakeholders van de demo buiten.

### Straks: de identity provider van de organisatie

In productie draait elke organisatie haar eigen magazijnportaal. De beheerders loggen in bij de
identity provider van hun eigen organisatie, en de stelselbeheerder bij de zijne. De rol is dan
een claim in het token van die identity provider (OpenID Connect, NL GOV-profiel), zoals een groep
of een app-rol. Het portaal leest hem uit het token. De naam van de rol en de koppeling aan
mensen beheert de organisatie zelf, net als bij haar andere applicaties.

Zo hoeft het portaal geen eigen gebruikersbeheer te hebben. Een medewerker die vertrekt, verliest
de toegang op één plek.

## 3. Aansluiten op de autorisatie voor de hele keten

Het C4-model kiest voor de berichtenketen het PEP/PDP-patroon van AuthZEN NL GOV (`workspace.dsl`,
`architectuur.autorisatie`). De keten heeft nog geen oplossingsrichting gekozen
(`docs/aansluiten-eigen-magazijn.md`), en het magazijn heeft nog een eigen centrale check
(`BerichtAutorisatie`, die later een PEP wordt). De portalen sluiten daarop aan:

- **Het portaal is PEP.** Bij elk scherm en elke handeling stuurt het een AuthZEN-vraag met de
  beheerder als subject, het scherm of de handeling als action en het magazijn of de dienst als
  resource. Het antwoord bepaalt of de handeling doorgaat.
- **De beslissing ligt bij de PDP**, met de rol uit het token als gegeven (PIP). Het beleid zegt welke
  rol bij welke action hoort. Dat beleid is één plek, en niet een tabel per portaal.
- **De dienst achter het portaal** vertrouwt het portaal via het eigen token van de beheerportaal-API
  (#1800). Het portaal geeft de identiteit van de beheerder mee, zodat de dienst die kan vastleggen.
  Een aparte autorisatie per dienst komt er niet bij.

Tot de PDP er is, kan het portaal dezelfde tabel uit hoofdstuk 1 als vaste regel in de code
handhaven: rol uit het token, scherm of handeling erbij. Dat is bewust een dunne laag, met precies
het vraag-antwoordpatroon van AuthZEN. Wordt de PDP gekozen, dan vervangt één aanroep die laag.

## 4. Wat nu te doen

| Wanneer | Wat |
|---|---|
| Nu, zolang de portalen demo-applicaties zijn | Niets bouwen. De inlogmuur van het platform volstaat. De portalen tonen alleen toestand en meldingen zonder persoonsgegevens. |
| Vóór de eerste beheerhandeling (#1485 of een handeling in #1803) | Het portaal leest de identiteit van de beheerder en geeft die mee aan de dienst (#1799). Een rol is dan nog niet nodig: iedereen achter de muur is beheerder. |
| Vóór logboekinzage (#1494) | De rol logboekinzage moet er echt zijn, uit een token. De inlogmuur alleen is daar niet genoeg. Zonder die rol bouwen we dat scherm niet. |
| Zodra de keten-autorisatie gekozen is | Het portaal als PEP (hoofdstuk 3), met het beleid in de PDP. |

## 5. Vervolgticket voor de bouw

Voorstel. Aanmaken met `/nieuw-issue` onder de groep van de beheerportalen (#1801).

> **Titel:** Beheerders zien en doen in een beheerportaal alleen wat bij hun rol hoort
>
> **Aanleiding:** In een beheerportaal ziet iedereen die door de inlogmuur komt alles. Voor
> toestand en meldingen is dat genoeg. Voor beheerhandelingen en voor het opvragen van verwerkingen
> uit het logboek niet: daar moet het portaal weten wie de beheerder is en welke rol die heeft.
>
> **Wenselijk gedrag:** Elk portaal kent drie rollen: meekijker, beheerder en logboekinzage. Een
> beheerder ziet alleen de schermen en knoppen die bij de eigen rollen horen. De rol komt van de inlog
> van de eigen organisatie. Het portaal houdt geen eigen lijst van gebruikers bij.
>
> **Acceptatiecriteria:**
> - Een meekijker ziet de toestand, maar geen knop voor een beheerhandeling. Een rechtstreeks
>   verzoek om zo'n handeling wordt geweigerd.
> - Een beheerder kan beheerhandelingen doen en ziet geen verwerkingen uit het logboek.
> - Alleen met de rol logboekinzage zijn verwerkingen op te vragen, en elk opvragen wordt vastgelegd
>   met wie het deed.
> - Zonder rol ziet een ingelogde gebruiker alleen dat er geen toegang is.
> - De rollen komen uit de inlog. Er is geen beheerscherm voor gebruikers in het portaal.
>
> **Afhankelijkheden:** keten-autorisatie (AuthZEN); #1472; vóór #1494.
>
> **Technische context:** rol als claim in het OIDC-token, via de inlogmuur aan het portaal. Op ZAD
> geeft de oauth2-proxy nu alleen e-mail en gebruikersnaam door; uitzoeken of het token of de groepen
> mee kunnen (`X-Forwarded-Access-Token`, `X-Forwarded-Groups`). Het portaal als AuthZEN-PEP met een
> vaste regeltabel tot de PDP er is (zie `docs/analyse-rollen-beheerportalen.md`).
