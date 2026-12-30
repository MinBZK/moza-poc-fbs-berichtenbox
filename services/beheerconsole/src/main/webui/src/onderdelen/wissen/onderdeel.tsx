import type { Onderdeel } from "../../shell/onderdeel";
import { WissenPagina } from "./WissenPagina";
import { haalStand } from "./oordeel";

export const wissen: Onderdeel = {
  naam: "wissen",
  schermen: [{ pad: "/wissen", rol: "meekijker", menutekst: "Controle op wissen", icoon: "check-list", inhoud: <WissenPagina />, stand: { haal: haalStand } }],
};
