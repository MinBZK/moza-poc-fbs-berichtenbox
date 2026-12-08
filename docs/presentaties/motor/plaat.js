// Zet één getekende plaat in elke dia die erom vraagt, en licht per dia uit wat daar aan de orde is.
// Draait vóór nldd-deck.js: die maakt de pagina pas zichtbaar als hij klaar is, en dan staan de
// platen er al.
//
// De bron is een <figure class="plaat" id="..."> met de SVG erin. Een dia vraagt hem op met
// <figure class="plaat" data-plaat="<id>">. Op elke figure, ook op de bron:
//   data-focus="1 2"          alleen onderdelen met een van deze waarden in data-stap blijven helder
//   data-situatie="eigenaar"  toont de onderdelen die data-situatie="eigenaar" noemen
//                             (zonder dit attribuut: de onderdelen met "algemeen")
//   data-markering="B1 B2"    toont de markeringen met deze waarden in data-markering
//                             ("alle" toont ze allemaal; zonder dit attribuut geen)
//   data-label="..."          de beschrijving voor een schermlezer
//
// De tekening zelf is voor een schermlezer verborgen: ze bevat ook de tekst van de varianten die
// op deze dia niet getoond worden. De beschrijving staat in een onzichtbaar bijschrift.

(() => {
  const woorden = (waarde) => (waarde ?? "").split(/\s+/).filter(Boolean);
  const raakt = (eigen, gevraagd) => eigen.some((woord) => gevraagd.includes(woord));

  // Een fout die alleen in de console staat, ziet niemand die de presentatie bekijkt.
  function toonFout(figure, melding) {
    console.error(melding);
    figure.replaceChildren(Object.assign(document.createElement("p"), { className: "plaat-fout", textContent: melding }));
  }

  function stelIn(figure) {
    const svg = figure.querySelector("svg");

    if (!svg) {
      toonFout(figure, "Deze plaat heeft geen tekening.");

      return;
    }

    const focus = woorden(figure.dataset.focus);
    const situatie = figure.dataset.situatie ?? "algemeen";
    const markering = woorden(figure.dataset.markering);

    for (const onderdeel of svg.querySelectorAll("[data-stap]")) {
      onderdeel.classList.toggle("is-uit", focus.length > 0 && !raakt(woorden(onderdeel.dataset.stap), focus));
    }

    for (const onderdeel of svg.querySelectorAll("[data-situatie]")) {
      onderdeel.toggleAttribute("hidden", !woorden(onderdeel.dataset.situatie).includes(situatie));
    }

    for (const onderdeel of svg.querySelectorAll("[data-markering]")) {
      const zichtbaar = markering.includes("alle") || raakt(woorden(onderdeel.dataset.markering), markering);

      onderdeel.toggleAttribute("hidden", !zichtbaar);
    }

    svg.removeAttribute("role");
    svg.removeAttribute("aria-label");
    svg.setAttribute("aria-hidden", "true");
    svg.setAttribute("focusable", "false");
    figure.querySelector(":scope > figcaption.plaat-beschrijving")?.remove();

    if (figure.dataset.label) {
      figure.append(Object.assign(document.createElement("figcaption"), { className: "plaat-beschrijving", textContent: figure.dataset.label }));
    }
  }

  const bronnen = new Map();

  for (const figure of document.querySelectorAll("figure.plaat[data-plaat]")) {
    const id = figure.dataset.plaat;

    if (!bronnen.has(id)) bronnen.set(id, document.getElementById(id)?.querySelector("svg") ?? null);

    const bron = bronnen.get(id);

    if (!bron) {
      toonFout(figure, `De plaat "${id}" ontbreekt.`);
      continue;
    }

    figure.replaceChildren(bron.cloneNode(true));
    stelIn(figure);
  }

  // De bronnen als laatste: de kopieën hierboven moeten van de onbewerkte plaat komen.
  for (const figure of document.querySelectorAll("figure.plaat[id]")) stelIn(figure);
})();
