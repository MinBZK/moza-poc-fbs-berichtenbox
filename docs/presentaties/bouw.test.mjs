import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { afterEach, beforeEach, describe, it } from "node:test";
import { fileURLToPath } from "node:url";

import { BouwFout, eisZelfstandig, inpakken, stylesheet } from "./bouw.mjs";

const HIER = fileURLToPath(new URL(".", import.meta.url));

let map;

beforeEach(() => {
  map = mkdtempSync(join(tmpdir(), "bouw-test-"));
});

afterEach(() => {
  rmSync(map, { recursive: true, force: true });
});

function bestand(naam, inhoud) {
  const pad = join(map, naam);

  mkdirSync(dirname(pad), { recursive: true });
  writeFileSync(pad, inhoud);

  return pad;
}

const base64 = (tekst) => Buffer.from(tekst).toString("base64");
const isBouwFout = (patroon) => (fout) => fout instanceof BouwFout && patroon.test(fout.message);

describe("stylesheet", () => {
  it("laat een stylesheet zonder verwijzingen ongemoeid", () => {
    assert.equal(stylesheet(bestand("a.css", "p { color: red; }"), "test"), "p { color: red; }");
  });

  it("vervangt een lokaal lettertype door een data-URI", () => {
    bestand("fonts/x.woff2", "FONT");
    const pad = bestand("css/a.css", "@font-face { src: url('../fonts/x.woff2') format('woff2'); }");

    assert.equal(stylesheet(pad, "test"), `@font-face { src: url(data:font/woff2;base64,${base64("FONT")}) format('woff2'); }`);
  });

  it("vervangt elke verwijzing afzonderlijk, ook met een query erachter, en in hoofdletters", () => {
    bestand("a.png", "A");
    bestand("b.svg", "B");
    const pad = bestand("a.css", 'i { background: URL(a.png?v=1); } b { background: url( "b.svg" ); }');

    assert.equal(
      stylesheet(pad, "test"),
      `i { background: url(data:image/png;base64,${base64("A")}); } b { background: url(data:image/svg+xml;base64,${base64("B")}); }`,
    );
  });

  for (const verwijzing of ["data:image/png;base64,AAAA", "#verloop", '"data:image/png;base64,AAAA"']) {
    it(`laat ${verwijzing.slice(0, 12)} staan`, () => {
      const css = `i { background: url(${verwijzing}); }`;

      assert.equal(stylesheet(bestand("a.css", css), "test"), css);
    });
  }

  for (const verwijzing of ["https://voorbeeld.nl/a.woff2", "http://voorbeeld.nl/a.woff2", "//voorbeeld.nl/a.woff2"]) {
    it(`faalt op een lettertype van een ander adres (${verwijzing.slice(0, 7)})`, () => {
      assert.throws(() => stylesheet(bestand("a.css", `@font-face { src: url(${verwijzing}); }`), "test"), isBouwFout(/ander adres/));
    });
  }

  it("faalt op een verwijzing naar een deel van een bestand", () => {
    bestand("a.svg", "S");

    assert.throws(() => stylesheet(bestand("a.css", "i { background: url(a.svg#icoon); }"), "test"), isBouwFout(/deel van een bestand/));
  });

  it("negeert een verwijzing in commentaar", () => {
    assert.equal(stylesheet(bestand("a.css", "/* url(weg.woff2) @import 'weg.css'; */p {}"), "test"), "p {}");
  });

  it("haalt een BOM weg", () => {
    assert.equal(stylesheet(bestand("a.css", "\uFEFFp {}"), "test"), "p {}");
  });

  for (const vorm of ['@import "./b.css";', "@import './b.css';", '@import url("./b.css");', "@import url(./b.css);", '@IMPORT  "./b.css" ;']) {
    it(`zet de inhoud van een @import op de plek van de regel: ${vorm}`, () => {
      bestand("b.css", "b {}");

      assert.equal(stylesheet(bestand("a.css", `${vorm}\na {}`), "test"), "b {}\na {}");
    });
  }

  it("lost geneste imports op, elk vanuit de map van het eigen bestand", () => {
    bestand("thema/f.woff2", "F");
    bestand("thema/c.css", "@font-face { src: url(f.woff2); }");
    bestand("thema/b.css", '@import "./c.css";\nb {}');

    assert.equal(stylesheet(bestand("a.css", "@import url('thema/b.css');\na {}"), "test"), `@font-face { src: url(data:font/woff2;base64,${base64("F")}); }\nb {}\na {}`);
  });

  for (const vorm of ['@import "b.css" screen;', '@import url(b.css) print;', '@import "b.css" layer(basis);']) {
    it(`faalt op een @import met een voorwaarde: ${vorm}`, () => {
      bestand("b.css", "b {}");

      assert.throws(() => stylesheet(bestand("a.css", vorm), "test"), isBouwFout(/met een voorwaarde/));
    });
  }

  it("faalt op een lettertype dat ontbreekt, en noemt beide bestanden", () => {
    const pad = bestand("a.css", "@font-face { src: url(weg.woff2); }");

    assert.throws(() => stylesheet(pad, "test"), (fout) => fout instanceof BouwFout && fout.message.includes("weg.woff2") && fout.message.includes("a.css"));
  });

  it("faalt op een @import die ontbreekt", () => {
    assert.throws(() => stylesheet(bestand("a.css", '@import "./weg.css";'), "test"), isBouwFout(/Bestand niet gevonden: .*weg\.css/));
  });

  it("faalt op een @import van een ander adres", () => {
    assert.throws(() => stylesheet(bestand("a.css", '@import "https://voorbeeld.nl/a.css";'), "test"), isBouwFout(/ander adres/));
  });

  for (const [extensie, type] of [[".woff", "font/woff"], [".jpg", "image/jpeg"], [".PNG", "image/png"], [".webp", "image/webp"]]) {
    it(`kent het bestandstype ${extensie}`, () => {
      bestand(`a${extensie}`, "X");

      assert.equal(stylesheet(bestand("a.css", `i { background: url(a${extensie}); }`), "test"), `i { background: url(data:${type};base64,${base64("X")}); }`);
    });
  }

  it("faalt op een bestandstype dat het niet kent", () => {
    bestand("a.exe", "X");

    assert.throws(() => stylesheet(bestand("a.css", "i { background: url(a.exe); }"), "test"), isBouwFout(/Onbekend bestandstype/));
  });

  it("faalt op stylesheets die elkaar importeren", () => {
    bestand("b.css", '@import "./a.css";');

    assert.throws(() => stylesheet(bestand("a.css", '@import "./b.css";'), "test"), isBouwFout(/in een kring/));
  });

  it("staat toe dat twee stylesheets hetzelfde bestand importeren", () => {
    bestand("gedeeld.css", "g {}");
    bestand("b.css", '@import "./gedeeld.css";');

    assert.equal(stylesheet(bestand("a.css", '@import "./gedeeld.css";\n@import "./b.css";'), "test"), "g {}\ng {}");
  });

  it("faalt op de tekst </style> in opmaak", () => {
    assert.throws(() => stylesheet(bestand("a.css", 'i::after { content: "</style>"; }'), "test"), isBouwFout(/<\/style>/));
  });
});

describe("inpakken", () => {
  it("laat een pagina zonder verwijzingen ongemoeid, ook met links naar buiten", () => {
    const html = '<p>Tekst met een <a href="https://voorbeeld.nl">link</a>, <a href="/elders">nog een</a> en <svg><use href="#x"/></svg>.</p>';

    assert.equal(inpakken(html, map), html);
  });

  it("zet één stylesheet in de pagina", () => {
    bestand("a.css", "p {}");

    assert.equal(inpakken('<link rel="stylesheet" href="a.css">', map), "<style>p {}</style>");
  });

  it("zet meerdere stylesheets in de pagina, in volgorde, ook uit een bovenliggende map en in elke notatie", () => {
    const pagina = join(map, "deck");

    bestand("motor/a.css", "a {}");
    bestand("deck/b.css", "b {}");
    bestand("deck/c.css", "c {}");

    assert.equal(
      inpakken('<link rel="stylesheet" href="../motor/a.css">\n<link href=b.css rel=stylesheet>\n<LINK REL=\'Stylesheet\' HREF=\'c.css\'>', pagina),
      "<style>a {}</style>\n<style>b {}</style>\n<style>c {}</style>",
    );
  });

  it("houdt de media van een stylesheet", () => {
    bestand("a.css", "p {}");

    assert.equal(inpakken('<link rel="stylesheet" href="a.css" media="print">', map), '<style media="print">p {}</style>');
  });

  for (const rel of ["alternate stylesheet", "preload stylesheet"]) {
    it(`faalt op rel="${rel}"`, () => {
      bestand("a.css", "p {}");

      assert.throws(() => inpakken(`<link rel="${rel}" href="a.css">`, map), isBouwFout(/kan niet mee/));
    });
  }

  it("pakt een eigen <style>-blok in", () => {
    bestand("a.png", "A");

    assert.equal(inpakken("<style>i { background: url(a.png); }</style>", map), `<style>i { background: url(data:image/png;base64,${base64("A")}); }</style>`);
  });

  for (const [vorm, html] of [
    ["direct", '<script type="text/javascript" src="a.js"></script>'],
    ["met witruimte", '<script type="text/javascript" src="a.js"> \n</script>'],
    ["in hoofdletters", "<SCRIPT type='text/javascript' SRC='a.js'></SCRIPT>"],
  ]) {
    it(`zet een script in de pagina en houdt de andere attributen (${vorm})`, () => {
      bestand("a.js", "let a = 1;");

      assert.match(inpakken(html, map), /^<script type=["']text\/javascript["']>let a = 1;<\/script>$/i);
    });
  }

  for (const vorm of ["></script>", "> </script>", ">\n</script >"]) {
    it(`faalt op een extern script, ook met ${JSON.stringify(vorm)}`, () => {
      assert.throws(() => inpakken(`<script src="https://voorbeeld.nl/a.js"${vorm}`, map), isBouwFout(/ander adres/));
    });

    it(`faalt op een script dat ontbreekt, ook met ${JSON.stringify(vorm)}`, () => {
      assert.throws(() => inpakken(`<script src="weg.js"${vorm}`, map), isBouwFout(/Bestand niet gevonden/));
    });
  }

  for (const attribuut of ["defer", "async", 'type="module"']) {
    it(`faalt op een script met ${attribuut}`, () => {
      bestand("a.js", "x");

      assert.throws(() => inpakken(`<script ${attribuut} src="a.js"></script>`, map), isBouwFout(/kan niet mee/));
    });
  }

  it("faalt op een script met src én eigen inhoud", () => {
    bestand("a.js", "x");

    assert.throws(() => inpakken('<script src="a.js">let b;</script>', map), isBouwFout(/eigen inhoud/));
  });

  it("laat een script met eigen inhoud staan, ook als daar tags in staan", () => {
    const html = '<script>document.documentElement.classList.add("js"); const t = \'<img src="weg.png">\';</script>';

    assert.equal(inpakken(html, map), html);
  });

  it("voorkomt dat de tekst </script> in een script het element sluit", () => {
    bestand("a.js", 'const s = "</script><p>";');

    assert.equal(inpakken('<script src="a.js"></script>', map), '<script>const s = "<\\/script><p>";</script>');
  });

  it("faalt op een script met de tekst <!-- en <script", () => {
    bestand("a.js", 'const a = "<!--"; const b = "<script>";');

    assert.throws(() => inpakken('<script src="a.js"></script>', map), isBouwFout(/<!-- en <script/));
  });

  it("raakt HTML die als tekst in een ingepakt script staat niet aan", () => {
    bestand("a.js", 'el.innerHTML = \'<img src="weg.png"><link rel="stylesheet" href="weg.css">\';');

    assert.equal(inpakken('<script src="a.js"></script>', map), '<script>el.innerHTML = \'<img src="weg.png"><link rel="stylesheet" href="weg.css">\';</script>');
  });

  for (const [vorm, html] of [
    ["dubbele aanhalingstekens", '<img alt="Plaat" src="a.png" width="10">'],
    ["enkele aanhalingstekens", "<img alt='Plaat' src='a.png' width='10'>"],
    ["een > in de alt-tekst", '<img alt="portaal > uitvraag" src="a.png" width="10">'],
  ]) {
    it(`zet een afbeelding in de pagina en houdt de alt-tekst (${vorm})`, () => {
      bestand("a.png", "PNG");

      const uit = inpakken(html, map);

      assert.ok(uit.includes(`"data:image/png;base64,${base64("PNG")}"`), uit);
      assert.match(uit, /width=["']10["']>$/);
    });
  }

  it("verwart data-src niet met src", () => {
    bestand("a.png", "A");
    bestand("lui.png", "L");

    assert.equal(inpakken('<img data-src="lui.png" src="a.png" alt="">', map), `<img data-src="lui.png" src="data:image/png;base64,${base64("A")}" alt="">`);
  });

  it("laat een afbeelding die al een data-URI is staan", () => {
    const html = '<img src="data:image/png;base64,AAAA" alt="">';

    assert.equal(inpakken(html, map), html);
  });

  it("negeert een verwijzing in HTML-commentaar", () => {
    const html = '<!-- <img src="weg.png"> --><p>x</p>';

    assert.equal(inpakken(html, map), html);
  });

  for (const [soort, html] of [
    ["stylesheet", '<link rel="stylesheet" href="weg.css">'],
    ["afbeelding", '<img src="weg.png" alt="">'],
  ]) {
    it(`faalt op een ${soort} die ontbreekt`, () => {
      assert.throws(() => inpakken(html, map), isBouwFout(/Bestand niet gevonden: .*weg\./));
    });
  }

  it("faalt op een verwijzing vanaf de root", () => {
    assert.throws(() => inpakken('<script src="/js/a.js"></script>', map), isBouwFout(/vanaf de root/));
  });

  it("faalt op een stylesheet zonder href", () => {
    assert.throws(() => inpakken('<link rel="stylesheet">', map), isBouwFout(/zonder href/));
  });

  for (const [soort, html] of [
    ["stylesheet", '<link rel="stylesheet" href="https://voorbeeld.nl/a.css">'],
    ["afbeelding", '<img src="//voorbeeld.nl/a.png" alt="">'],
  ]) {
    it(`faalt op een ${soort} van een ander adres`, () => {
      assert.throws(() => inpakken(html, map), isBouwFout(/ander adres/));
    });
  }

  for (const html of [
    '<link rel="icon" href="favicon.png">',
    '<link rel="preload" as="font" href="https://voorbeeld.nl/a.woff2">',
    '<img src="a.png" srcset="b.png 2x" alt="">',
    '<video poster="weg.png"><source src="weg.mp4"></video>',
    '<iframe src="https://voorbeeld.nl"></iframe>',
    '<object data="weg.svg"></object>',
    '<svg><image href="weg.png"/><use href="weg.svg#icoon"/></svg>',
    '<p style="background: url(https://voorbeeld.nl/a.png)">x</p>',
    '<p style="background-image: image-set(\'a.png\' 1x)">x</p>',
  ]) {
    it(`faalt op wat het inpakken niet kent: ${html.slice(0, 50)}`, () => {
      bestand("a.png", "A");

      assert.throws(() => inpakken(html, map), isBouwFout(/wijst nog naar buiten/));
    });
  }
});

describe("eisZelfstandig", () => {
  it("laat een zelfstandige pagina door", () => {
    assert.doesNotThrow(() => eisZelfstandig('<a href="https://x.nl">x</a><img src="data:image/png;base64,AA"><style>i{background:url("data:x")}</style><svg><use href="#a"/></svg>'));
  });

  it("noemt elke verwijzing die nog naar buiten wijst, één keer", () => {
    assert.throws(
      () => eisZelfstandig('<img src="a.png"><img src="a.png"><link rel="icon" href="b.png">'),
      (fout) => fout instanceof BouwFout && fout.message.endsWith(': <img src="a.png">, <link href="b.png">'),
    );
  });
});

describe("bouw.mjs op de opdrachtregel", () => {
  const draai = (...args) => spawnSync(process.execPath, [join(HIER, "bouw.mjs"), ...args], { cwd: HIER, encoding: "utf8" });

  it("geeft 2 zonder argument", () => {
    assert.equal(draai().status, 2);
  });

  it("schrijft naar de naam van de map, ook met een schuine streep erachter", () => {
    bestand("deck/index.html", "<p>x</p>");

    const uit = draai(join(map, "deck") + "/");
    const doel = join(HIER, "_uit", "deck.html");

    try {
      assert.equal(uit.status, 0, uit.stderr);
      assert.equal(readFileSync(doel, "utf8"), "<p>x</p>");
    } finally {
      rmSync(doel, { force: true });
    }
  });

  it("geeft 1 bij een fout in de invoer, en ruimt een oude uitvoer op", () => {
    bestand("deck/index.html", '<img src="weg.png" alt="">');
    const doel = bestand("oud.html", "vorige versie");

    const uit = draai(join(map, "deck"), doel);

    assert.equal(uit.status, 1);
    assert.match(uit.stderr, /Bouwen mislukt: Bestand niet gevonden/);
    assert.equal(existsSync(doel), false);
  });
});
