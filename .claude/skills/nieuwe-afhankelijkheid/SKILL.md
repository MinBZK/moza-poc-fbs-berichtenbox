---
name: nieuwe-afhankelijkheid
description: Zoek de laatst mogelijke versie op vóór je een afhankelijkheid toevoegt of een versie wijzigt — Maven-dependency of -plugin, Quarkus-extensie, npm-pakket, GitHub Action, container-image of Node-versie. Gebruik bij elke nieuwe of gewijzigde versie, ook als je een regel van elders kopieert
---

# Nieuwe afhankelijkheid

Een versienummer uit het geheugen loopt achter op wat er sindsdien is uitgebracht. Dependabot stelt
de bump dan direct na de merge voor, en die PR hadden we niet nodig. Dus: opzoeken, niet onthouden.

"Laatst mogelijk" is niet altijd de nieuwste. Loop de volgorde hieronder af en stop bij de eerste die
past.

1. **Gebruikt de repo hem al?** Neem dan dezelfde versie als de rest, ook als er een nieuwere bestaat.
   Een tweede pin naast de bestaande splitst de versie, en bij codeql-action breekt dat de analyse.
   Een achterlopende pin trekt Dependabot in één PR voor de hele repo bij.
2. **Beheert een BOM of de parent hem?** Geef hem dan geen eigen versie.
3. **Anders:** de nieuwste die past, volgens de regels per soort hieronder.

Kies je bewust een oudere versie, dan leg je dat vast waar Dependabot het leest: een `ignore`-regel
met reden in `.github/dependabot.yml`, zoals bij `json-schema-validator` en de Quarkus-BOM. Anders
stelt Dependabot de nieuwere versie alsnog voor.

## Maven

Beheerd door de root-pom of de Quarkus-BOM? Dan blijft `<version>` weg:

```bash
grep -n "<artifactId><artifact></artifactId>" pom.xml
v=$(sed -n 's:.*<quarkus.platform.version>\(.*\)</quarkus.platform.version>.*:\1:p' pom.xml)
curl -s "https://repo1.maven.org/maven2/io/quarkus/platform/quarkus-bom/$v/quarkus-bom-$v.pom" \
  | grep -c "<artifactId><artifact></artifactId>"
```

**Een Quarkus-extensie buiten het platform** (`io.quarkiverse.*`): neem de versie die het
Quarkus-register bij onze Quarkus-versie noemt. Dat is dezelfde bron die `quarkus ext add`
gebruikt:

```bash
curl -s "https://registry.quarkus.io/client/non-platform-extensions?v=$v" \
  | jq -r '.extensions[].artifact | select(startswith("<groupId>:<artifactId>:"))'
```

Heeft Maven Central een hogere major dan het register, dan hoort die major bij een volgende
Quarkus. Zet er dan een `ignore`-regel op `version-update:semver-major` bij, zoals Quinoa (2.9.3
bij Quarkus 3, 4.x bij Quarkus 4).

**Al het andere:** de nieuwste release op Maven Central, zonder voorlopige versies. Zet hem als
property in de parent-pom, zoals de bestaande:

```bash
curl -s https://repo1.maven.org/maven2/<groupId-met-slashes>/<artifactId>/maven-metadata.xml \
  | grep -oE '<version>[^<]+' | sed 's/<version>//' \
  | grep -viE 'alpha|beta|rc|cr|milestone|snapshot|preview|[.-]m[0-9]' | sort -V | tail -3
```

## npm

Laat npm zelf kiezen, binnen de `cooldown` die `.github/dependabot.yml` voor die map noemt
(beheerconsole: 14 dagen; `tools/adr-lint`: geen cooldown, dus zonder `--min-release-age`):

```bash
npm install --prefix <map> --save-exact --min-release-age=<dagen> <pakket>
```

De vlag geldt alleen voor wat nu wordt opgelost. Een jongere versie die al in de lockfile staat,
zoals een security-update van Dependabot, blijft staan. Zet `min-release-age` daarom niet in
`.npmrc`: daar zou hij ook die security-fixes tegenhouden.

## GitHub Actions

Elke `uses:` is op een commit-SHA gepind, met de tag als comment. Kijk eerst of de action al
gebruikt wordt. Sub-actions van één repository, zoals `github/codeql-action/init` en
`.../upload-sarif`, delen hun versie:

```bash
grep -rhoE "uses: <owner>/<repo>[^@ ]*@[0-9a-f]{40} # \S+" .github | sort | uniq -c
```

Is hij nieuw, zoek dan de nieuwste tag van dezelfde vorm. Bij een geannoteerde tag hoort de SHA
van de regel met `^{}`, want dat is de commit:

```bash
git ls-remote --tags https://github.com/<owner>/<repo> \
  | grep -E 'refs/tags/v[0-9]+\.[0-9]+\.[0-9]+(\^\{\})?$' | sort -t/ -k3 -V | tail -4
```

## Container-images

Al in gebruik? Kijk in `compose.yaml` en `charts/`. Is het image nieuw, neem dan de nieuwste tag van
dezelfde vorm (`v`-voorvoegsel, aantal delen, achtervoegsel als `-alpine`), met de digest erbij.

Op Docker Hub:

```bash
repo=<namespace>/<naam>   # officiële images: library/<naam>
t=$(curl -s "https://auth.docker.io/token?service=registry.docker.io&scope=repository:$repo:pull" | jq -r .token)
curl -s -H "Authorization: Bearer $t" "https://registry-1.docker.io/v2/$repo/tags/list?n=1000" \
  | jq -r '.tags[]' | grep -E '^v?[0-9]+\.[0-9]+\.[0-9]+$' | sort -V | tail -3
curl -sI -H "Authorization: Bearer $t" \
  -H "Accept: application/vnd.oci.image.index.v1+json" \
  -H "Accept: application/vnd.docker.distribution.manifest.list.v2+json" \
  "https://registry-1.docker.io/v2/$repo/manifests/<tag>" | grep -i docker-content-digest
```

Op ghcr.io gaat het net zo, met het token van `https://ghcr.io/token?scope=repository:$repo:pull`
en de registry `https://ghcr.io/v2/$repo/...`.

## Versies die Dependabot niet ziet

De Node-versie van Quinoa (`quarkus.quinoa.package-manager-install.node-version`) en de images in
`charts/` krijgen geen Dependabot-PR. Ze lopen dus ongemerkt achter. Zoek ze op dezelfde manier op.
Voor Node is dat de nieuwste release van de gebruikte major:

```bash
curl -s https://nodejs.org/dist/index.json | jq -r '[.[] | select(.version | startswith("v24."))][0].version'
```
