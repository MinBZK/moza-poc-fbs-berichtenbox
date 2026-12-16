import { meldingen } from "../onderdelen/meldingen/onderdeel";
import { magazijnStart } from "../onderdelen/start/magazijn";
import type { Portaal } from "./portaal";

/** Het portaal van een organisatie met een berichtenmagazijn, dat naast dat magazijn draait. */
export const portaal: Portaal = {
  titel: "Berichtenmagazijn",
  ondertitel: "Beheer",
  paginatitel: "Beheer berichtenmagazijn",
  onderdelen: [magazijnStart, meldingen],
};
