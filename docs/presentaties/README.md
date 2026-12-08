# Presentaties

Uitwerkingen in de vorm van een presentatie: een reeks platen met per stap de gedachtegang, de
genummerde stappen, de achtergrond en de keuzes die nog open liggen. Bedoeld om een keuze te
bespreken met mensen die geen code lezen. Wat het stelsel doet zodra een keuze gemaakt is, hoort
bij de use cases op de architectuursite (`docs/architecture/workspace-docs/`).

| Map | Wat |
|---|---|
| `eherkenning-machtigingen/` | Use case: met eHerkenning inloggen op het portaal en de berichten lezen waarvoor je gemachtigd bent. Drie situaties, zeven beslispunten (MinBZK/MijnOverheidZakelijk#1790) |

Waarom deze vorm en niet een use-case-pagina, staat in
[`docs/plans/2026-12-08-use-case-eherkenning-machtigingen.md`](../plans/2026-12-08-use-case-eherkenning-machtigingen.md).

## Bekijken

Nodig: Node.js 22 of hoger.

```bash
npm ci --ignore-scripts --prefix docs/presentaties
npm run bouw --prefix docs/presentaties
```

Dat levert `docs/presentaties/_uit/eherkenning-machtigingen.html`: één bestand met alles erin, dat
je in een browser opent, deelt of offline toont. De map `_uit/` staat niet in Git.

Na `npm ci` kun je ook `eherkenning-machtigingen/index.html` rechtstreeks in een browser openen;
handig tijdens het schrijven, want dan is bouwen niet nodig. Sommige browsers laden vanaf de
schijf geen lettertype uit een andere map; de tekst staat dan in een standaardletter.

| Toets | Wat |
|---|---|
| pijltjes, spatie | Bladeren |
| `Alt` + `P` | Presentatiemodus: alleen de dia |
| `Alt` + `S` | Sprekersweergave: de dia, de volgende dia en de toelichting |
| `Alt` + `F` | Volledig scherm |

Op een Mac is `Alt` de `Option`-toets. De knoppen rechtsonder doen hetzelfde.

**De toelichting hoort erbij.** In de toelichting bij elke plaat staan de achtergrond (regelgeving,
begrippen) en wat bewust niet op de plaat staat. Op een breed scherm zie je die in de
sprekersweergave; op een smal scherm, bij sterk inzoomen en zonder JavaScript staat ze onder elke
dia.

Het gebouwde bestand bevat het lettertype RijksSans, dat alleen voor publicaties van de
Rijksoverheid bestemd is. Zie [`motor/HERKOMST.md`](motor/HERKOMST.md).

## Opbouw

```
docs/presentaties/
  package.json, package-lock.json   het NLDD Designsysteem, op een vaste versie
  controle.mjs                      controleert de dia's op fouten die in de browser stil blijven
  bouw.mjs                          zet een presentatie om naar één zelfstandig HTML-bestand
  *.test.mjs                        tests van beide scripts
  motor/                            de layout (uit moza-site, met aanvulling.css) en de platen
                                    (plaat.css, plaat.js, hier geschreven); zie HERKOMST.md
  eherkenning-machtigingen/
    index.html                      de dia's, met de plaat
    presentatie.css                 opmaak voor alleen deze presentatie
```

```bash
npm test --prefix docs/presentaties          # de tests van controle.mjs en bouw.mjs
npm run controle --prefix docs/presentaties  # alleen de controle
```

Er is geen CI-stap: net als de ADR-linter draait dit op een ontwikkelmachine. `npm run bouw` draait
eerst de controle. Het bouwen faalt op elke verwijzing die niet mee kan in het bestand: een bestand
dat ontbreekt, of een adres buiten de pagina.

## Een plaat

Een plaat is één tekening (SVG) die in meer dia's terugkomt. Hij staat één keer in de pagina, in
een `<figure class="plaat" id="...">`. Een andere dia vraagt hem op met
`<figure class="plaat" data-plaat="<id>">`; `motor/plaat.js` zet de tekening erin.

| Attribuut op de `figure` | Effect |
|---|---|
| `data-focus="1 2"` | Alleen onderdelen met een van deze waarden in `data-stap` blijven in kleur; de rest wordt grijs |
| `data-situatie="eigenaar"` | Toont de onderdelen die deze situatie noemen in `data-situatie`; zonder dit attribuut de onderdelen met `algemeen` |
| `data-markering="B1 B2"` | Toont de markeringen met deze waarden; `alle` toont ze allemaal |
| `data-label="..."` | De tekst die een schermlezer bij de plaat voorleest |

Een waarde die de plaat niet kent, geeft in de browser geen foutmelding: de plaat wordt grijs, of er
vallen stil onderdelen weg. Daarom controleert `controle.mjs` elke waarde tegen de tekening. Een
plaat die helemaal ontbreekt, meldt `plaat.js` op de dia zelf.

## De namen op de platen

De platen gebruiken algemene namen. Zo heten ze in het architectuurmodel (`docs/architecture/workspace.dsl`):

| Op de plaat | In het model |
|---|---|
| Portaal | Interactielaag |
| Berichtenuitvraag | Berichten Uitvraag Systeem |
| Berichtenmagazijn | Berichtenmagazijn (BBO) of het eigen magazijn van een organisatie |
| Makelaar, inlogmiddel, machtigingenregister | eHerkenning, als één systeem |
| Logboek | Het Logboek Dataverwerkingen van de dienst |

Geen guard bewaakt deze tabel. Verandert een naam in het model, pas de tabel dan met de hand aan.

## Een presentatie toevoegen

1. Kopieer een bestaande map en pas `index.html` aan. Elke dia is een
   `<section class="slide" aria-roledescription="dia" aria-label="...">`. De klassen voor de opmaak
   staan in `motor/nldd-deck.css`, `motor/aanvulling.css` en `motor/plaat.css`.
2. Voeg de map toe aan de scripts in `package.json` en aan de tabel hierboven. `npm test` controleert
   elke map met een `index.html` vanzelf.
3. Bouw, bekijk elke dia in een browser, ook op een smal scherm, en loop de dia's na op
   toegankelijkheid: contrast, een `data-label` bij elke plaat, en een logische volgorde voor wie
   met het toetsenbord bladert.
