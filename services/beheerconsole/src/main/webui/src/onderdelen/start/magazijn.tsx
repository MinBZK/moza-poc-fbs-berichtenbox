import type { Onderdeel } from "../../shell/onderdeel";
import { StartPagina } from "./StartPagina";

const UITLEG = (
  <p>
    Hier beheert een organisatie haar eigen berichtenmagazijn. Dit portaal draait naast dat magazijn en toont alleen
    gegevens van deze organisatie. Verkeer en fouten in de tijd staan in de dashboards van de monitoring.
  </p>
);

/** De startpagina, met de stand van de schermen van [onderdelen]. */
export const magazijnStart = (onderdelen: Onderdeel[]): Onderdeel => ({
  naam: "start",
  schermen: [
    {
      pad: "/",
      rol: "meekijker",
      menutekst: "Start",
      icoon: "house",
      inhoud: <StartPagina kop="Beheer van het berichtenmagazijn" uitleg={UITLEG} schermen={onderdelen.flatMap((o) => o.schermen)} />,
    },
  ],
});
