/** De naam van de organisatie per OIN. */
export type Magazijnnamen = Record<string, string>;

export type HaalNamen = () => Promise<Magazijnnamen>;

const BEWAAR_MS = 5 * 60_000;

const WACHT_MS = 2_000;

/**
 * Een naam is een hulp bij het lezen, en mag een melding dus niet ophouden of laten mislukken: na twee seconden, of bij
 * een fout, komen de namen die al bekend waren. De volgende verversing probeert het dan opnieuw.
 */
export function onthoudNamen(haal: HaalNamen): HaalNamen {
  let bekend: Magazijnnamen = {};
  let opgehaaldOm: number | undefined;
  let bezig: Promise<void> | undefined;

  return async () => {
    if (opgehaaldOm !== undefined && Date.now() - opgehaaldOm < BEWAAR_MS) return bekend;

    bezig ??= haal()
      .then(
        (namen) => {
          bekend = namen;
          opgehaaldOm = Date.now();
        },
        // Het scherm toont de OIN; de reden staat hier voor wie zoekt waarom de naam ontbreekt.
        (e: unknown) => console.warn("Namen van organisaties niet opgehaald", e),
      )
      .finally(() => (bezig = undefined));

    await Promise.race([bezig, new Promise((klaar) => setTimeout(klaar, WACHT_MS))]);

    return bekend;
  };
}
