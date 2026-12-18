import type { Onderdeel } from "../../shell/onderdeel";
import { StelselStartPagina } from "./StelselStartPagina";

export const stelselStart: Onderdeel = {
  naam: "start",
  schermen: [{ pad: "/", rol: "meekijker", menutekst: "Start", icoon: "house", inhoud: <StelselStartPagina /> }],
};
