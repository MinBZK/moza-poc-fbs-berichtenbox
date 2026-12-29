import type { Onderdeel } from "../../shell/onderdeel";
import { AansluitingPagina } from "./AansluitingPagina";
import { haalStand } from "./oordeel";

export const aansluiting: Onderdeel = {
  naam: "aansluiting",
  schermen: [
    {
      pad: "/aansluiting",
      rol: "meekijker",
      menutekst: "Aansluiting",
      icoon: "plug-connected",
      inhoud: <AansluitingPagina />,
      // Elke keer lezen het portaal de certificaten en de FSC-manager de contracten opnieuw.
      stand: { haal: haalStand, eenmalig: true },
    },
  ],
};
