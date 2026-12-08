# Use case eHerkenning en machtigingen: vorm en opbouw

**Status:** Uitgevoerd

Issue: MinBZK/MijnOverheidZakelijk#1790.

## Context

Het issue vraagt een uitwerking van één use case, zoals die zou moeten werken: iemand logt met
eHerkenning in op het portaal, namens een onderneming, en leest de berichten waarvoor hij of zij
gemachtigd is. Dat deel van het stelsel is niet gebouwd en wacht op een keuze voor inloggen en
machtigen over de hele keten. De uitwerking moet die keuze bespreekbaar maken met de Product Owner
en het team dat aan inloggen en machtigen werkt. Ze kiest niet zelf: elk open punt staat erin als
beslispunt, met de opties en de gevolgen per optie.

De opdracht bij dit issue was af te wegen welke vorm het beste werkt: een use case zoals in
PR #447 (een pagina op de architectuursite met een sequence diagram), of de vorm van de
Fieldlab-presentatie (een reeks platen).

## Afweging van de vorm

| | Use-case-pagina (PR #447) | Platen (Fieldlab-presentatie) |
|---|---|---|
| Waar het goed in is | Vastleggen hoe het stelsel werkt: één verloop, in volgorde, naast het model | Een keuze bespreken: één beeld van de keten, met per stap wat er nog open ligt |
| Eén verloop nodig | Ja. Een sequence diagram heeft vaste deelnemers en pijlen | Nee. De plaat toont de route; een beslispunt is een markering op de plaat |
| Open keuzes | Een lijst "Open vragen"; tot de keuze beschrijft de pagina het huidige gedrag | Elk beslispunt een eigen dia met de opties naast elkaar |
| Drie situaties | Drie diagrammen, of één met alternatieven in alternatieven | Dezelfde plaat drie keer, met alleen het verschil uitgelicht |
| Publiek | Lezer van de architectuursite | Een overleg: op het scherm, met toelichting voor de spreker |
| Borging | Guard houdt de deelnemers gelijk aan het model | Een eigen controle op de dia's; de tabel met namen in de README is handwerk |
| Onderhoud | Markdown en Mermaid, leesbare diff | HTML en SVG, plus een overgenomen presentatiemotor |

**Keuze: platen.** Drie redenen.

1. **Er is geen verloop om vast te leggen.** Wie beslist of een bericht getoond wordt (portaal,
   uitvraag of magazijn) bepaalt welke pijlen er lopen. Een sequence diagram moet daar één
   antwoord op geven, en dat mag deze uitwerking juist niet. De conventie van PR #447 voor open
   keuzes, het huidige gedrag beschrijven, helpt hier niet: het huidige gedrag is een header
   zonder inlog.
2. **De kern zijn de beslispunten, niet de stappen.** Zeven punten met elk twee of drie opties en
   hun gevolgen passen niet in de opbouw van een use-case-pagina.
3. **Het doel is een gesprek.** Het laatste acceptatiecriterium is een bespreking; een plaat op het
   scherm werkt daar beter dan een pagina tekst.

De use-case-pagina vervalt daarmee niet, hij komt later. Zijn de keuzes gemaakt, dan is er één
verloop en hoort dat als use case bij de andere op de architectuursite (#1522), met een sequence
diagram en onder de guard. De presentatie is dan klaar met haar werk.

## Waar de layout vandaan komt

De Fieldlab-presentatie staat als één gebouwd bestand in `MinBZK/moza-dienstverlener`
(`public/presentatie/index.html`). De layout zelf, `nldd-deck`, komt uit `MinBZK/moza-site`
(`assets/css/nldd-deck.css`, `assets/js/nldd-deck.js`, `layouts/documenten/presentaties/nldd-deck.html`)
en gebruikt het NLDD Designsysteem (`@nldd/design-system`). De Fieldlab-presentatie voegt daar een
eigen opmaak voor platen aan toe (`.plaat`, uitlichten per stap).

Overgenomen wordt:

- de motor uit moza-site, op een vaste commit, met dezelfde aanpassing als in de
  Fieldlab-presentatie: de imports vervallen omdat de NLDD-bundel alle componenten laadt;
- de opzet van een plaat uit de Fieldlab-presentatie (wit vlak, uitlichten per stap, stappen
  ernaast); `plaat.css` en `plaat.js` zijn hier geschreven;
- het exportscript van moza-site als basis voor het bouwen van één zelfstandig bestand.

Niet overgenomen: de MOZa-dia's (historie, klavertje vier, ringen) en alles wat bij de live demo
hoort.

## Ontwerpkeuzes

- **In deze repository, niet in moza-site.** De uitwerking leunt op het architectuurmodel en de
  ontwerpnotities hier, en wordt later een use case hier. moza-site is de publieke website; een
  bespreekstuk over een keuze die nog niet gemaakt is, hoort daar niet vanzelf. De keerzijde: de
  motor staat nu op twee plekken.
- **NLDD via npm, niet in git.** De bundel is 2,7 MB, twaalf keer het grootste bestand in de
  repository. `docs/presentaties/package.json` pint de versie met een lockfile, zoals
  `tools/adr-lint`. De versie is die van moza-site, waar de motor mee getest is.
- **De motor wel in git**, met `HERKOMST.md`, zoals `charts/fbs-dienst/charts/common`: het zijn
  twee kleine bestanden die niet als pakket bestaan.
- **Eén plaat, één keer getekend.** De plaat staat één keer in de pagina; een klein script zet hem
  in elke dia die erom vraagt en licht uit wat bij die dia hoort. Zo kunnen acht kopieën niet uit
  elkaar lopen.
- **Geen CI-stap.** `docs/` valt buiten de code-checks, zoals de ADR-linter. Het bouwscript faalt
  zelf op alles wat het niet kan inpakken, en heeft eigen tests die lokaal draaien.
- **Een eigen controle in plaats van een guard op het model.** Een dia die een stap, situatie of
  markering noemt die de plaat niet heeft, toont in de browser een vervaagde of lege plaat zonder
  foutmelding. `controle.mjs` vangt dat af, en eist bij elk beslispunt minstens twee opties met
  gevolgen. De namen op de plaat toetst het niet aan het model: die zijn algemeen gekozen en
  wijken daar bewust van af.
- **Geen Dependabot-regel.** De motor hangt aan de NLDD-versie; een bump vraagt een blik op het
  resultaat. De presentatie is een momentopname die vervalt zodra de keuzes gemaakt zijn.

## Structuur

```
docs/presentaties/
  README.md                       wat er staat, bekijken, bouwen, herkomst
  package.json, package-lock.json  @nldd/design-system, exact gepind
  controle.mjs                    controleert de dia's op fouten die in de browser stil blijven
  bouw.mjs                        één presentatie naar één zelfstandig HTML-bestand
  *.test.mjs                      tests van beide scripts (node --test)
  motor/
    HERKOMST.md                   bron, commit, aanpassingen, licentie
    nldd-deck.css, nldd-deck.js   uit moza-site
    plaat.css, plaat.js           platen: opmaak, plaatsen en uitlichten
  eherkenning-machtigingen/
    index.html                    de dia's
    presentatie.css               opmaak voor alleen deze presentatie
```

## Opbouw van de presentatie

1. Titel, met de status: ter bespreking, niets is besloten.
2. De use case in één zin, en een leeswijzer voor de platen.
3. Begrippen: wat eHerkenning bij het inloggen vaststelt.
4. De hele route op één plaat.
5. Vier dia's over de route, elk met de plaat waarop alleen die stap oplicht, de gedachtegang in één zin en de
   genummerde stappen: inloggen, de verklaring doorgeven, bepalen wat getoond wordt, een bericht
   openen.
6. Drie situaties op dezelfde plaat: de eigenaar of bestuurder, een medewerker met
   een machtiging voor een deel van de diensten, een intermediair met een ketenmachtiging.
7. Zeven beslispunten op de plaat, en daarna elk een dia met de opties (twee tot vier) en de gevolgen
   per optie:
   hoe de machtiging de magazijnen bereikt; wie beslist of een bericht getoond wordt; hoe een
   machtiging voor een dienst zich verhoudt tot een bericht; of een bericht voor de onderneming is
   of voor een persoon; het betrouwbaarheidsniveau; wat de gebruiker merkt van wat hij niet mag
   zien; wat er wordt vastgelegd.
8. Vijf open punten die aan een beslispunt hangen, elk met de opties: wat er in het bewijs staat,
   een machtiging die tijdens de sessie wordt ingetrokken, vestigingen, ketenmachtigingen toelaten,
   en berichten zonder dienst.
9. Wat buiten de use case valt.
10. Wat er nu gebouwd is, en het vervolg.
11. Bronnen.

Achtergrond (regelgeving, begrippen) en wat bewust niet op de plaat staat, staan per dia in de
toelichting voor de spreker.

De namen op de platen zijn algemeen: portaal, berichtenuitvraag, berichtenmagazijn. De README zet
ze naast de namen uit het architectuurmodel.

## Stappen

1. Motor overnemen, `package.json`, en het controle- en bouwscript met tests.
2. De plaat tekenen en het uitlichten bouwen.
3. De dia's schrijven; de feiten over eHerkenning en de regelgeving toetsen aan het
   afsprakenstelsel en de wet.
4. Bouwen, in een browser bekijken op elke dia, en op toegankelijkheid toetsen.

## Verificatie

- `npm test` in `docs/presentaties`: de tests van het controle- en het bouwscript.
- `npm run bouw`: de controle, en daarna één bestand zonder verwijzingen naar buiten.
- Elke dia bekeken in een headless browser, in leesmodus en op een smal scherm.
- Toegankelijkheid getoetst met axe op de gebouwde pagina.
- Elk acceptatiecriterium uit het issue nagelopen tegen de dia's.
