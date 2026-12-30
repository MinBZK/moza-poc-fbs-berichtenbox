import type { Onderdeel } from "../../shell/onderdeel";
import { MeldingenPagina } from "./MeldingenPagina";
import { haalStand } from "./oordeel";

export const meldingen: Onderdeel = {
  naam: "meldingen",
  schermen: [{ pad: "/meldingen", rol: "meekijker", menutekst: "Meldingen", icoon: "bell", inhoud: <MeldingenPagina />, stand: { haal: haalStand } }],
};
