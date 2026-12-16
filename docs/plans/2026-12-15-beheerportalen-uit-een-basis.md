# Stelselportaal en magazijnportaal uit één basis

**Status:** Uitgevoerd (deel 1); deel 2 als draft-PR

Issue: MinBZK/MijnOverheidZakelijk#1797, onder #1801 (basis voor de beheerportalen).

## Context

De stelselbeheerder en elke organisatie met een magazijn krijgen een eigen beheerportaal. De
portalen delen opmaak, beveiliging en uitrol, maar een magazijnportaal mag geen schermen of functies
van stelselbeheer bevatten: niet verborgen achter een instelling, maar afwezig. De beheerconsole
(`services/beheerconsole`) is nu in feite het stelselportaal. Dit plan maakt er twee portalen uit
één bron van; het magazijnportaal heeft nog geen eigen schermen en start met de gedeelde schil en
meldingen. Het eerste magazijnscherm volgt in #1802.

## Snede

| PR | Wat | Basis |
|---|---|---|
| 1 | Twee portalen uit één module: backend, schermen, spec, image-naam, tests (criteria 1-3) | `main` |
| 2 | Uitrol op ZAD: het magazijnportaal naast elk demomagazijn (criterium 4) | PR 1 |

Deel 2 vraagt inrichting in Operations Manager (componenten, inlogmuur) die alleen met een
persoonlijk token met 2FA kan. Die PR zet de workflow en de inrichtingsinstructie klaar; mergen
kan pas na de inrichting.

## Ontwerpkeuzes

**Eén build-time-property, `beheerconsole.portaal` (`stelsel`, `magazijn`).** Alles wat per
portaal verschilt, leidt daarvan af. Bij het draaien leest niets hem: een image gebouwd met
`-Dbeheerconsole.portaal=magazijn` heeft in zijn `application.properties` nog `stelsel` staan, dus
een runtime-lezing zou liegen.

**Backend: `@IfBuildProperty` per bean en resource.** De stelsel-resource, de lezer van het
stelseldocument en de startcontrole van het stelselregister bestaan alleen in het stelselportaal.
Daarmee vraagt het magazijnportaal bij de start ook geen `STELSELREGISTER_URL`,
`STELSELDOCUMENT_*` of root: geen bean leest ze, en Quarkus valideert een config-mapping alleen
als er een bean is die hem gebruikt. Gemeten met de gebouwde jar in prod-modus zonder die
variabelen: het magazijnportaal start, het stelselportaal weigert zoals voorheen.

De klassen zelf staan nog in de jar; alleen hun beans en routes ontbreken. Twee Maven-modules of
-profielen zouden ook de klassen scheiden, maar kosten een tweede build-configuratie voor
hetzelfde resultaat bij het draaien. Het issue kiest `@IfBuildProperty`.

**Schermen: een Vite-alias per portaal.** `@portaal` wijst naar `src/portalen/<portaal>.tsx`;
alleen wat dat bestand importeert, komt in de bundel. Een `if` op een omgevingsvariabele zou de
bundler laten tree-shaken, maar de side-effect-imports van een scherm dat tree-shaking weghaalt (NLDD-componenten)
blijven dan staan. Quinoa geeft de property door als `BEHEERCONSOLE_PORTAAL`; zonder geldige waarde
faalt de build in plaats van stil het stelselportaal te leveren.

**Spec: één bron, gefilterd bij het bouwen.** Een tweede spec voor het magazijnportaal zou twee
bronnen van waarheid geven, en de generator, de 405-afhandeling en de ADR-lint lezen er één. Een
tag, schema of response die bij één portaal hoort, draagt `x-beheerportaal: <portaal>`;
`Portaalspec` (een `@OpenApiFilter` op `BUILD`) laat hem weg uit het document van het andere
portaal, met de operaties van zo'n tag (een pad dat leeg raakt, verdwijnt mee). Een onbekend
portaal of een onbekende markering laat de build falen. Tekst die alleen over één onderdeel gaat, staat in de
beschrijving van zijn tag en verdwijnt zo mee. Quarkus' eigen `DisabledRestEndpointsFilter`
dekt dit niet: hij haalde het pad niet weg (gemeten), en schema's en tekst laat hij hoe dan ook
staan. `MagazijnportaalTest` vergelijkt de onbereikbare componenten van beide documenten, zodat een
vergeten markering opvalt, en eist dat geen `$ref` naar een weggelaten component wijst, zodat een
markering op een gedeeld component opvalt.

**Image-naam volgt uit het portaal.** `quarkus.container-image.name=${beheerconsole.image.${beheerconsole.portaal}}`:
een build van het magazijnportaal kan niet onder `fbs-beheerconsole` gepusht worden. Het
stelselportaal houdt die naam, zodat de uitrol naar `fb-m6c` niet verandert.

## Verificatie

- `./mvnw clean verify -pl services/beheerconsole -am`.
- `StelselportaalTest` en `MagazijnportaalTest`: per portaal de API, de spec (paden, tags,
  componenten, tekst), de bundel en de image-naam; de ene is de controle op de andere.
- `PortaalspecTest`: het filter met nul, één en twee vreemde tags, gemengde paden en componenten.
- Handmatig: beide jars gebouwd en in prod-modus gestart zonder stelsel-instellingen.
