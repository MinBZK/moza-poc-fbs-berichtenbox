import type { Onderdeel } from "../../shell/onderdeel";
import { WissenPagina } from "./WissenPagina";

export const wissen: Onderdeel = {
  naam: "wissen",
  schermen: [{ pad: "/wissen", rol: "meekijker", menutekst: "Controle op wissen", icoon: "check-list", inhoud: <WissenPagina /> }],
};
