# Beheerconsole

Beheerschermen voor het berichtenstelsel, gebouwd met het NLDD-designsysteem
(`@nldd/design-system`). Achtergrond, keuzes en de weg naar samenvoegen met het NMC-portaal:
[`docs/plans/2026-11-27-beheerconsole.md`](../../docs/plans/2026-11-27-beheerconsole.md).

## Twee portalen uit één bron

Uit deze module komen twee beheerportalen. Welk portaal een build is, kiest de build-time-property
`beheerconsole.portaal`:

| `beheerconsole.portaal` | Portaal | Onderdelen | Image |
|---|---|---|---|
| `stelsel` (standaard) | Stelselportaal, bij de stelselbeheerder | stelsel, meldingen | `fbs-beheerconsole` |
| `magazijn` | Magazijnportaal, naast elk magazijn | wachtrij, aansluiting, meldingen | `fbs-magazijnportaal` |

```bash
# -DskipTests bij het magazijnportaal: de -D gaat ook naar de test-JVM, en de tests zonder eigen
# profiel zijn die van het stelselportaal.
./mvnw package -pl services/beheerconsole -am                                   # stelselportaal
./mvnw package -pl services/beheerconsole -am -DskipTests -Dbeheerconsole.portaal=magazijn  # magazijnportaal
./mvnw compile quarkus:dev -pl services/beheerconsole -am -Dbeheerconsole.portaal=magazijn
```

Wat niet bij het portaal hoort, heeft in de build geen bean, route of scherm: geen instelling bij het
draaien zet het aan. De backendklassen staan wel in de jar; de schermen niet in de bundel.

- **Backend:** de beans en resources van een onderdeel dragen `@IfBuildProperty` met hun portaal
  (zie `stelsel/`). Een portaal vraagt bij de start dus alleen de instellingen van zijn eigen
  onderdelen.
- **Schermen:** Quinoa geeft de keuze door als `BEHEERCONSOLE_PORTAAL`. `vite.config.ts` laat
  `@portaal` wijzen naar `src/portalen/<portaal>.tsx`, en alleen wat dat bestand importeert, komt in
  de bundel.
- **Spec:** één bron voor beide. Een tag, schema of response die maar bij één portaal hoort, draagt
  `x-beheerportaal: <portaal>`; `specificatie/Portaalspec` laat hem bij het bouwen weg uit het
  document van het andere portaal. Een tag neemt zijn operaties mee, en een pad dat leeg raakt ook; de markering mag ook op een pad of
  operatie staan, en nergens anders (`SpecmarkeringenTest`). Een onbekende waarde laat de build
  falen. Zet tekst die alleen over één
  onderdeel gaat in de beschrijving van zijn tag, niet in `info`.
- **Image:** de naam volgt uit het portaal (`beheerconsole.image.<portaal>`), zodat een build van
  het magazijnportaal nooit onder de naam van het stelselportaal gepusht wordt.

Op ZAD draait het stelselportaal als `beheerconsole` in `fb-m6c`, het magazijnportaal als
`magazijnportaala` en `magazijnportaalb` naast de demomagazijnen in `mpfm-w3h`
([`demo/environment/zad-demo/magazijnportaal.md`](../../demo/environment/zad-demo/magazijnportaal.md)).
De lokale demo-stack (`demo/up.sh`) draait dezelfde opstelling: het stelselportaal op 8093, met de
meldingen van de lokale Alertmanager, en het magazijnportaal naast beide magazijnen op 8190 en 8191,
alle drie met inloggen bij een eigen Keycloak op 8180
([`docs/demo-runbook.md`](../../docs/demo-runbook.md), §5c).

Een onderdeel toevoegen: schermen onder `src/main/webui/src/onderdelen/<naam>/`, het onderdeel in de
lijst van elk portaal dat het heeft (`src/portalen/`), en hoort het bij één portaal, dan
`@IfBuildProperty` op zijn beans en `x-beheerportaal` op zijn tag en eigen componenten.
`StelselportaalTest` en `MagazijnportaalTest` toetsen per portaal wat er wel en niet in zit.

## Inloggen en rollen

Het portaal logt zelf in bij de Keycloak-realm van zijn ZAD-project (`quarkus-oidc`,
authorization-code-flow) en leest de rollen uit het access token (`realm_access.roles`; in dev ook `groups`, waar de Dev Service
ze zet). PKCE en nonce staan aan, de cookies zijn `Secure`, en na uitloggen landt de gebruiker op
de open pagina `/uitgelogd.html`. Alles vraagt
een sessie, behalve health, de spec en `/.well-known`; een resource zonder `@RolesAllowed`,
`@Authenticated` of `@PermitAll` wordt geweigerd.

| Rol in de app | In Keycloak (stelselportaal) | In Keycloak (magazijnportaal) | Mag |
|---|---|---|---|
| `meekijker` | `stelsel-meekijker` | `magazijn-<OIN>-meekijker` | toestand bekijken |
| `beheerder` | `stelsel-beheerder` | `magazijn-<OIN>-beheerder` | beheerhandelingen, en het spoor daarvan; omvat meekijker |
| `logboekinzage` | `stelsel-logboekinzage` | `magazijn-<OIN>-logboekinzage` | verwerkingen uit het logboek, en in het magazijnportaal het spoor van beheerhandelingen; omvat niets anders |

`toegang/Rolvertaling` haalt het voorvoegsel van dit portaal eraf; een rol van een ander portaal of
magazijn valt weg. Het magazijnportaal krijgt zijn OIN via `MAGAZIJN_OIN` en start niet zonder.

Een nieuw scherm of endpoint noemt zijn rol op twee plekken:

- **Backend:** `@RolesAllowed(Rol.BEHEERDER)` op de resource. Zonder de rol volgt een 403 als
  problem+json (`urn:fbs:fout:geen-toegang`).
- **Schrijvend endpoint:** de sessie zit in een cookie met `SameSite=Lax`, en elke app onder
  `rijksapps.nl` telt daarvoor als dezelfde site. Geef het eerste endpoint dat iets verandert dus
  CSRF-bescherming mee (`quarkus-rest-csrf`, of een eigen header met een controle op `Origin`).
- **Schermen:** `rol` in de `Scherm` van het onderdeel; een lijst als een van meer rollen genoeg is. Zonder die rol staat het scherm niet in het
  menu en toont het "Geen toegang". `GET /api/v1/ik` geeft de app naam en rollen, en in het magazijnportaal de OIN.

Tests zetten gebruiker en rollen met
`@TestSecurity(user = …, roles = [Testrollen.STELSEL_BEHEERDER], augmentors = [Rolvertaling::class])`,
met de namen zoals Keycloak ze uitgeeft. `InloggenMetTokenTest` toetst met echte tokens tegen een
nagebootste Keycloak.

In `quarkus:dev` start Keycloak als Dev Service op poort 8180 (podman of Docker nodig), met `alice`
(alle rollen, wachtwoord `alice`) en `bob` (alleen meekijker). De Bruno-collectie haalt een token voor
alice op (`ik/0-inloggen.bru`). Inrichten op ZAD en gebruikersbeheer:
[`demo/environment/zad-demo/beheerconsole.md`](../../demo/environment/zad-demo/beheerconsole.md),
hoofdstuk 5, en [`magazijnportaal.md`](../../demo/environment/zad-demo/magazijnportaal.md). Niet naast de demo-stack: die bezet 8093 en 8180 al.

## Draaien

```bash
./mvnw compile quarkus:dev -pl services/beheerconsole -am   # http://localhost:8093
```

Quarkus start de Vite-devserver erachter (Quinoa); een wijziging in `src/main/webui` is direct
zichtbaar. Quinoa installeert zelf Node `24.22.2` in `.quinoa/`, dus een eigen Node is niet nodig.

Beide portalen lezen het stelseldocument bij een stelselregister en verifiëren het. Het stelselportaal
toont alle aangesloten magazijnen (`/stelsel`), het magazijnportaal alleen het eigen magazijn
(`/aansluiting`): of het erin staat, met welke naam en welk adres. Op datzelfde scherm staan de
instellingen van het magazijn die aandacht vragen, zoals een beveiliging die uit staat, en wanneer zijn
certificaten verlopen. Die laatste leest het portaal zelf, door TLS op te zetten en het aangeboden
certificaat te bekijken; het heeft er geen sleutel voor nodig en bouwt nooit een verbinding op.
De FSC-contracten staan er ook, gelezen bij de FSC-manager.

Onder `/aanleveren` levert een beheerder met de hand een bericht aan. Het portaal geeft het door aan de
beheerpoort van het magazijn, met hetzelfde adres en token als de wachtrij; het magazijn controleert de rol
en het bericht. Een verzoek dat iets verandert, neemt het portaal alleen aan van zijn eigen schermen
(`toegang/Herkomstcontrole`): met de header `X-Beheerportaal` en een `Origin` gelijk aan het eigen adres.

Onder `/afhankelijkheden` staat of de diensten die het magazijn aanroept het laatste kwartier bereikbaar
waren. Mislukten de laatste aanroepen, dan staat er een storing, ook als er eerder dat kwartier nog iets lukte, met
erbij of het waarschijnlijk aan die dienst ligt of aan de eigen koppeling. Dat is eerder dan de tegel op het dashboard
en de meldingen, die een kwartier zonder geslaagde aanroep afwachten. Het portaal leest dat in Prometheus,
met een filter op de eigen OIN; dat is geen afscherming tussen magazijnen.

Onder `/wissen` staat of het magazijn verwijderde berichten op tijd definitief wist, uit dezelfde Prometheus en
met dezelfde grenzen als de meldingen in `beheer/`.

Onder `/handelingen` staat wie iets veranderde in het magazijnportaal. Het portaal geeft daarvoor het access
token van de gebruiker door; het magazijn controleert dat zelf
([`docs/beheerportaal-api.md`](../../docs/beheerportaal-api.md), "Besluit: vastleggen wie wat deed").

Onder `/logboek` staan de gevallen waarin het logboek van het magazijn mogelijk niet klopt, gelezen op de beheerpoort
van het magazijn. Met de rol beheerder is een geval als afgehandeld te markeren; dat komt in het spoor hierboven.

| Variabele | Standaard in dev | Betekenis |
|---|---|---|
| `STELSELREGISTER_URL` | `http://localhost:8094` | Het stelselregister; buiten dev en test alleen `https://`. Leeg buiten dev: het stelselportaal start niet; het magazijnportaal wel, het scherm zegt dat de instellingen niet kloppen en de start logt `STELSELREGISTER_NIET_INGERICHT`. Met een adres gelden de regels hieronder in beide portalen |
| `STELSELDOCUMENT_ROOT_PEM` | leeg | De root van de stelselbeheerder (PEM). In dev leeg toegestaan (`NIET_GETOETST`); daarbuiten weigert de start zonder root |
| `FBS_BEHEERCONSOLE_UNSAFE_ZONDER_ROOT` | `false` | Start buiten dev en test BEWUST zonder root; logt bij elke start `STELSELDOCUMENT_NIET_GETOETST` voor alert-routing |
| `STELSELDOCUMENT_UITGEVER_OIN` | `00000000000000001000` | De OIN van de stelselbeheerder; buiten dev verplicht zodra er een adres is |
| `STELSELDOCUMENT_OMGEVING` | `lokaal` | De omgeving waarvoor de console het document accepteert; buiten dev verplicht zodra er een adres is |

De wachtrij (`/wachtrij`, alleen in het magazijnportaal) leest de publicatie-wachtrij bij het eigen
magazijn, op de [beheerportaal-API](../../docs/beheerportaal-api.md) van zijn beheerpoort. Het scherm
toont wat er wacht en wat definitief mislukt is, zonder gegevens van ontvangers, en ververst elke
halve minuut, tot de gebruiker dat pauzeert. Een beheerder kan er de definitief mislukte aanmeldingen
voor een bestemming opnieuw aanbieden; het magazijn controleert die rol zelf en legt vast wie het deed:

| Variabele | Standaard in dev | Betekenis |
|---|---|---|
| `MAGAZIJN_FSC_MANAGER_URL` | leeg | De interne API van de FSC-manager van het magazijn (`https`), voor de FSC-contracten. Vraagt een clientcertificaat; welke instellingen en welk risico daarbij horen, staat in de [operator-handleiding](../../docs/operator-handleiding.md). Leeg: het scherm zegt dat de contracten hier niet te zien zijn |
| `MAGAZIJN_CERTIFICATEN` | leeg | Adressen waarvan het magazijnportaal het certificaat leest, naast het adres in het stelseldocument: `<naam>=<host>:<poort>`, met komma's ertussen. Een regel die niet klopt, houdt de start tegen |
| `BEHEERPORTAAL_PROMETHEUS_URL` | leeg | Prometheus met de meetgegevens van het eigen magazijn, waar het magazijnportaal leest of andere diensten bereikbaar zijn en of het wissen loopt. Leeg: de schermen *Afhankelijkheden* en *Controle op wissen* zeggen dat het niet is ingericht. Een adres dat geen volledige URL is of een wachtwoord bevat, houdt de start tegen, net als een client die het certificaat niet controleert. Zonder TLS logt elke start buiten dev en test `PROMETHEUS_ONVERSLEUTELD` |
| `BEHEERPORTAAL_GRAFANA_URL` | leeg | Grafana met de dashboards uit `beheer/`; de schermen *Afhankelijkheden* en *Controle op wissen* linken ernaar. Het is een adres voor de browser van de beheerder. Leeg: geen link. Een adres dat geen volledige URL is, houdt de start tegen, net als een adres met een wachtwoord erin |
| `FBS_MEETGEGEVENS_OMGEVING` | `lokaal` | De omgeving waarvan *Afhankelijkheden* en *Controle op wissen* de meetgegevens vragen; gelijk aan die van het magazijn. Zonder waarde geldt `DEPLOYMENT_NAME`, en anders `onbekend` |
| `MAGAZIJN_BEHEERPOORT_URL` | `http://localhost:28090` | De beheerpoort van het eigen magazijn. Leeg buiten dev: het portaal start, het scherm zegt dat de instellingen niet kloppen en de start logt `WACHTRIJ_NIET_INGERICHT` |
| `BEHEERPORTAAL_TOKEN` | leeg | Hetzelfde token als bij het magazijn. Buiten dev en test verplicht zodra er een adres is |
| `FBS_BEHEERPOORT_TLS` | leeg | `podnetwerk` staat buiten dev en test een `http://`-adres toe; elke start logt dan `BEHEERPOORT_ONVERSLEUTELD`. Ook met de hand aangeleverde berichten gaan dan zonder TLS |

Geeft het magazijn geen lijst, dan antwoordt de API met een 502: `keten-fout` bij een storing,
`configuratie-mismatch` als het adres ontbreekt of het magazijn het token weigert.

De meldingen (`/meldingen`) komen van Alertmanager, met `POST /q/meldingen` op de beheerpoort (28093, zijn
webhook-formaat) en het bearer-token uit `MELDINGEN_TOKEN`. In dev en test mag het zonder token;
daarbuiten weigert de console dan elke melding en logt de start `MELDINGEN_ZONDER_TOKEN`. De console
bewaart ze in het geheugen, dus één replica. Na een herstart stuurt Alertmanager de lopende meldingen
pas bij zijn volgende herhaling opnieuw (op ZAD elke 5 minuten); tot dan toont het scherm geen "er
lopen geen meldingen". `MELDINGEN_HERHAALINTERVAL` (standaard 6 minuten) is die herhaling plus marge;
let op dat Alertmanager pas op tijd herhaalt als `repeat_interval` kleiner is dan `group_interval`. Een
opgeloste melding blijft een dag staan. Lokaal proberen kan met de Bruno-collectie
(`bruno/beheerconsole/meldingen/`); op ZAD stuurt de Alertmanager uit
[`demo/environment/zad-beheer/`](../../demo/environment/zad-beheer/README.md), in de demo-stack die uit
`demo/beheer/`.

Een stelselregister in `quarkus:dev` ondertekent met een wegwerpketen die bij elke start verandert.
Die root is niet vooraf vast te leggen: laat `STELSELDOCUMENT_ROOT_PEM` dan leeg (`NIET_GETOETST`),
of start het stelselregister met een eigen keystore (`docs/operator-handleiding-stelselregister.md`).

## Opbouw

| Pad | Wat |
|---|---|
| `src/main/webui/src/shell/` | Opmaak die elk beheerportaal deelt: navigatiebalk, pagina, voet. Geen FBS-begrippen. |
| `src/main/webui/src/onderdelen/<naam>/` | De schermen van één onderdeel; `onderdeel.tsx` exporteert ze. |
| `src/main/webui/src/portalen/` | Per portaal de titel en de onderdelen. |
| `src/main/webui/src/main.tsx` | Start het portaal waarvoor de build is gemaakt (`@portaal`). |
| `src/main/kotlin/` | De backend: security-headers en de API van de schermen, per onderdeel een package (`stelsel/`, `aansluiting/`, `wachtrij/`, `meldingen/`). |

Het magazijnportaal zet in de kop en in de titel van het tabblad van welke organisatie het is: de naam uit het
stelseldocument, of de OIN als de app die naam niet kan ophalen of het document niet klopt.

De startpagina toont per scherm de actuele stand. Een scherm doet mee met `stand` in zijn `Scherm`; die haalt zijn
gegevens op en geeft een `Oordeel` terug, uit dezelfde functie (`onderdelen/<naam>/oordeel.ts`) als de balk op het
scherm zelf, zodat de twee elkaar niet tegenspreken. De startpagina ververst elke halve minuut. Met
`hoogstensElkeMinuten` haalt ze een stand minder vaak op: dat geldt voor de aansluiting, waarvoor het portaal
certificaten leest en de FSC-manager bevraagt.

## Tests van de schermen

De schermen hebben eigen tests (`*.test.tsx` naast het bestand, met Vitest), met de echte componenten van
het designsysteem en een nagebootste API. Ze draaien in elke Maven-build mee
(`quarkus.quinoa.run-tests`), ook met `-DskipTests`; faalt er een, dan faalt de build. Los, na een build of `npm ci`:

```bash
npm test --prefix services/beheerconsole/src/main/webui
```

De browser is nagebootst (jsdom) en kent geen opmaak: scrollen, kolombreedtes en kleuren meet je er niet
mee. Bekijk een nieuw scherm dus ook in een echte, recente browser.

Een scherm dat zichzelf ververst, gebruikt `useVerversen` en `Verversknop` uit `shell/verversen.tsx`:
de gebruiker moet het verversen kunnen pauzeren (WCAG 2.2.2).

## Afhankelijkheden

Alle npm-versies staan exact vast en `npm ci` installeert tegen de ingecheckte lockfile.
`@nldd/design-system` zit onder 1.0 en brengt vaak brekende minors uit; bump hem bewust en kijk de
schermen na. Dependabot stelt de bumps voor.

Een nieuw pakket toevoegen zonder versies van minder dan twee weken oud:

```bash
npm install --prefix services/beheerconsole/src/main/webui --save-exact --before=<datum van twee weken terug> <pakket>@<versie>
```

## Security-headers

De app krijgt een eigen CSP (`default-src 'self'`, niets inline); de API onder `/api` en
`/openapi.json` houden de strenge policy van de andere diensten. Gebruik in de app daarom geen
`style`-attributen of inline scripts: die blokkeert de browser.

Uitzondering: `quarkus:dev` staat inline script en style toe, want Vite zet daar een inline
preamble en laadt CSS als `<style>`. Een CSP-overtreding in eigen code zie je in dev dus niet;
controleer een nieuw scherm op de gebouwde app (`./mvnw package` en de jar starten).
