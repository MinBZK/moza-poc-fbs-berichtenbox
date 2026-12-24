import type { Onderdeel } from "../../shell/onderdeel";
import { AanleverenPagina } from "./AanleverenPagina";

export const aanleveren: Onderdeel = {
  naam: "aanleveren",
  schermen: [
    { pad: "/aanleveren", rol: "beheerder", menutekst: "Bericht aanleveren", icoon: "envelope", inhoud: <AanleverenPagina /> },
  ],
};
