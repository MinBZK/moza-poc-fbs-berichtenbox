#!/usr/bin/env node

// Controleert een presentatie op fouten die in de browser stil blijven: een dia die een plaat of
// een stap noemt die niet bestaat, toont een lege of geheel vervaagde plaat zonder foutmelding.
//
// Gebruik: node controle.mjs <map-van-de-presentatie>

import { readFileSync, realpathSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const LEEG = new Set(["area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr"]);
const RUWE_TEKST = new Set(["script", "style", "textarea", "title"]);

const woorden = (waarde) => (waarde ?? "").split(/\s+/).filter(Boolean);

// Een kleine HTML-boom: genoeg om attributen en nesting te lezen zoals een browser dat doet, met
// enkele en dubbele aanhalingstekens, een `>` in een waarde en elementen in elementen.
export function boom(html) {
  const wortel = { naam: "#wortel", attributen: new Map(), kinderen: [], ouder: null };
  const tagPatroon = /<!--[\s\S]*?-->|<(\/?)([a-zA-Z][^\s/>]*)((?:[^>"']|"[^"]*"|'[^']*')*)>/g;
  let huidig = wortel;
  let positie = 0;
  let gevonden;

  while ((gevonden = tagPatroon.exec(html)) !== null) {
    if (gevonden.index > positie) huidig.kinderen.push(html.slice(positie, gevonden.index));

    positie = tagPatroon.lastIndex;

    if (gevonden[0].startsWith("<!--")) continue;

    const [, sluit, ruweNaam, ruweAttributen] = gevonden;
    const naam = ruweNaam.toLowerCase();

    if (sluit) {
      let element = huidig;

      while (element !== wortel && element.naam !== naam) element = element.ouder;

      if (element !== wortel) huidig = element.ouder;

      continue;
    }

    const attributen = new Map();

    for (const [, attribuutNaam, waarde] of ruweAttributen.matchAll(/([^\s=/>"']+)(?:\s*=\s*("[^"]*"|'[^']*'|[^\s>"']+))?/g)) {
      attributen.set(attribuutNaam.toLowerCase(), waarde === undefined ? "" : waarde.replace(/^"([\s\S]*)"$|^'([\s\S]*)'$/, "$1$2"));
    }

    const element = { naam, attributen, kinderen: [], ouder: huidig };

    huidig.kinderen.push(element);

    if (RUWE_TEKST.has(naam)) {
      const einde = html.toLowerCase().indexOf(`</${naam}`, positie);
      const tot = einde === -1 ? html.length : einde;

      element.kinderen.push(html.slice(positie, tot));
      tagPatroon.lastIndex = tot;
      positie = tot;

      continue;
    }

    if (!LEEG.has(naam) && !/\/\s*$/.test(ruweAttributen)) huidig = element;
  }

  if (positie < html.length) huidig.kinderen.push(html.slice(positie));

  return wortel;
}

const attribuut = (element, naam) => element.attributen.get(naam) ?? null;
const heeftKlasse = (element, klasse) => woorden(attribuut(element, "class")).includes(klasse);

function* afstammelingen(element) {
  for (const kind of element.kinderen) {
    if (typeof kind === "string") continue;

    yield kind;
    yield* afstammelingen(kind);
  }
}

const tekst = (element) => element.kinderen.map((kind) => (typeof kind === "string" ? kind : tekst(kind))).join("");
const isPlaat = (element) => element.naam === "figure" && heeftKlasse(element, "plaat");

// Alle waarden die een attribuut ergens binnen een element heeft, als losse woorden.
function waarden(element, naam) {
  const gevonden = new Set();

  for (const kind of afstammelingen(element)) {
    for (const woord of woorden(attribuut(kind, naam))) gevonden.add(woord);
  }

  return gevonden;
}

function controleerPlaat(figure, label, bronnen, meld) {
  const id = attribuut(figure, "data-plaat") ?? attribuut(figure, "id");

  if (id === null) {
    meld(`${label}: een plaat zonder id en zonder data-plaat blijft leeg`);

    return;
  }

  const bron = bronnen.get(id);

  if (!bron) {
    meld(`${label}: de plaat "${id}" bestaat niet`);

    return;
  }

  if (!(attribuut(figure, "data-label") ?? "").trim()) meld(`${label}: de plaat heeft geen data-label voor een schermlezer`);

  for (const stap of woorden(attribuut(figure, "data-focus"))) {
    if (!bron.stappen.has(stap)) meld(`${label}: data-focus noemt "${stap}", maar de plaat heeft geen onderdeel met die stap`);
  }

  const situatie = attribuut(figure, "data-situatie");

  if (situatie !== null && !bron.situaties.has(situatie)) {
    meld(`${label}: data-situatie is "${situatie}", maar de plaat kent die situatie niet`);
  }

  for (const markering of woorden(attribuut(figure, "data-markering"))) {
    if (markering !== "alle" && !bron.markeringen.has(markering)) {
      meld(`${label}: data-markering noemt "${markering}", maar de plaat heeft die markering niet`);
    }
  }
}

function controleerBeslispunt(dia, label, meld) {
  const lijsten = [...afstammelingen(dia)].filter((e) => e.naam === "ul" && heeftKlasse(e, "opties"));

  if (lijsten.length !== 1) {
    meld(`${label}: een beslispunt heeft precies één lijst met opties (ul.opties) nodig, hier ${lijsten.length}`);

    return;
  }

  const opties = lijsten[0].kinderen.filter((kind) => typeof kind !== "string" && kind.naam === "li" && heeftKlasse(kind, "optie"));

  if (opties.length < 2) meld(`${label}: een beslispunt heeft minstens twee opties nodig, hier ${opties.length}`);

  opties.forEach((optie, nummer) => {
    const gevolgen = [...afstammelingen(optie)]
      .filter((e) => e.naam === "ul" && heeftKlasse(e, "gevolgen"))
      .flatMap((ul) => ul.kinderen.filter((kind) => typeof kind !== "string" && kind.naam === "li" && tekst(kind).trim()));

    if (gevolgen.length === 0) meld(`${label}: optie ${nummer + 1} noemt geen gevolgen`);
  });
}

// Geeft de gevonden problemen terug, elk als één regel. Een lege lijst is goed.
export function controleer(html) {
  const problemen = [];
  const meld = (probleem) => problemen.push(probleem);
  const wortel = boom(html);
  const alles = [...afstammelingen(wortel)];
  const dias = alles.filter((e) => heeftKlasse(e, "slide"));

  if (dias.length === 0) meld("Geen enkele dia gevonden (<section class=\"slide\">)");

  const bronnen = new Map();

  for (const figure of alles.filter((e) => isPlaat(e) && attribuut(e, "id") !== null)) {
    const id = attribuut(figure, "id");

    if (bronnen.has(id)) meld(`De plaat "${id}" staat meer dan eens in de pagina; een browser neemt de eerste`);

    if (![...afstammelingen(figure)].some((e) => e.naam === "svg")) meld(`De plaat "${id}" bevat geen <svg>: een dia die hem opvraagt, blijft leeg`);

    if (!bronnen.has(id)) {
      bronnen.set(id, {
        stappen: waarden(figure, "data-stap"),
        situaties: waarden(figure, "data-situatie"),
        markeringen: waarden(figure, "data-markering"),
      });
    }
  }

  // Een verwijzing die net geen plaat is, slaan zowel deze controle als plaat.js over.
  for (const element of alles.filter((e) => attribuut(e, "data-plaat") !== null && !isPlaat(e))) {
    meld(`Een <${element.naam}> met data-plaat="${attribuut(element, "data-plaat")}" is geen <figure class="plaat">, en blijft leeg`);
  }

  const labels = new Set();

  dias.forEach((dia, index) => {
    const naam = (attribuut(dia, "aria-label") ?? "").trim();
    const label = `Dia ${index + 1}${naam ? ` (${naam})` : ""}`;

    if (dia.naam !== "section") meld(`${label}: een dia is een <section>, hier een <${dia.naam}>`);

    if (!naam) meld(`${label}: geen aria-label`);
    else if (labels.has(naam)) meld(`${label}: het aria-label komt al eerder voor`);

    labels.add(naam);

    if (attribuut(dia, "aria-roledescription") !== "dia") meld(`${label}: aria-roledescription="dia" ontbreekt`);

    const binnen = [...afstammelingen(dia)];

    if (binnen.some((e) => e.naam === "section")) meld(`${label}: een dia bevat een andere <section>`);

    const platen = binnen.filter(isPlaat);

    for (const figure of platen) controleerPlaat(figure, label, bronnen, meld);

    if (heeftKlasse(dia, "slide-plaat") && platen.length === 0) meld(`${label}: een slide-plaat zonder plaat`);

    const metToelichting = heeftKlasse(dia, "slide-plaat") || heeftKlasse(dia, "slide-beslispunt");
    const toelichting = binnen.filter((e) => e.naam === "aside" && heeftKlasse(e, "notes"));

    if (metToelichting && !toelichting.some((e) => tekst(e).trim())) meld(`${label}: de toelichting (aside.notes) ontbreekt of is leeg`);

    if (heeftKlasse(dia, "slide-beslispunt")) controleerBeslispunt(dia, label, meld);
  });

  return problemen;
}

function main() {
  const [slug] = process.argv.slice(2);

  if (!slug) {
    console.error("Gebruik: node controle.mjs <map-van-de-presentatie>");
    process.exit(2);
  }

  const pagina = join(resolve(dirname(fileURLToPath(import.meta.url)), slug), "index.html");
  let html;

  try {
    html = readFileSync(pagina, "utf8");
  } catch (fout) {
    console.error(`Controle mislukt: ${pagina} is niet te lezen (${fout.code ?? fout.message})`);
    process.exit(1);
  }

  const problemen = controleer(html);

  if (problemen.length > 0) {
    console.error(`${pagina}: ${problemen.length} probleem(en)\n- ${problemen.join("\n- ")}`);
    process.exit(1);
  }

  console.log(`${pagina}: in orde`);
}

// realpath: via een symbolische link wijst argv[1] naar de link, import.meta.url naar het bestand.
if (process.argv[1] && realpathSync(process.argv[1]) === fileURLToPath(import.meta.url)) main();
