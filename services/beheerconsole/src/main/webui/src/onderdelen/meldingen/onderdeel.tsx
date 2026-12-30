import type { Onderdeel } from "../../shell/onderdeel";
import { MeldingenPagina } from "./MeldingenPagina";
import { haalMeldingenMetNamen } from "./api";
import { type HaalNamen, onthoudNamen } from "./namen";
import { haalStand } from "./oordeel";

/** [haalNamen] verschilt per portaal: het stelselportaal kent elke organisatie, een magazijnportaal alleen zijn eigen. */
export const meldingen = (haalNamen: HaalNamen): Onderdeel => {
  const namen = onthoudNamen(haalNamen);
  const haal = () => haalMeldingenMetNamen(namen);

  return {
    naam: "meldingen",
    schermen: [
      { pad: "/meldingen", rol: "meekijker", menutekst: "Meldingen", icoon: "bell", inhoud: <MeldingenPagina haal={haal} />, stand: { haal: () => haalStand(haal) } },
    ],
  };
};
