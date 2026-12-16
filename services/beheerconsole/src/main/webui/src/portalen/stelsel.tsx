import { meldingen } from "../onderdelen/meldingen/onderdeel";
import { stelselStart } from "../onderdelen/start/stelsel";
import { stelsel } from "../onderdelen/stelsel/onderdeel";
import type { Portaal } from "./portaal";

/** Het portaal van de stelselbeheerder. */
export const portaal: Portaal = {
  titel: "Berichtenstelsel",
  ondertitel: "Beheer",
  paginatitel: "Beheer berichtenstelsel",
  onderdelen: [stelselStart, stelsel, meldingen],
};
