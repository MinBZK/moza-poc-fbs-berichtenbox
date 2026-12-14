---
paths:
  - "libraries/fbs-rechtstreeks/**"
  - "demo/app-manager/**"
  - "demo/berichten-app/**"
  - "demo/environment/app-manager/**"
  - "demo/environment/zad-demo/fsc-voor-burgers.md"
  - "**/rechtstreeks/**"
  - "docs/plans/*rechtstreeks*"
  - "docs/plans/*app-manager*"
  - "docs/plans/*browser-app*"
  - "docs/stelseldocument-toepassingsprofiel.md"
  - "docs/vergelijking-fbs-vorijk.md"
---

# App-route

Deze regels gelden alleen voor de app-route: de Berichten-app haalt berichten zelf bij elk magazijn
op, zonder portaal en zonder berichtenuitvraag. De sessiecache, `X-Sessie` en `SessieFilter` horen bij
de uitvraagroute en bestaan hier niet.

De route is een verkenning. Code en ontwerp staan in PR 410 (branch
`feature/1213-blauwe-knop-ontwerp`), met `docs/plans/2026-10-27-rechtstreeks-ophalen-design.md` als
leidraad. Staat dat bestand niet in je checkout, lees het dan met
`git show origin/feature/1213-blauwe-knop-ontwerp:docs/plans/2026-10-27-rechtstreeks-ophalen-design.md`.

- **Standaard:** *FSC voor Burgers*, de opvolger van *BK Connect* (de naam die oudere documenten gebruiken).
  Ondanks de naam is dit niet de FSC tussen organisaties: geen inway, outway, directory of grant-hash.
- **Ontvanger:** het magazijn leidt hem af uit het gecontroleerde credential van de App Manager.
  Accepteer op deze route nooit een `X-Ontvanger`: dan kiest de aanroeper zelf wiens berichten hij ziet.
- **Sessie:** heet in code en tekst *magazijnsessie*. Ze geldt voor één magazijn en gaat als
  `Authorization: Bearer` mee. Met de inlogsessie van het portaal heeft ze niets te maken.
- **Samenvoegen:** doet de app, ook als een magazijn niet antwoordt. Bouw daarvoor niets in het stelsel.
- **Geheimen:** het credential, de tokens en de sleutels staan nooit in een log of een URL die gelogd
  wordt. Voor de ontvanger in het credential gelden dezelfde logregels als voor `X-Ontvanger`.
- **Contract:** de ingang van het magazijn voor deze route heeft een eigen spec, los van
  `berichtenmagazijn-api.yaml`.
- **Afhankelijkheden:** code van deze route hangt niet af van `berichtenuitvraag` of
  `fbs-berichtensessiecache`, en andersom.
