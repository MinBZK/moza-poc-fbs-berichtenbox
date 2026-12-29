import type { Onderdeel } from "../../shell/onderdeel";
import { StelselPagina } from "./StelselPagina";
import { haalStand } from "./oordeel";

export const stelsel: Onderdeel = {
  naam: "stelsel",
  schermen: [{ pad: "/stelsel", rol: "meekijker", menutekst: "Magazijnen", icoon: "file-box", inhoud: <StelselPagina />, stand: { haal: haalStand } }],
};
