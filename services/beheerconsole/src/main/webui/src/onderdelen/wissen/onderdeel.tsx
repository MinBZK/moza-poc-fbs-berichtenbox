import type { Onderdeel } from "../../shell/onderdeel";
import { WissenPagina } from "./WissenPagina";

export const wissen: Onderdeel = {
  naam: "wissen",
  schermen: [{ pad: "/wissen", rol: "meekijker", menutekst: "Wissen", icoon: "trash", inhoud: <WissenPagina /> }],
};
