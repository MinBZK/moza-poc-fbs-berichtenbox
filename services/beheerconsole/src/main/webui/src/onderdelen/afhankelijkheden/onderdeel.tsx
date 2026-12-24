import type { Onderdeel } from "../../shell/onderdeel";
import { AfhankelijkhedenPagina } from "./AfhankelijkhedenPagina";

export const afhankelijkheden: Onderdeel = {
  naam: "afhankelijkheden",
  schermen: [
    {
      pad: "/afhankelijkheden",
      rol: "meekijker",
      menutekst: "Afhankelijkheden",
      icoon: "centralized-network",
      inhoud: <AfhankelijkhedenPagina />,
    },
  ],
};
