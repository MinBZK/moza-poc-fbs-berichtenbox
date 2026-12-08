# Herkomst van de presentatiemotor

De layout van de presentaties in de map hierboven is `nldd-deck`, de layout waarmee MijnOverheid Zakelijk
presentaties maakt. Hij is niet hier ontworpen. Deze pagina legt vast wat waar vandaan komt, zodat
een volgende versie te vergelijken en over te nemen is.

## Overgenomen uit moza-site

Bron: [MinBZK/moza-site](https://github.com/MinBZK/moza-site), commit
`cbc62d6d2b98bc1babb6c6e554acb21f691a10fa` (4 december 2026). Licentie: EUPL-1.2, dezelfde als
deze repository.

| Bestand hier | Bestand in moza-site | SHA-256 van de bron | Aanpassing |
|---|---|---|---|
| `nldd-deck.css` | `assets/css/nldd-deck.css` | `129611da24136f0897261a9a9934e1cc5b8e7e34b09941edade8506e7263c6ed` | Geen. Alleen een kopregel met de bron |
| `nldd-deck.js` | `assets/js/nldd-deck.js` | `e665521e14b68b648283ab32affbaa035295cf143f678bff592298e9f99060d6` | De drie `import`-regels voor NLDD-componenten zijn weg, met de regel commentaar erboven. Plus een kopregel met de bron |

De imports vervallen omdat een pagina hier geen bundelstap heeft: `nldd.min.js` uit het
NLDD-pakket laadt alle componenten. De Fieldlab-presentatie doet hetzelfde.

Niet overgenomen: `nldd-deck-moza.css` (de dia's over MOZa zelf: historie, klavertje vier, ringen),
de Hugo-layout en de export naar PDF en OpenDocument. De schil om de dia's (`<main class="deck">`,
de voetregel met de knoppen) staat in `index.html` van elke presentatie en volgt
`layouts/documenten/presentaties/nldd-deck.html`, zonder sluitknop en zonder downloadknop: los van
de site hebben die geen doel.

`bouw.mjs`, één map hoger, is geschreven naar `scripts/presentatie-export.js` uit dezelfde commit.

## Overgenomen uit de Fieldlab-presentatie

Bron: [MinBZK/moza-dienstverlener](https://github.com/MinBZK/moza-dienstverlener), commit
`34ce650122be169de55ac09ed751aac3efe08df1`, `public/presentatie/index.html`. Licentie: EUPL-1.2.

Van daar komt de opzet van een plaat: een tekening op een wit vlak, met per dia alleen in kleur wat
daar aan de orde is, en de stappen ernaast. `plaat.css` en `plaat.js` zijn hier geschreven. Het
verschil: in de Fieldlab-presentatie staat de tekening in elke dia opnieuw en noemt de opmaak elke
stap apart; hier staat de tekening één keer en zet `plaat.js` hem in elke dia die erom vraagt.

## Hier geschreven: aanvulling.css

`aanvulling.css` zet de toelichting onder de dia op een smal scherm, bij sterk inzoomen en zonder
JavaScript (de motor verbergt daar de knop voor de sprekersweergave), verbergt dan de platen die
JavaScript nodig hebben, en maakt de focusring op een smal scherm niet dunner dan 2 pixels. Dat
hoort eigenlijk in `nldd-deck.css` van moza-site; neem het daar op en haal het hier weg zodra de
motor het zelf doet.

## Het NLDD Designsysteem

`@nldd/design-system`, versie 0.24.0, via npm (`../package.json`, met lockfile). Dat is de versie
waarmee moza-site de motor op de genoemde commit gebruikt. Licentie van de broncode: EUPL-1.2.

Het lettertype RijksSans in dat pakket valt daar niet onder: het is uitsluitend bestemd voor
publicaties van de Rijksoverheid (`NOTICES.md` in het pakket). Het staat niet in deze repository,
maar het gebouwde bestand bevat het wel. Deel een gebouwde presentatie dus alleen als publicatie
van de Rijksoverheid.

## Bijwerken

1. Vergelijk de twee bestanden met de nieuwe versie in moza-site, en neem ze over met dezelfde
   aanpassing.
2. Zet in `../package.json` de NLDD-versie uit de `package-lock.json` van moza-site op die commit.
3. Werk de commit en de SHA-256-waarden hierboven bij.
4. Bouw elke presentatie en bekijk elke dia: de motor heeft geen eigen tests in deze repository.
