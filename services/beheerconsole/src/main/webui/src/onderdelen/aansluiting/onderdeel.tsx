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
      // Bij elke keer ophalen leest het portaal de certificaten opnieuw en bevraagt het de FSC-manager.
      stand: { haal: haalStand, hoogstensElkeMinuten: 5 },
    },
  ],
};
