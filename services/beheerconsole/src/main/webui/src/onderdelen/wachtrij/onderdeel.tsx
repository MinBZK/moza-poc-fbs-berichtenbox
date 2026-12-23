import type { Onderdeel } from "../../shell/onderdeel";
import { WachtrijPagina } from "./WachtrijPagina";

export const wachtrij: Onderdeel = {
  naam: "wachtrij",
  schermen: [{ pad: "/wachtrij", rol: "meekijker", menutekst: "Wachtrij", icoon: "clock", inhoud: <WachtrijPagina /> }],
};
