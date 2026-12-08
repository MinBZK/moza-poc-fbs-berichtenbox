// Zet één getekende plaat in elke dia die erom vraagt, en licht per dia uit wat daar aan de orde is.
// Moet vóór nldd-deck.js draaien: de sprekersweergave kopieert de dia's zoals ze dan zijn.
//
// De bron is een <figure class="plaat" id="..."> met de SVG erin. Een dia vraagt hem op met
// <figure class="plaat" data-plaat="<id>">. Op elke figure, ook op de bron:
//   data-focus="1 2"          alleen onderdelen met een van deze waarden in data-fase blijven helder
//   data-situatie="eigenaar"  toont de onderdelen die data-situatie="eigenaar" noemen
//                             (zonder dit attribuut: de onderdelen met "algemeen")
//   data-markering="B1 B2"    toont de markeringen met deze waarden in data-markering
//                             ("alle" toont ze allemaal; zonder dit attribuut geen)
//   data-label="..."          de tekst die een schermlezer bij de plaat voorleest

(() => {
  const woorden = (waarde) => (waarde ?? "").split(/\s+/).filter(Boolean);
  const raakt = (eigen, gevraagd) => eigen.some((woord) => gevraagd.includes(woord));

  function stelIn(figure) {
    const svg = figure.querySelector("svg");

    if (!svg) return;

    const focus = woorden(figure.dataset.focus);
    const situatie = figure.dataset.situatie ?? "algemeen";
    const markering = woorden(figure.dataset.markering);

    for (const onderdeel of svg.querySelectorAll("[data-fase]")) {
      onderdeel.classList.toggle("is-uit", focus.length > 0 && !raakt(woorden(onderdeel.dataset.fase), focus));
    }

    for (const onderdeel of svg.querySelectorAll("[data-situatie]")) {
      onderdeel.toggleAttribute("hidden", !woorden(onderdeel.dataset.situatie).includes(situatie));
    }

    for (const onderdeel of svg.querySelectorAll("[data-markering]")) {
      const zichtbaar = markering.includes("alle") || raakt(woorden(onderdeel.dataset.markering), markering);

      onderdeel.toggleAttribute("hidden", !zichtbaar);
    }

    if (figure.dataset.label) svg.setAttribute("aria-label", figure.dataset.label);
  }

  const bronnen = new Map();

  for (const figure of document.querySelectorAll("figure.plaat[data-plaat]")) {
    const id = figure.dataset.plaat;

    if (!bronnen.has(id)) bronnen.set(id, document.getElementById(id)?.querySelector("svg") ?? null);

    const bron = bronnen.get(id);

    if (!bron) {
      console.error(`Plaat "${id}" niet gevonden: deze dia blijft zonder plaat.`);
      continue;
    }

    figure.replaceChildren(bron.cloneNode(true));
    stelIn(figure);
  }

  // De bronnen als laatste: de kopieën hierboven moeten van de onbewerkte plaat komen.
  for (const figure of document.querySelectorAll("figure.plaat[id]")) stelIn(figure);
})();
