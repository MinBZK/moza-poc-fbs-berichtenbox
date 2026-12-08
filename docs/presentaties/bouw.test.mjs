import assert from "node:assert/strict";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { afterEach, beforeEach, describe, it } from "node:test";

import { inpakken, stylesheet } from "./bouw.mjs";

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

describe("stylesheet", () => {
  it("laat een stylesheet zonder verwijzingen ongemoeid", () => {
    const pad = bestand("a.css", "p { color: red; }");

    assert.equal(stylesheet(pad, "test"), "p { color: red; }");
  });

  it("vervangt een lokaal lettertype door een data-URI", () => {
    bestand("fonts/x.woff2", "FONT");
    const pad = bestand("css/a.css", "@font-face { src: url('../fonts/x.woff2') format('woff2'); }");

    assert.equal(
      stylesheet(pad, "test"),
      `@font-face { src: url(data:font/woff2;base64,${base64("FONT")}) format('woff2'); }`,
    );
  });

  it("vervangt elke verwijzing afzonderlijk, ook met een query erachter", () => {
    bestand("a.png", "A");
    bestand("b.svg", "B");
    const pad = bestand("a.css", 'i { background: url(a.png?v=1); } b { background: url("b.svg"); }');

    assert.equal(
      stylesheet(pad, "test"),
      `i { background: url(data:image/png;base64,${base64("A")}); } b { background: url(data:image/svg+xml;base64,${base64("B")}); }`,
    );
  });

  for (const verwijzing of ["data:image/png;base64,AAAA", "#verloop"]) {
    it(`laat ${verwijzing.slice(0, 12)} staan`, () => {
      const css = `i { background: url(${verwijzing}); }`;

      assert.equal(stylesheet(bestand("a.css", css), "test"), css);
    });
  }

  for (const verwijzing of ["https://voorbeeld.nl/a.woff2", "http://voorbeeld.nl/a.woff2", "//voorbeeld.nl/a.woff2"]) {
    it(`faalt op een lettertype van een ander adres (${verwijzing.slice(0, 7)})`, () => {
      const pad = bestand("a.css", `@font-face { src: url(${verwijzing}); }`);

      assert.throws(() => stylesheet(pad, "test"), /ander adres/);
    });
  }

  it("faalt op een @import van een ander adres", () => {
    const pad = bestand("a.css", '@import "https://voorbeeld.nl/a.css";');

    assert.throws(() => stylesheet(pad, "test"), /ander adres/);
  });

  it("zet de inhoud van een @import op de plek van de regel, ook genest", () => {
    bestand("c.css", "c {}");
    bestand("b.css", '@import "./c.css";\nb {}');
    const pad = bestand("a.css", '@import "./b.css";\na {}');

    assert.equal(stylesheet(pad, "test"), "c {}\nb {}\na {}");
  });

  it("lost een verwijzing in een geïmporteerd bestand op vanuit de map van dat bestand", () => {
    bestand("thema/f.woff2", "F");
    bestand("thema/b.css", "@font-face { src: url(f.woff2); }");
    const pad = bestand("a.css", "@import url('thema/b.css');");

    assert.equal(stylesheet(pad, "test"), `@font-face { src: url(data:font/woff2;base64,${base64("F")}); }`);
  });

  it("faalt op een lettertype dat ontbreekt, en noemt beide bestanden", () => {
    const pad = bestand("a.css", "@font-face { src: url(weg.woff2); }");

    assert.throws(() => stylesheet(pad, "test"), (fout) => fout.message.includes("weg.woff2") && fout.message.includes("a.css"));
  });

  it("faalt op een @import die ontbreekt", () => {
    const pad = bestand("a.css", '@import "./weg.css";');

    assert.throws(() => stylesheet(pad, "test"), /Bestand niet gevonden: .*weg\.css/);
  });

  it("faalt op een bestandstype dat het niet kent", () => {
    bestand("a.exe", "X");
    const pad = bestand("a.css", "i { background: url(a.exe); }");

    assert.throws(() => stylesheet(pad, "test"), /Onbekend bestandstype/);
  });

  it("faalt op stylesheets die elkaar importeren", () => {
    bestand("b.css", '@import "./a.css";');
    const pad = bestand("a.css", '@import "./b.css";');

    assert.throws(() => stylesheet(pad, "test"), /in een kring/);
  });

  it("staat toe dat twee stylesheets hetzelfde bestand importeren", () => {
    bestand("gedeeld.css", "g {}");
    bestand("b.css", '@import "./gedeeld.css";');
    const pad = bestand("a.css", '@import "./gedeeld.css";\n@import "./b.css";');

    assert.equal(stylesheet(pad, "test"), "g {}\ng {}");
  });
});

describe("inpakken", () => {
  it("laat een pagina zonder verwijzingen ongemoeid", () => {
    const html = '<p>Tekst met een <a href="https://voorbeeld.nl">link</a> en <a href="/elders">nog een</a>.</p>';

    assert.equal(inpakken(html, map), html);
  });

  it("zet één stylesheet in de pagina", () => {
    bestand("a.css", "p {}");

    assert.equal(inpakken('<link rel="stylesheet" href="a.css">', map), "<style>p {}</style>");
  });

  it("zet meerdere stylesheets in de pagina, in volgorde, ook uit een bovenliggende map", () => {
    const pagina = join(map, "deck");

    bestand("motor/a.css", "a {}");
    bestand("deck/b.css", "b {}");

    assert.equal(
      inpakken('<link rel="stylesheet" href="../motor/a.css">\n<link href=b.css rel=stylesheet>', pagina),
      "<style>a {}</style>\n<style>b {}</style>",
    );
  });

  it("zet een script in de pagina en houdt de andere attributen", () => {
    bestand("a.js", "let a = 1;");

    assert.equal(inpakken('<script defer src="a.js"></script>', map), "<script defer>let a = 1;</script>");
  });

  it("laat een script met eigen inhoud staan", () => {
    const html = '<script>document.documentElement.classList.add("js");</script>';

    assert.equal(inpakken(html, map), html);
  });

  it("voorkomt dat de tekst </script> in een script het element sluit", () => {
    bestand("a.js", 'const s = "</script><p>";');

    assert.equal(inpakken('<script src="a.js"></script>', map), '<script>const s = "<\\/script><p>";</script>');
  });

  it("raakt HTML die als tekst in een ingepakt script staat niet aan", () => {
    bestand("a.js", 'el.innerHTML = \'<img src="weg.png"><link rel="stylesheet" href="weg.css">\';');

    assert.equal(
      inpakken('<script src="a.js"></script>', map),
      '<script>el.innerHTML = \'<img src="weg.png"><link rel="stylesheet" href="weg.css">\';</script>',
    );
  });

  it("zet een afbeelding in de pagina en houdt de alt-tekst", () => {
    bestand("a.png", "PNG");

    assert.equal(
      inpakken('<img alt="Plaat" src="a.png" width="10">', map),
      `<img alt="Plaat" src="data:image/png;base64,${base64("PNG")}" width="10">`,
    );
  });

  it("laat een afbeelding die al een data-URI is staan", () => {
    const html = '<img src="data:image/png;base64,AAAA" alt="">';

    assert.equal(inpakken(html, map), html);
  });

  for (const [soort, html] of [
    ["stylesheet", '<link rel="stylesheet" href="weg.css">'],
    ["script", '<script src="weg.js"></script>'],
    ["afbeelding", '<img src="weg.png" alt="">'],
  ]) {
    it(`faalt op een ${soort} die ontbreekt`, () => {
      assert.throws(() => inpakken(html, map), /Bestand niet gevonden: .*weg\./);
    });
  }

  it("faalt op een verwijzing vanaf de root", () => {
    assert.throws(() => inpakken('<script src="/js/a.js"></script>', map), /vanaf de root/);
  });

  it("faalt op een stylesheet zonder href", () => {
    assert.throws(() => inpakken('<link rel="stylesheet">', map), /zonder href/);
  });

  for (const [soort, html] of [
    ["stylesheet", '<link rel="stylesheet" href="https://voorbeeld.nl/a.css">'],
    ["script", '<script src="https://voorbeeld.nl/a.js"></script>'],
    ["afbeelding", '<img src="//voorbeeld.nl/a.png" alt="">'],
  ]) {
    it(`faalt op een ${soort} van een ander adres`, () => {
      assert.throws(() => inpakken(html, map), /ander adres/);
    });
  }
});
