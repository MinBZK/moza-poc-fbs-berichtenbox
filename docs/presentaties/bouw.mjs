#!/usr/bin/env node

// Zet een presentatie om naar één HTML-bestand: opmaak, lettertypen, scripts en afbeeldingen zitten
// erin, zodat het bestand los te delen en offline te tonen is.
//
// Naar het exportscript van moza-site (scripts/presentatie-export.js, EUPL-1.2). Anders dan daar
// is er geen site-build vooraf, lost dit script ook `@import` op, en is elke verwijzing die niet
// mee kan een fout: een bestand dat ontbreekt of een adres buiten de pagina. Een lettertype dat
// stil wegvalt, ziet niemand bij het bouwen. Wat het inpakken niet herkent, vangt een controle
// op het resultaat: die faalt op elke verwijzing die nog naar buiten wijst.
//
// Gebruik: node bouw.mjs <map-van-de-presentatie> [uitvoerbestand]

import { existsSync, mkdirSync, readFileSync, realpathSync, rmSync, statSync, writeFileSync } from "node:fs";
import { basename, dirname, extname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const MIME = {
  ".woff2": "font/woff2",
  ".woff": "font/woff",
  ".png": "image/png",
  ".jpg": "image/jpeg",
  ".jpeg": "image/jpeg",
  ".webp": "image/webp",
  ".svg": "image/svg+xml",
};

// De attributen van een tag, ook als een waarde tussen aanhalingstekens een `>` bevat.
const ATTRIBUTEN = `((?:[^>"']|"[^"]*"|'[^']*')*)`;

// Een fout in de invoer, met een melding voor wie de presentatie schrijft. Elke andere fout is een
// fout in dit script en komt met stack trace naar buiten.
export class BouwFout extends Error {}

const zonderAanhalingstekens = (waarde) => waarde.replace(/^"([\s\S]*)"$|^'([\s\S]*)'$/, "$1$2");
const isIngepakt = (verwijzing) => /^(data:|#)/i.test(verwijzing.trim());

function attribuut(attributen, naam) {
  const gevonden = attributen.match(new RegExp(`(?:^|\\s)${naam}\\s*=\\s*("[^"]*"|'[^']*'|[^\\s>]+)`, "i"));

  return gevonden ? zonderAanhalingstekens(gevonden[1]) : null;
}

const heeftAttribuut = (attributen, naam) => new RegExp(`(?:^|\\s)${naam}(?=[\\s=]|$)`, "i").test(attributen);

function lees(bestand, genoemdIn) {
  if (!existsSync(bestand)) throw new BouwFout(`Bestand niet gevonden: ${bestand} (genoemd in ${genoemdIn})`);

  return readFileSync(bestand);
}

function lokaalPad(verwijzing, map, genoemdIn) {
  // Eén bestand dat bij het openen toch iets van een ander adres laadt, werkt offline niet en
  // meldt elke lezer bij dat adres.
  if (/^([a-z][a-z0-9+.-]*:|\/\/)/i.test(verwijzing)) {
    throw new BouwFout(`Verwijzing naar een ander adres kan niet mee in één bestand: ${verwijzing} (in ${genoemdIn})`);
  }

  if (verwijzing.startsWith("/")) {
    throw new BouwFout(`Verwijzing vanaf de root kan niet mee in één bestand: ${verwijzing} (in ${genoemdIn})`);
  }

  // Een data-URI heeft geen deel om naar te verwijzen: `a.svg#icoon` zou stil de hele tekening worden.
  if (verwijzing.includes("#")) {
    throw new BouwFout(`Verwijzing naar een deel van een bestand kan niet mee in één bestand: ${verwijzing} (in ${genoemdIn})`);
  }

  return join(map, verwijzing.split("?")[0]);
}

function dataUri(bestand, genoemdIn) {
  const type = MIME[extname(bestand).toLowerCase()];

  if (!type) throw new BouwFout(`Onbekend bestandstype, niet in te pakken: ${bestand} (genoemd in ${genoemdIn})`);

  return `data:${type};base64,${lees(bestand, genoemdIn).toString("base64")}`;
}

// CSS met alles erin: `@import` vervangen door de inhoud, `url()` door een data-URI. Commentaar
// valt weg, zodat een verwijzing daarin niet meetelt. `bezocht` breekt een kring van imports af.
function css(tekst, map, genoemdIn, bezocht) {
  if (/<\/style/i.test(tekst)) throw new BouwFout(`De tekst </style> in opmaak zou het element sluiten (in ${genoemdIn})`);

  return tekst
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/@import\s+(?:url\(\s*(["']?)([^"')]+)\1\s*\)|(["'])([^"']+)\3)\s*([^;]*);/gi, (regel, _a, urlVerwijzing, _b, tekstVerwijzing, rest) => {
      const verwijzing = urlVerwijzing ?? tekstVerwijzing;

      // Met een media query of laag zou de inhoud voor alles gaan gelden.
      if (rest.trim()) throw new BouwFout(`@import met een voorwaarde kan niet mee in één bestand: ${regel.trim()} (in ${genoemdIn})`);

      return stylesheet(lokaalPad(verwijzing.trim(), map, genoemdIn), genoemdIn, bezocht);
    })
    .replace(/url\(\s*(["']?)([^"')]+)\1\s*\)/gi, (regel, _aanhaling, verwijzing) =>
      isIngepakt(verwijzing) ? regel : `url(${dataUri(lokaalPad(verwijzing.trim(), map, genoemdIn), genoemdIn)})`);
}

export function stylesheet(bestand, genoemdIn, bezocht = new Set()) {
  if (bezocht.has(bestand)) throw new BouwFout(`Stylesheets importeren elkaar in een kring: ${bestand}`);

  const keten = new Set(bezocht).add(bestand);

  return css(lees(bestand, genoemdIn).toString("utf8").replace(/^\uFEFF/, ""), dirname(bestand), bestand, keten);
}

// Faalt op elke verwijzing die na het inpakken nog naar buiten wijst. Zo hangt de belofte "één
// bestand" niet af van de vraag of het inpakken elke vorm van verwijzen kent.
export function eisZelfstandig(html) {
  const zonderScripts = html
    .replace(/<!--[\s\S]*?-->/g, "")
    .replace(new RegExp(`(<script\\b${ATTRIBUTEN}>)[\\s\\S]*?</script\\s*>`, "gi"), "$1</script>");
  const over = [];

  for (const [, naam, attributen] of zonderScripts.matchAll(new RegExp(`<([a-z][^\\s/>]*)${ATTRIBUTEN}>`, "gi"))) {
    if (/^(a|area)$/i.test(naam)) continue;

    for (const [, soort, waarde] of attributen.matchAll(/(?:^|\s)(src|srcset|poster|data|href|xlink:href|action|formaction)\s*=\s*("[^"]*"|'[^']*'|[^\s>]+)/gi)) {
      if (!isIngepakt(zonderAanhalingstekens(waarde))) over.push(`<${naam} ${soort}=${waarde}>`);
    }
  }

  for (const [regel] of zonderScripts.matchAll(/@import\b[^;]*|url\(\s*(?!["']?\s*(?:data:|#))[^)]*\)|image-set\([^)]*\)/gi)) {
    over.push(regel);
  }

  if (over.length > 0) {
    throw new BouwFout(`Niet ingepakt, wijst nog naar buiten: ${[...new Set(over)].join(", ")}`);
  }
}

// De pagina met alle stylesheets, scripts en afbeeldingen erin. `map` is de map van de pagina.
export function inpakken(html, map) {
  const pagina = join(map, "index.html");

  const stijl = (attributen) => {
    const rel = (attribuut(attributen, "rel") ?? "").toLowerCase().split(/\s+/).filter(Boolean);

    if (!rel.includes("stylesheet")) return null;

    // Een alternatieve stylesheet staat standaard uit; ingepakt zou hij gewoon gelden.
    if (rel.length > 1) throw new BouwFout(`Stylesheet met rel="${rel.join(" ")}" kan niet mee in één bestand (in ${pagina})`);

    const href = attribuut(attributen, "href");

    if (href === null) throw new BouwFout(`Stylesheet zonder href (in ${pagina})`);

    const media = attribuut(attributen, "media");

    return `<style${media === null ? "" : ` media="${media.replace(/"/g, "&quot;")}"`}>${stylesheet(lokaalPad(href, map, pagina), pagina)}</style>`;
  };

  const script = (attributen, inhoud) => {
    const src = attribuut(attributen, "src");

    if (src === null) return null;

    if (inhoud.trim()) throw new BouwFout(`Script met src én eigen inhoud: ${src} (in ${pagina})`);

    // Ingepakt draait een script meteen, niet pas als de pagina er is; en een module zou zijn
    // imports alsnog van buiten halen.
    for (const naam of ["defer", "async"]) {
      if (heeftAttribuut(attributen, naam)) throw new BouwFout(`Script met ${naam} kan niet mee in één bestand: ${src} (in ${pagina})`);
    }

    if ((attribuut(attributen, "type") ?? "").toLowerCase() === "module") {
      throw new BouwFout(`Script als module kan niet mee in één bestand: ${src} (in ${pagina})`);
    }

    const tekst = lees(lokaalPad(src, map, pagina), pagina).toString("utf8");

    // Na `<!--` en `<script` sluit `</script>` het element niet meer (HTML, "script data double escaped").
    if (/<!--/.test(tekst) && /<script[\s/>]/i.test(tekst)) {
      throw new BouwFout(`Script met de tekst <!-- en <script kan niet mee in één bestand: ${src} (in ${pagina})`);
    }

    const rest = attributen.replace(/(?:^|\s)src\s*=\s*("[^"]*"|'[^']*'|[^\s>]+)/i, "");

    // Een script dat de tekst </script> bevat, zou het element anders voortijdig sluiten.
    return `<script${rest}>${tekst.replace(/<\/script/gi, "<\\/script")}</script>`;
  };

  const afbeelding = (tag, attributen) => {
    const src = attribuut(attributen, "src");

    if (src === null || isIngepakt(src)) return tag;

    const nieuw = attributen.replace(/((?:^|\s)src\s*=\s*)("[^"]*"|'[^']*'|[^\s>]+)/i, (_, voor) => `${voor}"${dataUri(lokaalPad(src, map, pagina), pagina)}"`);

    return `<img${nieuw}>`;
  };

  // Eén doorgang over de pagina zoals hij binnenkomt. Een script en een style worden in hun geheel
  // gevonden, zodat HTML die als tekst in een script staat niet voor een tag wordt aangezien.
  const uit = html.replace(
    new RegExp(`<!--[\\s\\S]*?-->|<script\\b${ATTRIBUTEN}>([\\s\\S]*?)</script\\s*>|<style\\b${ATTRIBUTEN}>([\\s\\S]*?)</style\\s*>|<link\\b${ATTRIBUTEN}>|<img\\b${ATTRIBUTEN}>`, "gi"),
    (tag, scriptAttributen, scriptInhoud, styleAttributen, styleInhoud, linkAttributen, imgAttributen) => {
      if (scriptAttributen !== undefined) return script(scriptAttributen, scriptInhoud) ?? tag;

      if (styleAttributen !== undefined) return `<style${styleAttributen}>${css(styleInhoud, map, pagina, new Set())}</style>`;

      if (linkAttributen !== undefined) return stijl(linkAttributen) ?? tag;

      if (imgAttributen !== undefined) return afbeelding(tag, imgAttributen);

      return tag;
    },
  );

  eisZelfstandig(uit);

  return uit;
}

function main() {
  const [slug, uitvoer] = process.argv.slice(2);

  if (!slug) {
    console.error("Gebruik: node bouw.mjs <map-van-de-presentatie> [uitvoerbestand]");
    process.exit(2);
  }

  const hier = dirname(fileURLToPath(import.meta.url));
  const map = resolve(hier, slug);
  const doel = uitvoer ? resolve(uitvoer) : join(hier, "_uit", `${basename(map)}.html`);

  try {
    const html = inpakken(lees(join(map, "index.html"), "de opdrachtregel").toString("utf8"), map);

    mkdirSync(dirname(doel), { recursive: true });
    writeFileSync(doel, html);
    console.log(`${doel}: ${(statSync(doel).size / 1024).toFixed(0)} kB`);
  } catch (fout) {
    // Een vorige versie die blijft staan, leest als het resultaat van deze bouw.
    rmSync(doel, { force: true });

    if (!(fout instanceof BouwFout)) throw fout;

    console.error(`Bouwen mislukt: ${fout.message}`);
    process.exit(1);
  }
}

// realpath: via een symbolische link wijst argv[1] naar de link, import.meta.url naar het bestand.
if (process.argv[1] && realpathSync(process.argv[1]) === fileURLToPath(import.meta.url)) main();
