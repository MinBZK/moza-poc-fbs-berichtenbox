import type { Onderdeel } from "../../shell/onderdeel";
import { LogboekPagina } from "./LogboekPagina";

export const logboek: Onderdeel = {
  naam: "logboek",
  schermen: [{ pad: "/logboek", rol: "meekijker", menutekst: "Werklijst logboek", icoon: "book", inhoud: <LogboekPagina /> }],
};
