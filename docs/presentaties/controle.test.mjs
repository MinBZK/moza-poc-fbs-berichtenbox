import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, symlinkSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { describe, it } from "node:test";
import { fileURLToPath } from "node:url";

import { controleer } from "./controle.mjs";

const HIER = fileURLToPath(new URL(".", import.meta.url));

const PLAAT = `<figure class="plaat" id="route" data-label="De route">
  <svg><g data-stap="1 2"></g><g data-stap="3"></g><text data-situatie="algemeen eigenaar"></text><g data-markering="B1" hidden></g></svg>
</figure>`;

const dia = (inhoud, { label = "Een dia", klasse = "slide", rol = ' aria-roledescription="dia"', tag = "section" } = {}) =>
  `<${tag} class="${klasse}"${rol}${label === null ? "" : ` aria-label="${label}"`}>${inhoud}</${tag}>`;

const optie = (gevolgen) => `<li class="card optie"><h3>Optie</h3><p>Uitleg.</p>${gevolgen}</li>`;
const GEVOLG = '<ul class="gevolgen"><li>Een gevolg.</li></ul>';
const TOELICHTING = '<aside class="notes"><p>Achtergrond.</p></aside>';

const beslispunt = (opties, extra = TOELICHTING) => dia(`<ul class="opties">${opties.join("")}</ul>${extra}`, { klasse: "slide slide-beslispunt" });
const kopie = (attributen) => `<figure class="plaat" data-plaat="route" data-label="x" ${attributen}></figure>`;

describe("controleer", () => {
  it("vindt niets in één dia zonder plaat", () => {
    assert.deepEqual(controleer(dia("<h2>Titel</h2>")), []);
  });

  it("vindt niets in meerdere dia's met een plaat, een verwijzing en een beslispunt", () => {
    const html = [
      dia(`${PLAAT}${TOELICHTING}`, { label: "Overzicht", klasse: "slide slide-plaat" }),
      dia(`${kopie('data-focus="1 3" data-situatie="eigenaar" data-markering="B1"')}${TOELICHTING}`, { label: "Stap", klasse: "slide slide-plaat" }),
      dia(kopie('data-markering="alle"'), { label: "Markeringen" }),
      beslispunt([optie(GEVOLG), optie(GEVOLG)]).replace("Een dia", "Beslispunt"),
    ].join("\n");

    assert.deepEqual(controleer(html), []);
  });

  it("meldt een pagina zonder dia's", () => {
    assert.match(controleer("<p>Leeg</p>").join("\n"), /Geen enkele dia/);
  });

  it("meldt een dia zonder aria-label, met het nummer van de dia", () => {
    assert.deepEqual(controleer(dia("", { label: "Eerste" }) + dia("", { label: null })), ["Dia 2: geen aria-label"]);
  });

  it("telt een aria-label van alleen spaties als ontbrekend", () => {
    assert.deepEqual(controleer(dia("", { label: "  " })), ["Dia 1: geen aria-label"]);
  });

  it("meldt een aria-label dat twee keer voorkomt", () => {
    assert.deepEqual(controleer(dia("", { label: "Zelfde" }) + dia("", { label: "Zelfde" })), [
      "Dia 2 (Zelfde): het aria-label komt al eerder voor",
    ]);
  });

  for (const [rol, beschrijving] of [["", "ontbrekend"], [' aria-roledescription="slide"', "met een andere waarde"]]) {
    it(`meldt een aria-roledescription die ${beschrijving} is`, () => {
      assert.deepEqual(controleer(dia("", { rol })), ['Dia 1 (Een dia): aria-roledescription="dia" ontbreekt']);
    });
  }

  it("meldt een dia die geen section is", () => {
    assert.deepEqual(controleer(dia("", { tag: "div" })), ["Dia 1 (Een dia): een dia is een <section>, hier een <div>"]);
  });

  it("meldt een dia in een dia, en controleert de binnenste ook", () => {
    const html = dia(dia(kopie('data-focus="9"'), { label: "Binnen" }) + PLAAT, { label: "Buiten" });
    const problemen = controleer(html);

    assert.ok(problemen.includes("Dia 1 (Buiten): een dia bevat een andere <section>"));
    assert.ok(problemen.some((p) => p.startsWith("Dia 2 (Binnen)") && p.includes('data-focus noemt "9"')));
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
    for (const [notatie, vorm] of [["dubbele", `"${waarde}"`], ["enkele", `'${waarde}'`]]) {
      it(`meldt een ${attribuut} dat de plaat niet kent, met ${notatie} aanhalingstekens, en alleen dat`, () => {
        const html = dia(PLAAT, { label: "Bron" }) + dia(kopie(`${attribuut}=${vorm}`), { label: "Kopie" });
        const problemen = controleer(html);

        assert.equal(problemen.length, 1);
        assert.match(problemen[0], verwacht);
      });
    }
  }

  it("leest een attribuut zonder aanhalingstekens en met spaties rond de =", () => {
    const html = dia(PLAAT, { label: "Bron" }) + dia(kopie("data-focus = 9"), { label: "Kopie" });

    assert.deepEqual(controleer(html), ['Dia 2 (Kopie): data-focus noemt "9", maar de plaat heeft geen onderdeel met die stap']);
  });

  it("leest een attribuut na een waarde met een > erin", () => {
    const html = dia(PLAAT, { label: "Bron" }) + dia('<figure class="plaat" data-plaat="route" data-label="portaal > uitvraag" data-focus="9"></figure>', { label: "Kopie" });

    assert.deepEqual(controleer(html), ['Dia 2 (Kopie): data-focus noemt "9", maar de plaat heeft geen onderdeel met die stap']);
  });

  it("toetst elke plaat aan zijn eigen bron", () => {
    const ander = '<figure class="plaat" id="ander" data-label="Ander"><svg><g data-stap="7"></g></svg></figure>';
    const html = dia(PLAAT + ander, { label: "Bronnen" }) + dia(kopie('data-focus="7"'), { label: "Kopie" });

    assert.deepEqual(controleer(html), ['Dia 2 (Kopie): data-focus noemt "7", maar de plaat heeft geen onderdeel met die stap']);
  });

  it("controleert elke plaat in een dia, niet alleen de eerste", () => {
    const html = dia(PLAAT, { label: "Bron" }) + dia(kopie('data-focus="1"') + kopie('data-focus="9"'), { label: "Twee" });

    assert.deepEqual(controleer(html), ['Dia 2 (Twee): data-focus noemt "9", maar de plaat heeft geen onderdeel met die stap']);
  });

  it("controleert ook de eigen attributen van de bron", () => {
    assert.match(controleer(dia(PLAAT.replace('id="route"', 'id="route" data-focus="7"'))).join("\n"), /data-focus noemt "7"/);
  });

  it("meldt een bron die twee keer in de pagina staat", () => {
    assert.deepEqual(controleer(dia(PLAAT, { label: "Een" }) + dia(PLAAT, { label: "Twee" })), [
      'De plaat "route" staat meer dan eens in de pagina; een browser neemt de eerste',
    ]);
  });

  it("toetst een kopie aan de eerste bron met hetzelfde id, zoals een browser", () => {
    const tweede = PLAAT.replace('data-stap="3"', 'data-stap="7"');
    const html = dia(PLAAT, { label: "Een" }) + dia(tweede, { label: "Twee" }) + dia(kopie('data-focus="7"'), { label: "Kopie" });

    assert.ok(controleer(html).includes('Dia 3 (Kopie): data-focus noemt "7", maar de plaat heeft geen onderdeel met die stap'));
  });

  it("leest de inhoud van een script niet als HTML", () => {
    const html = dia(`<script>const s = '<section class="slide">';</script>`, { label: "Met script" });

    assert.deepEqual(controleer(html), []);
  });

  it("meldt een bron zonder tekening", () => {
    const html = dia('<figure class="plaat" id="leeg" data-label="x"><img src="a.png" alt=""></figure>', { label: "Bron" });

    assert.deepEqual(controleer(html), ['De plaat "leeg" bevat geen <svg>: een dia die hem opvraagt, blijft leeg']);
  });

  it("telt een bron in commentaar niet mee", () => {
    const html = dia(`<!-- ${PLAAT} -->`, { label: "Bron" }) + dia(kopie(""), { label: "Kopie" });

    assert.deepEqual(controleer(html), ['Dia 2 (Kopie): de plaat "route" bestaat niet']);
  });

  for (const [tag, beschrijving] of [
    ['<figure data-plaat="route" data-label="x"></figure>', "een figure zonder klasse plaat"],
    ['<figure class="plat" data-plaat="route" data-label="x"></figure>', "een verschreven klasse"],
    ['<div class="plaat" data-plaat="route" data-label="x"></div>', "een div"],
  ]) {
    it(`meldt een verwijzing die net geen plaat is: ${beschrijving}`, () => {
      const problemen = controleer(dia(PLAAT, { label: "Bron" }) + dia(tag, { label: "Kopie" }));

      assert.equal(problemen.length, 1);
      assert.match(problemen[0], /met data-plaat="route" is geen <figure class="plaat">/);
    });
  }

  it("meldt een slide-plaat zonder plaat", () => {
    assert.deepEqual(controleer(dia(TOELICHTING, { klasse: "slide slide-plaat" })), ["Dia 1 (Een dia): een slide-plaat zonder plaat"]);
  });

  it("meldt een plaat zonder tekst voor een schermlezer, ook als die alleen spaties is", () => {
    for (const label of ["", ' data-label=" "']) {
      const html = dia(PLAAT, { label: "Bron" }) + dia(`<figure class="plaat" data-plaat="route"${label}></figure>`, { label: "Kopie" });

      assert.deepEqual(controleer(html), ["Dia 2 (Kopie): de plaat heeft geen data-label voor een schermlezer"]);
    }
  });

  it("laat een figure die geen plaat is met rust", () => {
    assert.deepEqual(controleer(dia('<figure class="photo"><img src="a.png" alt=""></figure>')), []);
  });

  for (const klasse of ["slide slide-plaat", "slide slide-beslispunt"]) {
    for (const [toelichting, beschrijving] of [["", "ontbrekende"], ['<aside class="notes">  </aside>', "lege"], ['<aside class="extra"><p>x</p></aside>', "verkeerde"]]) {
      it(`meldt een ${beschrijving} toelichting op een ${klasse.split(" ")[1]}`, () => {
        const inhoud = klasse.includes("beslispunt") ? `<ul class="opties">${optie(GEVOLG)}${optie(GEVOLG)}</ul>` : PLAAT;

        assert.deepEqual(controleer(dia(inhoud + toelichting, { klasse })), ["Dia 1 (Een dia): de toelichting (aside.notes) ontbreekt of is leeg"]);
      });
    }
  }

  it("accepteert een toelichting met meer klassen", () => {
    assert.deepEqual(controleer(dia(PLAAT + '<aside class="notes extra"><p>x</p></aside>', { klasse: "slide slide-plaat" })), []);
  });

  for (const aantal of [0, 1]) {
    it(`meldt een beslispunt met ${aantal} optie(s)`, () => {
      assert.deepEqual(controleer(beslispunt(Array(aantal).fill(optie(GEVOLG)))), [
        `Dia 1 (Een dia): een beslispunt heeft minstens twee opties nodig, hier ${aantal}`,
      ]);
    });
  }

  it("meldt een beslispunt zonder lijst met opties", () => {
    assert.deepEqual(controleer(dia(`<ul>${optie(GEVOLG)}${optie(GEVOLG)}</ul>${TOELICHTING}`, { klasse: "slide slide-beslispunt" })), [
      "Dia 1 (Een dia): een beslispunt heeft precies één lijst met opties (ul.opties) nodig, hier 0",
    ]);
  });

  for (const plek of [0, 1, 2]) {
    it(`meldt precies de optie die geen gevolgen noemt (optie ${plek + 1} van 3)`, () => {
      const opties = [optie(GEVOLG), optie(GEVOLG), optie(GEVOLG)];

      opties[plek] = optie("");
      assert.deepEqual(controleer(beslispunt(opties)), [`Dia 1 (Een dia): optie ${plek + 1} noemt geen gevolgen`]);
    });
  }

  it("telt gevolgen in de toelichting niet mee voor de laatste optie", () => {
    const problemen = controleer(beslispunt([optie(GEVOLG), optie("")], `<aside class="notes">${GEVOLG}</aside>`));

    assert.deepEqual(problemen, ["Dia 1 (Een dia): optie 2 noemt geen gevolgen"]);
  });

  for (const [gevolgen, beschrijving] of [['<ul class="gevolgen"></ul>', "een lege lijst"], ['<ul class="gevolgen"><li> </li></ul>', "een leeg punt"], ['<ul class="extra"><li>x</li></ul>', "een andere lijst"]]) {
    it(`telt ${beschrijving} niet als gevolgen`, () => {
      assert.deepEqual(controleer(beslispunt([optie(gevolgen), optie(GEVOLG)])), ["Dia 1 (Een dia): optie 1 noemt geen gevolgen"]);
    });
  }

  it("meldt een beslispunt met twee lijsten met opties", () => {
    const html = dia(`<ul class="opties">${optie(GEVOLG)}${optie(GEVOLG)}</ul><ul class="opties">${optie(GEVOLG)}</ul>${TOELICHTING}`, { klasse: "slide slide-beslispunt" });

    assert.deepEqual(controleer(html), ["Dia 1 (Een dia): een beslispunt heeft precies één lijst met opties (ul.opties) nodig, hier 2"]);
  });

  it("telt een optie buiten de lijst met opties niet mee", () => {
    const html = beslispunt([optie(GEVOLG), optie(GEVOLG)], `<aside class="notes"><ul>${optie("")}</ul></aside>`);

    assert.deepEqual(controleer(html), []);
  });

  it("telt een li met klasse optie-kop niet als optie", () => {
    const html = beslispunt([optie(GEVOLG), '<li class="optie-kop">Kop</li>', optie(GEVOLG)]);

    assert.deepEqual(controleer(html), []);
  });

  it("meldt alle problemen van een pagina, niet alleen het eerste", () => {
    const html = dia("", { label: null }) + beslispunt([optie("")]).replace("Een dia", "Punt");

    assert.deepEqual(controleer(html), [
      "Dia 1: geen aria-label",
      "Dia 2 (Punt): een beslispunt heeft minstens twee opties nodig, hier 1",
      "Dia 2 (Punt): optie 1 noemt geen gevolgen",
    ]);
  });
});

const presentaties = readdirSync(HIER, { withFileTypes: true })
  .filter((item) => item.isDirectory() && existsSync(join(HIER, item.name, "index.html")))
  .map((item) => item.name);

describe("de presentaties in deze map", () => {
  it("er is minstens één presentatie", () => {
    assert.ok(presentaties.length > 0);
  });

  for (const naam of presentaties) {
    it(`${naam} is in orde`, () => {
      assert.deepEqual(controleer(readFileSync(join(HIER, naam, "index.html"), "utf8")), []);
    });
  }

  it("eherkenning-machtigingen heeft zeven beslispunten en drie situaties", () => {
    const html = readFileSync(join(HIER, "eherkenning-machtigingen", "index.html"), "utf8");

    assert.equal((html.match(/<section class="slide slide-beslispunt"/g) ?? []).length, 7);
    assert.deepEqual(
      [...html.matchAll(/<figure class="plaat" data-plaat="plaat-route" data-situatie="([a-z]+)"/g)].map((m) => m[1]),
      ["eigenaar", "medewerker", "intermediair"],
    );
  });
});

describe("controle.mjs op de opdrachtregel", () => {
  const draai = (script, ...args) => spawnSync(process.execPath, [script, ...args], { cwd: HIER, encoding: "utf8" });

  it("geeft 0 en 'in orde' bij een goede presentatie", () => {
    const uit = draai(join(HIER, "controle.mjs"), "eherkenning-machtigingen");

    assert.equal(uit.status, 0, uit.stderr);
    assert.match(uit.stdout, /in orde/);
  });

  it("geeft 2 zonder argument", () => {
    assert.equal(draai(join(HIER, "controle.mjs")).status, 2);
  });

  it("geeft 1 bij een kapotte presentatie, ook via een symbolische link naar het script", () => {
    const map = mkdtempSync(join(tmpdir(), "controle-cli-"));

    try {
      mkdirSync(join(map, "kapot"));
      writeFileSync(join(map, "kapot", "index.html"), "<p>geen dia</p>");
      symlinkSync(join(HIER, "controle.mjs"), join(map, "link.mjs"));

      const direct = draai(join(HIER, "controle.mjs"), join(map, "kapot"));
      const viaLink = draai(join(map, "link.mjs"), join(map, "kapot"));

      assert.equal(direct.status, 1);
      assert.match(direct.stderr, /Geen enkele dia/);
      assert.equal(viaLink.status, 1);
      assert.match(viaLink.stderr, /Geen enkele dia/);
    } finally {
      rmSync(map, { recursive: true, force: true });
    }
  });

  it("geeft 1 bij een map zonder index.html", () => {
    const uit = draai(join(HIER, "controle.mjs"), "bestaat-niet");

    assert.equal(uit.status, 1);
    assert.match(uit.stderr, /niet te lezen/);
  });
});
