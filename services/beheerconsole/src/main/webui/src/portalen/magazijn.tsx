import { aanleveren } from "../onderdelen/aanleveren/onderdeel";
import { afhankelijkheden } from "../onderdelen/afhankelijkheden/onderdeel";
import { haalEigenNaam, haalOrganisatie } from "../onderdelen/aansluiting/api";
import { aansluiting } from "../onderdelen/aansluiting/onderdeel";
import { handelingen } from "../onderdelen/handelingen/onderdeel";
import { logboek } from "../onderdelen/logboek/onderdeel";
import { meldingen } from "../onderdelen/meldingen/onderdeel";
import { magazijnStart } from "../onderdelen/start/magazijn";
import { wissen } from "../onderdelen/wissen/onderdeel";
import { wachtrij } from "../onderdelen/wachtrij/onderdeel";
import type { Portaal } from "./portaal";

const onderdelen = [meldingen(haalEigenNaam), wachtrij, aanleveren, afhankelijkheden, aansluiting, wissen, logboek, handelingen];

/** Het portaal van een organisatie met een berichtenmagazijn, dat naast dat magazijn draait. */
export const portaal: Portaal = {
  titel: "Berichtenmagazijn",
  ondertitel: "Beheer",
  paginatitel: "Beheer berichtenmagazijn",
  onderdelen: [magazijnStart(onderdelen), ...onderdelen],
  haalOrganisatie,
};
