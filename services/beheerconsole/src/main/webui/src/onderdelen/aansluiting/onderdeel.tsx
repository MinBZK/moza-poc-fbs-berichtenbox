import type { Onderdeel } from "../../shell/onderdeel";
import { AansluitingPagina } from "./AansluitingPagina";

export const aansluiting: Onderdeel = {
  naam: "aansluiting",
  schermen: [
    { pad: "/aansluiting", rol: "meekijker", menutekst: "Aansluiting", icoon: "plug-connected", inhoud: <AansluitingPagina /> },
  ],
};
