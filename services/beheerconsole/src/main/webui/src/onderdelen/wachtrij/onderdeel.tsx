import type { Onderdeel } from "../../shell/onderdeel";
import { WachtrijPagina } from "./WachtrijPagina";
import { haalStand } from "./oordeel";

export const wachtrij: Onderdeel = {
  naam: "wachtrij",
  schermen: [{ pad: "/wachtrij", rol: "meekijker", menutekst: "Wachtrij", icoon: "clock", inhoud: <WachtrijPagina />, stand: { haal: haalStand } }],
};
