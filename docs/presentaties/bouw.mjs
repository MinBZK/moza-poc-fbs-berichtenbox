#!/usr/bin/env node

// Bouwt een presentatie tot één HTML-bestand: opmaak, lettertypen, scripts en afbeeldingen zitten
// erin, zodat het bestand los te delen en offline te tonen is.
//
// Naar het exportscript van moza-site (scripts/presentatie-export.js, EUPL-1.2). Anders dan daar
// is er geen site-build vooraf, lost dit script ook `@import` op, en is elke verwijzing die niet
// mee kan een fout: een bestand dat ontbreekt of een adres buiten de pagina. Een lettertype dat
// stil wegvalt, ziet niemand bij het bouwen.
//
// Gebruik: node bouw.mjs <map-van-de-presentatie> [uitvoerbestand]

import { existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from "node:fs";
import { dirname, extname, join, resolve } from "node:path";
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

const zonderAanhalingstekens = (waarde) => waarde.replace(/^["']|["']$/g, "");
const isIngepakt = (verwijzing) => /^(data:|#)/.test(verwijzing);

function lees(bestand, genoemdIn) {
  if (!existsSync(bestand)) throw new Error(`Bestand niet gevonden: ${bestand} (genoemd in ${genoemdIn})`);

  return readFileSync(bestand);
}

function lokaalPad(verwijzing, map, genoemdIn) {
  // Eén bestand dat bij het openen toch iets van een ander adres laadt, werkt offline niet en
  // meldt elke lezer bij dat adres.
  if (/^([a-z][a-z0-9+.-]*:|\/\/)/i.test(verwijzing)) {
    throw new Error(`Verwijzing naar een ander adres kan niet mee in één bestand: ${verwijzing} (in ${genoemdIn})`);
  }

  if (verwijzing.startsWith("/")) {
    throw new Error(`Verwijzing vanaf de root kan niet mee in één bestand: ${verwijzing} (in ${genoemdIn})`);
  }

  return join(map, verwijzing.split(/[?#]/)[0]);
}

function dataUri(bestand, genoemdIn) {
  const type = MIME[extname(bestand).toLowerCase()];

  if (!type) throw new Error(`Onbekend bestandstype, niet in te pakken: ${bestand} (genoemd in ${genoemdIn})`);

  return `data:${type};base64,${lees(bestand, genoemdIn).toString("base64")}`;
}

// Een stylesheet met alles erin: `@import` vervangen door de inhoud, `url()` door een data-URI.
// `bezocht` breekt een kring van imports af in plaats van eindeloos door te gaan.
export function stylesheet(bestand, genoemdIn, bezocht = new Set()) {
  if (bezocht.has(bestand)) throw new Error(`Stylesheets importeren elkaar in een kring: ${bestand}`);

  const keten = new Set(bezocht).add(bestand);
  const map = dirname(bestand);

  return lees(bestand, genoemdIn)
    .toString("utf8")
    .replace(/@import\s+(?:url\()?\s*(["'])([^"']+)\1\s*\)?\s*;/g, (regel, _aanhaling, verwijzing) =>
      isIngepakt(verwijzing) ? regel : stylesheet(lokaalPad(verwijzing, map, bestand), bestand, keten))
    .replace(/url\(\s*(["']?)([^"')]+)\1\s*\)/g, (regel, _aanhaling, verwijzing) =>
      isIngepakt(verwijzing) ? regel : `url(${dataUri(lokaalPad(verwijzing, map, bestand), bestand)})`);
}

// De pagina met alle stylesheets, scripts en afbeeldingen erin. `map` is de map van de pagina.
export function inpakken(html, map) {
  const pagina = join(map, "index.html");
  const attribuut = (tag, naam) => {
    const gevonden = tag.match(new RegExp(`\\b${naam}=("[^"]*"|'[^']*'|[^\\s>]+)`));

    return gevonden ? zonderAanhalingstekens(gevonden[1]) : null;
  };

  const stijl = (tag) => {
    const href = attribuut(tag, "href");

    if (href === null) throw new Error(`Stylesheet zonder href: ${tag}`);

    return isIngepakt(href) ? tag : `<style>${stylesheet(lokaalPad(href, map, pagina), pagina)}</style>`;
  };

  const script = (tag) => {
    const src = attribuut(tag, "src");

    if (isIngepakt(src)) return tag;

    // Een script dat de tekst </script> bevat, zou het element anders voortijdig sluiten.
    const inhoud = lees(lokaalPad(src, map, pagina), pagina).toString("utf8").replace(/<\/script/gi, "<\\/script");
    const rest = tag.replace(/\s*\bsrc=("[^"]*"|'[^']*'|[^\s>]+)/, "").replace(/><\/script>$/, "");

    return `${rest}>${inhoud}</script>`;
  };

  const afbeelding = (tag) => {
    const src = attribuut(tag, "src");

    if (src === null || isIngepakt(src)) return tag;

    return tag.replace(/\bsrc=("[^"]*"|'[^']*'|[^\s>]+)/, () => `src="${dataUri(lokaalPad(src, map, pagina), pagina)}"`);
  };

  // Eén doorgang over de pagina zoals hij binnenkomt. Met een doorgang per soort zou de tweede
  // ook de zojuist ingepakte scripts doorzoeken, en daarin staat HTML als tekst.
  return html.replace(
    /<link\b[^>]*\brel=["']?stylesheet["']?[^>]*>|<script\b[^>]*\bsrc=[^>]*><\/script>|<img\b[^>]*>/g,
    (tag) => {
      if (tag.startsWith("<link")) return stijl(tag);

      if (tag.startsWith("<script")) return script(tag);

      return afbeelding(tag);
    },
  );
}

function hoofd() {
  const [slug, uitvoer] = process.argv.slice(2);

  if (!slug) {
    console.error("Gebruik: node bouw.mjs <map-van-de-presentatie> [uitvoerbestand]");
    process.exit(2);
  }

  const hier = dirname(fileURLToPath(import.meta.url));
  const map = resolve(hier, slug);
  const doel = uitvoer ? resolve(uitvoer) : join(hier, "_uit", `${slug}.html`);

  try {
    const html = inpakken(lees(join(map, "index.html"), "de opdrachtregel").toString("utf8"), map);

    mkdirSync(dirname(doel), { recursive: true });
    writeFileSync(doel, html);
    console.log(`${doel}: ${(statSync(doel).size / 1024).toFixed(0)} kB`);
  } catch (fout) {
    console.error(`Bouwen mislukt: ${fout.message}`);
    process.exit(1);
  }
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) hoofd();
