# Nieuwe afhankelijkheden meteen op de laatst mogelijke versie

**Status:** Uitgevoerd

Opgesteld op 2026-12-10.

## Aanleiding

Kort na de merge van een PR stelt Dependabot bumps voor van afhankelijkheden die Claude in die PR
net had toegevoegd. De oorzaak: Claude schrijft een versienummer uit zijn trainingsgeheugen en
zoekt het niet op. Dat geheugen loopt tot medio 2026; wat daarna uitkwam, kent het niet. Niets in
CLAUDE.md of de skills vroeg om opzoeken.

Op 2026-12-10 opende Dependabot negen PR's. Acht daarvan gingen over afhankelijkheden die #494
(meetgegevens) en #495 (beheerconsole) net hadden toegevoegd:

| Afhankelijkheid                     | Toegevoegd in | Gekozen | Dependabot              | Toelichting                                                       |
|-------------------------------------|---------------|---------|-------------------------|-------------------------------------------------------------------|
| `typescript`                        | #495          | 6.0.3   | 7.0.2 (#541)            | 7.0 kwam in juli uit, na de kennisgrens                           |
| `@nldd/design-system`               | #495          | 0.23.0  | 0.29.0 (#546)           | Dependabot hield zich aan de cooldown van 14 dagen                |
| `@types/react`                      | #495          | 19.3.0  | 19.3.3 (#545)           |                                                                   |
| `react-router-dom`                  | #495          | 7.18.5  | 7.18.7 (#547)           |                                                                   |
| `github/codeql-action/upload-sarif` | #495          | v4.39.4 | v4.39.5 (#542)          | De rest van de repo stond al op v4.39.5: een gekopieerde oude pin |
| `quarkus-quinoa`                    | #495          | 2.9.3   | 4.0.1 (#543, gesloten)  | 2.9.3 was juist: 4.x hoort bij Quarkus 4; vandaar de `ignore` in #550 |
| `prom/prometheus`                   | #494          | v3.5.0  | v3.16.0 (#540)          |                                                                   |
| `grafana/grafana`                   | #494          | 12.1.1  | 13.3.2 (#539)           |                                                                   |

De negende, `css-what` (#544), is een security-update van een transitieve afhankelijkheid.

## Doel

Een afhankelijkheid die Claude toevoegt, staat bij de merge op de laatst mogelijke versie. De
eerste Dependabot-ronde na de merge stelt er dan niets voor voor.

"Laatst mogelijk" is niet altijd de nieuwste:
- **Al in gebruik:** gebruikt de repo hem al, dan geldt dezelfde versie als de rest.
- **Beheerd:** beheert een BOM of de parent hem, dan krijgt hij geen eigen versie.
- **Anders:** de nieuwste die past.
  - Een Quarkus-extensie volgt het Quarkus-register bij onze Quarkus-versie.
  - npm blijft buiten de cooldown uit `dependabot.yml`.

Wat bewust ouder blijft, krijgt een `ignore`-regel met reden in `.github/dependabot.yml`.

## Aanpak

Een bescheiden toevoeging, geen nieuwe code:

- **CLAUDE.md, onder Conventies:** de regel "versie nooit uit het geheugen", met de volgorde
  hierboven in één alinea. Die staat in elke sessie in beeld.
- **De skill `/nieuwe-afhankelijkheid`:** per soort het opzoekcommando, allemaal op 2026-12-10
  uitgeprobeerd:
  - **Maven:** de BOM en de root-pom, Maven Central, en het Quarkus-register (geeft 2.9.3 voor
    Quinoa bij Quarkus 3.40.2).
  - **npm:** `npm install --save-exact --min-release-age=<cooldown>`. Een jongere versie in de
    lockfile blijft staan.
  - **GitHub Actions:** `git ls-remote --tags`.
  - **Container-images:** het opvragen van de tags met een anoniem token. De gevonden digest van
    Prometheus v3.16.0 kwam overeen met wat Dependabot zette.
  - **Node:** de Node-versie van Quinoa.

  De beschrijving van de skill noemt elke soort, zodat Claude hem op het juiste moment uit zichzelf
  pakt.

## Overwogen en verworpen

- **Een script met PostToolUse-hook en een stap in `/pr-klaarmaken`.** Dat toetst automatisch,
  maar kost een script, een hook en een suite van honderden regels voor een gewoonte die tot nu toe
  alleen nergens beschreven stond. Dit komt pas terug als de regel niet blijkt te werken.
- **Een CI-controle op elke PR.** Die wordt rood als er halverwege de PR een release verschijnt, en
  het probleem zit niet bij handwerk.
- **`min-release-age` in `.npmrc`.** Die houdt ook een verse security-fix tegen. De
  security-update van `css-what` uit #544 was 8 dagen oud.
- **Renovate in plaats van Dependabot.** Dat verandert alleen het signaal achteraf.

## Verificatie

Leg een maand na invoering de Dependabot-PR's naast de PR's die een afhankelijkheid toevoegden.
Komt er nog steeds een bump direct na de merge, dan is het verworpen script met hook de volgende
stap.
