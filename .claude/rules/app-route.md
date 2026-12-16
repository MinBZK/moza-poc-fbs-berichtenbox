---
paths:
  - "libraries/fbs-rechtstreeks/**"
  - "demo/app-manager/**"
  - "demo/berichten-app/**"
  - "demo/environment/app-manager/**"
  - "demo/environment/zad-demo/fsc-voor-burgers.md"
  - "**/rechtstreeks/**"
  - "bruno/berichtenmagazijn/lib/**"
  - "services/stelselregister/**"
  - "docs/operator-handleiding-stelselregister.md"
  - "docs/stelseldocument-toepassingsprofiel.md"
  - "docs/vergelijking-fbs-vorijk.md"
  - "docs/plans/*rechtstreeks*"
  - "docs/plans/*app-manager*"
  - "docs/plans/*browser-app*"
  - "docs/plans/*verlopen-sessie-in-de-log*"
---

# App-route

Deze regels gelden alleen voor de app-route: de Berichten-app haalt berichten zelf bij elk magazijn
op, zonder portaal en zonder berichtenuitvraag. De sessiecache, `X-Sessie` en `SessieFilter` horen bij
de uitvraagroute en bestaan hier niet.

De route is een verkenning. Leidraad is `docs/plans/2026-10-27-rechtstreeks-ophalen-design.md`.
Ontbreekt dat bestand in je checkout, dan is PR 410 daar nog niet in verwerkt. Lees het ontwerp en de
code dan van de branch van die PR: `gh pr view 410 --json headRefName`, daarna
`git show "origin/<branch>:<pad>"`.

- **Standaard:** *FSC voor Burgers*, de opvolger van *BK Connect* (de naam die oudere documenten gebruiken).
  Ondanks de naam is dit niet de FSC tussen organisaties: geen inway, outway, directory of grant-hash.
- **Twee ingangen in één magazijn:** de eerste ingang is `/berichten` met `X-Ontvanger`, de tweede is
  `/rechtstreeks/`, voor deze route. In het magazijn en de simulator hoort alleen een pad of package
  `rechtstreeks` bij de app-route; de rest is de eerste ingang.
- **Alleen de tweede ingang staat publiek.** De eerste ingang van het echte magazijn is alleen via de
  FSC-inway bereikbaar. Op die ingang kiest de aanroeper de ontvanger, dus publiek gezet geeft hij
  iedereen andermans berichten, hoe goed de tweede ingang ook controleert. Alleen de simulator zet
  beide op één publiek adres, met verzonnen gegevens.
- **Ontvanger:** het magazijn leidt hem af uit het gecontroleerde credential van de App Manager.
  Een overtreding is een spec van deze route die `X-Ontvanger` of `X-Sessie` als parameter of
  security-schema opneemt, of code die de ontvanger uit een header haalt. Geen overtreding: de header
  noemen in een beschrijving, hem meesturen in een test die bewijst dat hij genegeerd wordt, of de
  eerste ingang aanroepen om te vergelijken.
- **Sessie bij een magazijn:** heet in tekst en nieuwe code *magazijnsessie*. Ze geldt voor één
  magazijn en gaat als `Authorization: Bearer` mee. Met de inlogsessie van het portaal heeft ze niets
  te maken.
- **Sessie bij de App Manager:** een andere, alleen voor het activeren: 10 minuten geldig, en het token
  gaat volgens de standaard zonder `Bearer` in `Authorization`. Maak die twee niet gelijk.
- **Samenvoegen:** doet de app, ook als een magazijn niet antwoordt. Bouw daarvoor niets in het stelsel.
- **Geheimen:** het credential, de tokens en de sleutels staan nooit in een log of in een URL die
  gelogd wordt. Bij het activeren zijn twee vormen bewust toegestaan: het `session_token` in de query
  van `/register_app`, dat één keer werkt en direct wordt omgewisseld voor een cookie, en het
  versleutelde `registration_token` in het fragment, dat de server nooit ziet. Voor de ontvanger in het
  credential gelden dezelfde logregels als voor `X-Ontvanger`.
- **Contract:** een eigen bestand, `openapi/rechtstreeks/rechtstreeks-ophalen-api.yaml` van het
  magazijn. Het verwijst naar `berichtenmagazijn-api.yaml` voor het bericht, de berichtenlijst, de
  paginering en `Problem`. Een wijziging van die onderdelen raakt dus beide routes. De berichten die de
  standaard vastlegt, hebben Engelse veldnamen in snake_case; al het andere is camelCase.
- **Afhankelijkheden:** code van deze route hangt niet af van `berichtenuitvraag` of
  `fbs-berichtensessiecache`, en andersom.
