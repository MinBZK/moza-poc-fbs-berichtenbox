import type { Onderdeel } from "../../shell/onderdeel";
import { LogboekPagina } from "./LogboekPagina";
import { haalStand } from "./oordeel";

export const logboek: Onderdeel = {
  naam: "logboek",
  schermen: [{ pad: "/logboek", rol: "meekijker", menutekst: "Werklijst logboek", icoon: "book", inhoud: <LogboekPagina />, stand: { haal: haalStand } }],
};
