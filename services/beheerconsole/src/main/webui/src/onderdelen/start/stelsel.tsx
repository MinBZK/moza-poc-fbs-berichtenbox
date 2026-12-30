import type { Onderdeel } from "../../shell/onderdeel";
import { StartPagina } from "./StartPagina";

const UITLEG = (
  <p>
    Hier beheert de stelselbeheerder het Federatief Berichtenstelsel: welke organisaties met een berichtenmagazijn zijn
    aangesloten, en of het ondertekende stelseldocument geldig is. Verkeer en fouten in de tijd staan in de dashboards
    van de monitoring.
  </p>
);

/** De startpagina, met de stand van de schermen van [onderdelen]. */
export const stelselStart = (onderdelen: Onderdeel[]): Onderdeel => ({
  naam: "start",
  schermen: [
    {
      pad: "/",
      rol: "meekijker",
      menutekst: "Start",
      icoon: "house",
      inhoud: <StartPagina kop="Beheer van het berichtenstelsel" uitleg={UITLEG} schermen={onderdelen.flatMap((o) => o.schermen)} />,
    },
  ],
});
