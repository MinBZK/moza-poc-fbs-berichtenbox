import type { Onderdeel } from "../../shell/onderdeel";
import { MeldingenPagina } from "./MeldingenPagina";

export const meldingen: Onderdeel = {
  naam: "meldingen",
  schermen: [{ pad: "/meldingen", menutekst: "Meldingen", icoon: "bell", inhoud: <MeldingenPagina /> }],
};
