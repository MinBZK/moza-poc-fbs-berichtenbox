import type { Onderdeel } from "../../shell/onderdeel";
import { AfhankelijkhedenPagina } from "./AfhankelijkhedenPagina";
import { haalStand } from "./oordeel";

export const afhankelijkheden: Onderdeel = {
  naam: "afhankelijkheden",
  schermen: [
    {
      pad: "/afhankelijkheden",
      rol: "meekijker",
      menutekst: "Afhankelijkheden",
      icoon: "centralized-network",
      inhoud: <AfhankelijkhedenPagina />,
      stand: { haal: haalStand },
    },
  ],
};
