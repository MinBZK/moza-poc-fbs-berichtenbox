import type { Onderdeel } from "../shell/onderdeel";

/**
 * Eén beheerportaal: wat in de navigatiebalk en de titel van het tabblad staat, en welke onderdelen
 * het heeft. Welk portaal de app is, kiest de build (`BEHEERCONSOLE_PORTAAL`); de onderdelen van
 * het andere portaal komen dan niet in de bundel.
 */
export interface Portaal {
  titel: string;
  ondertitel: string;
  paginatitel: string;
  onderdelen: Onderdeel[];
  /** De naam van de organisatie waar dit portaal bij hoort; `undefined` als die niet vaststaat. */
  haalOrganisatie?: () => Promise<string | undefined>;
}
