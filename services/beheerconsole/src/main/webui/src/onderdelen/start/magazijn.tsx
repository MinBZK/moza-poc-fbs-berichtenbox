import type { Onderdeel } from "../../shell/onderdeel";
import { MagazijnStartPagina } from "./MagazijnStartPagina";

export const magazijnStart: Onderdeel = {
  naam: "start",
  schermen: [{ pad: "/", rol: "meekijker", menutekst: "Start", icoon: "house", inhoud: <MagazijnStartPagina /> }],
};
