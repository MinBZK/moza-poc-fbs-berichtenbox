#!/usr/bin/env node

// Controleert een presentatie op fouten die in de browser stil blijven: een dia die een plaat of
// een stap noemt die niet bestaat, toont een lege of geheel vervaagde plaat zonder foutmelding.
//
// Gebruik: node controle.mjs <map-van-de-presentatie>

import { readFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const woorden = (waarde) => (waarde ?? "").split(/\s+/).filter(Boolean);

function attribuut(tag, naam) {
  const gevonden = tag.match(new RegExp(`\\s${naam}="([^"]*)"`));

  return gevonden ? gevonden[1] : null;
}

const heeftKlasse = (tag, klasse) => woorden(attribuut(tag, "class")).includes(klasse);

function elementen(html, naam) {
  const patroon = new RegExp(`<${naam}\\b([^>]*)>([\\s\\S]*?)</${naam}>`, "g");

  return [...html.matchAll(patroon)].map(([, tag, inhoud]) => ({ tag, inhoud }));
}

// Alle waarden die een attribuut ergens in een stuk HTML heeft, als losse woorden.
function waarden(html, naam) {
  const gevonden = new Set();

  for (const [, waarde] of html.matchAll(new RegExp(`\\s${naam}="([^"]*)"`, "g"))) {
    for (const woord of woorden(waarde)) gevonden.add(woord);
  }

  return gevonden;
}

function controleerPlaten(dia, label, bronnen, meld) {
  for (const figure of elementen(dia.inhoud, "figure").filter((f) => heeftKlasse(f.tag, "plaat"))) {
    const id = attribuut(figure.tag, "data-plaat") ?? attribuut(figure.tag, "id");

    if (id === null) {
      meld(`${label}: een plaat zonder id en zonder data-plaat blijft leeg`);
      continue;
    }

    const bron = bronnen.get(id);

    if (!bron) {
      meld(`${label}: de plaat "${id}" bestaat niet`);
      continue;
    }

    if (!attribuut(figure.tag, "data-label")) meld(`${label}: de plaat heeft geen data-label voor een schermlezer`);

    for (const fase of woorden(attribuut(figure.tag, "data-focus"))) {
      if (!bron.fases.has(fase)) meld(`${label}: data-focus noemt "${fase}", maar de plaat heeft geen onderdeel met die fase`);
    }

    const situatie = attribuut(figure.tag, "data-situatie");

    if (situatie !== null && !bron.situaties.has(situatie)) {
      meld(`${label}: data-situatie is "${situatie}", maar de plaat kent die situatie niet`);
    }

    for (const markering of woorden(attribuut(figure.tag, "data-markering"))) {
      if (markering !== "alle" && !bron.markeringen.has(markering)) {
        meld(`${label}: data-markering noemt "${markering}", maar de plaat heeft die markering niet`);
      }
    }
  }
}

function controleerBeslispunt(dia, label, meld) {
  const opties = dia.inhoud.split(/<li\b[^>]*\sclass="[^"]*\boptie\b[^"]*"[^>]*>/).slice(1);

  if (opties.length < 2) meld(`${label}: een beslispunt heeft minstens twee opties nodig, hier ${opties.length}`);

  opties.forEach((optie, nummer) => {
    const gevolgen = optie.match(/<ul\b[^>]*\sclass="[^"]*\bgevolgen\b[^"]*"[^>]*>([\s\S]*?)<\/ul>/);

    if (!gevolgen || !/<li\b/.test(gevolgen[1])) meld(`${label}: optie ${nummer + 1} noemt geen gevolgen`);
  });
}

// Geeft de gevonden problemen terug, elk als één regel. Een lege lijst is goed.
export function controleer(html) {
  const problemen = [];
  const meld = (probleem) => problemen.push(probleem);
  const dias = elementen(html, "section").filter((s) => heeftKlasse(s.tag, "slide"));

  if (dias.length === 0) meld("Geen enkele dia gevonden (<section class=\"slide\">)");

  const bronnen = new Map();

  for (const figure of elementen(html, "figure")) {
    const id = attribuut(figure.tag, "id");

    if (!id || !heeftKlasse(figure.tag, "plaat")) continue;

    bronnen.set(id, {
      fases: waarden(figure.inhoud, "data-fase"),
      situaties: waarden(figure.inhoud, "data-situatie"),
      markeringen: waarden(figure.inhoud, "data-markering"),
    });
  }

  const labels = new Set();

  dias.forEach((dia, index) => {
    const naam = attribuut(dia.tag, "aria-label");
    const label = `Dia ${index + 1}${naam ? ` (${naam})` : ""}`;

    if (!naam) meld(`${label}: geen aria-label`);
    else if (labels.has(naam)) meld(`${label}: het aria-label komt al eerder voor`);

    labels.add(naam);

    if (attribuut(dia.tag, "aria-roledescription") !== "dia") meld(`${label}: aria-roledescription="dia" ontbreekt`);

    controleerPlaten(dia, label, bronnen, meld);

    const metToelichting = heeftKlasse(dia.tag, "slide-plaat") || heeftKlasse(dia.tag, "slide-beslispunt");

    if (metToelichting && !/<aside\b[^>]*\sclass="notes"/.test(dia.inhoud)) meld(`${label}: de toelichting (aside.notes) ontbreekt`);

    if (heeftKlasse(dia.tag, "slide-beslispunt")) controleerBeslispunt(dia, label, meld);
  });

  return problemen;
}

function hoofd() {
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

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) hoofd();
