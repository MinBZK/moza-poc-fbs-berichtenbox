import type { Onderdeel } from "../../shell/onderdeel";
import { HandelingenPagina } from "./HandelingenPagina";

export const handelingen: Onderdeel = {
  naam: "handelingen",
  schermen: [
    { pad: "/handelingen", rol: ["beheerder", "logboekinzage"], menutekst: "Handelingen", icoon: "person", inhoud: <HandelingenPagina /> },
  ],
};
