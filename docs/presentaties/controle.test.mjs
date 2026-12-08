import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { describe, it } from "node:test";

import { controleer } from "./controle.mjs";

const PLAAT = `<figure class="plaat" id="route" data-label="De route">
  <svg><g data-fase="1 2"></g><g data-fase="3"></g><text data-situatie="algemeen eigenaar"></text><g data-markering="B1" hidden></g></svg>
</figure>`;

const dia = (inhoud, { label = "Een dia", klasse = "slide", rol = ' aria-roledescription="dia"' } = {}) =>
  `<section class="${klasse}"${rol}${label === null ? "" : ` aria-label="${label}"`}>${inhoud}</section>`;

const optie = (gevolgen) => `<li class="card optie"><h3>Optie</h3><p>Uitleg.</p>${gevolgen}</li>`;
const GEVOLG = '<ul class="gevolgen"><li>Een gevolg.</li></ul>';
const TOELICHTING = '<aside class="notes"><p>Achtergrond.</p></aside>';

const beslispunt = (opties) => dia(`<ul class="opties">${opties.join("")}</ul>${TOELICHTING}`, { klasse: "slide slide-beslispunt" });

describe("controleer", () => {
  it("vindt niets in één dia zonder plaat", () => {
    assert.deepEqual(controleer(dia("<h2>Titel</h2>")), []);
  });

  it("vindt niets in meerdere dia's met een plaat, een verwijzing en een beslispunt", () => {
    const html = [
      dia(`${PLAAT}${TOELICHTING}`, { label: "Overzicht", klasse: "slide slide-plaat" }),
      dia(`<figure class="plaat" data-plaat="route" data-focus="1 3" data-situatie="eigenaar" data-markering="B1" data-label="Stap 1 en 3"></figure>${TOELICHTING}`, { label: "Stap", klasse: "slide slide-plaat" }),
      dia(`<figure class="plaat" data-plaat="route" data-markering="alle" data-label="Alle markeringen"></figure>`, { label: "Markeringen" }),
      beslispunt([optie(GEVOLG), optie(GEVOLG)]).replace("Een dia", "Beslispunt"),
    ].join("\n");

    assert.deepEqual(controleer(html), []);
  });

  it("meldt een pagina zonder dia's", () => {
    assert.match(controleer("<p>Leeg</p>").join("\n"), /Geen enkele dia/);
  });

  it("meldt een dia zonder aria-label, met het nummer van de dia", () => {
    const problemen = controleer(dia("", { label: "Eerste" }) + dia("", { label: null }));

    assert.deepEqual(problemen, ["Dia 2: geen aria-label"]);
  });

  it("meldt een aria-label dat twee keer voorkomt", () => {
    const problemen = controleer(dia("", { label: "Zelfde" }) + dia("", { label: "Zelfde" }));

    assert.deepEqual(problemen, ["Dia 2 (Zelfde): het aria-label komt al eerder voor"]);
  });

  it("meldt een dia zonder aria-roledescription", () => {
    assert.match(controleer(dia("", { rol: "" })).join("\n"), /aria-roledescription="dia" ontbreekt/);
  });

  it("meldt een verwijzing naar een plaat die niet bestaat", () => {
    const html = dia(PLAAT, { label: "Bron" }) + dia('<figure class="plaat" data-plaat="rotue" data-label="x"></figure>', { label: "Kopie" });

    assert.deepEqual(controleer(html), ['Dia 2 (Kopie): de plaat "rotue" bestaat niet']);
  });

  it("meldt een plaat die geen bron is en er ook geen noemt", () => {
    assert.deepEqual(controleer(dia('<figure class="plaat" data-label="x"></figure>')), [
      "Dia 1 (Een dia): een plaat zonder id en zonder data-plaat blijft leeg",
    ]);
  });

  for (const [attribuut, waarde, verwacht] of [
    ["data-focus", "1 9", /data-focus noemt "9"/],
    ["data-situatie", "medewerker", /data-situatie is "medewerker"/],
    ["data-markering", "B1 B2", /data-markering noemt "B2"/],
  ]) {
    it(`meldt een ${attribuut} dat de plaat niet kent, en alleen dat`, () => {
      const html = dia(PLAAT, { label: "Bron" }) + dia(`<figure class="plaat" data-plaat="route" ${attribuut}="${waarde}" data-label="x"></figure>`, { label: "Kopie" });
      const problemen = controleer(html);

      assert.equal(problemen.length, 1);
      assert.match(problemen[0], verwacht);
    });
  }

  it("controleert ook de eigen attributen van de bron", () => {
    const bron = PLAAT.replace('id="route"', 'id="route" data-focus="7"');

    assert.match(controleer(dia(bron)).join("\n"), /data-focus noemt "7"/);
  });

  it("meldt een plaat zonder tekst voor een schermlezer", () => {
    const html = dia(PLAAT, { label: "Bron" }) + dia('<figure class="plaat" data-plaat="route"></figure>', { label: "Kopie" });

    assert.deepEqual(controleer(html), ["Dia 2 (Kopie): de plaat heeft geen data-label voor een schermlezer"]);
  });

  it("laat een figure die geen plaat is met rust", () => {
    assert.deepEqual(controleer(dia('<figure class="photo"><img src="a.png" alt=""></figure>')), []);
  });

  for (const klasse of ["slide slide-plaat", "slide slide-beslispunt"]) {
    it(`meldt een ontbrekende toelichting op een ${klasse.split(" ")[1]}`, () => {
      const inhoud = klasse.includes("beslispunt") ? `<ul>${optie(GEVOLG)}${optie(GEVOLG)}</ul>` : "";

      assert.deepEqual(controleer(dia(inhoud, { klasse })), ["Dia 1 (Een dia): de toelichting (aside.notes) ontbreekt"]);
    });
  }

  for (const aantal of [0, 1]) {
    it(`meldt een beslispunt met ${aantal} optie(s)`, () => {
      const problemen = controleer(beslispunt(Array(aantal).fill(optie(GEVOLG))));

      assert.deepEqual(problemen, [`Dia 1 (Een dia): een beslispunt heeft minstens twee opties nodig, hier ${aantal}`]);
    });
  }

  it("meldt precies de optie die geen gevolgen noemt", () => {
    const problemen = controleer(beslispunt([optie(GEVOLG), optie(""), optie(GEVOLG)]));

    assert.deepEqual(problemen, ["Dia 1 (Een dia): optie 2 noemt geen gevolgen"]);
  });

  it("telt een lege lijst van gevolgen niet als gevolgen", () => {
    const problemen = controleer(beslispunt([optie('<ul class="gevolgen"></ul>'), optie(GEVOLG)]));

    assert.deepEqual(problemen, ["Dia 1 (Een dia): optie 1 noemt geen gevolgen"]);
  });

  it("meldt alle problemen van een pagina, niet alleen het eerste", () => {
    const html = dia("", { label: null }) + beslispunt([optie("")]).replace("Een dia", "Punt");

    assert.equal(controleer(html).length, 3);
  });
});

describe("de presentaties in deze map", () => {
  it("eherkenning-machtigingen is in orde", () => {
    const html = readFileSync(new URL("./eherkenning-machtigingen/index.html", import.meta.url), "utf8");

    assert.deepEqual(controleer(html), []);
  });

  it("eherkenning-machtigingen heeft zeven beslispunten en drie situaties", () => {
    const html = readFileSync(new URL("./eherkenning-machtigingen/index.html", import.meta.url), "utf8");

    assert.equal((html.match(/<section class="slide slide-beslispunt"/g) ?? []).length, 7);
    assert.deepEqual(
      [...html.matchAll(/<figure class="plaat" data-plaat="plaat-route" data-situatie="([a-z]+)"/g)].map((m) => m[1]),
      ["eigenaar", "medewerker", "intermediair"],
    );
  });
});
