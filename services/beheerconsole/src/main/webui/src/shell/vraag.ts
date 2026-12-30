export const HERLADEN = "beheerportaal-herladen";

/**
 * De sessie is verlopen en herladen hielp niet; de melding zegt de gebruiker wat te doen. Een
 * scherm toont alleen de tekst, dus die zegt hoe: de pagina zelf vraagt bij het laden om in te loggen.
 */
export class SessieVerlopen extends Error {
  constructor() {
    super("je sessie is verlopen; laad de pagina opnieuw om weer in te loggen");
  }
}

/** Geen antwoord van de console: geen netwerk, of de console draait niet. */
export class NietBereikbaar extends Error {
  constructor() {
    super("de console is niet bereikbaar");
  }
}

/** De console antwoordt niet; zonder deze fout toont een scherm ongemerkt zijn oude stand. */
export class GeenAntwoord extends Error {
  constructor() {
    super("de console antwoordde niet op tijd");
  }
}

/** De sessie is verlopen terwijl er een formulier openstaat; herladen zou wissen wat er is ingevuld. */
export class SessieVerlopenBijVersturen extends Error {
  constructor() {
    super("je sessie is verlopen; open het portaal in een nieuw tabblad om weer in te loggen en verstuur het daarna hier opnieuw");
  }
}

const BINNEN_MS = 60_000;

// Ruim boven de 5 seconden die de console zelf op een dienst wacht, en onder de halve minuut tot de
// volgende verversing.
const ANTWOORD_MS = 20_000;

// Boven de minuut die het portaal zelf op het magazijn wacht, met tijd om grote bijlagen te versturen.
const VERSTUREN_MS = 180_000;

async function haal(pad: string, opties: RequestInit, wachttijd: number): Promise<Response> {
  try {
    return await fetch(import.meta.env.BASE_URL + pad, { ...opties, redirect: "manual", signal: AbortSignal.timeout(wachttijd) });
  } catch (e) {
    if ((e as Error).name === "TimeoutError") throw new GeenAntwoord();

    // fetch wijst alleen af zonder antwoord; de tekst van de browser is Engels en per browser anders.
    throw new NietBereikbaar();
  }
}

/** Stuurt [inhoud] naar de eigen API. De eigen header bewijst dat het verzoek van dit scherm komt. */
export async function verstuur(pad: string, inhoud: unknown): Promise<Response> {
  const antwoord = await haal(
    pad,
    {
      method: "POST",
      headers: { Accept: "application/json", "Content-Type": "application/json", "X-Beheerportaal": "scherm" },
      body: JSON.stringify(inhoud),
    },
    VERSTUREN_MS,
  );

  if (antwoord.type === "opaqueredirect") throw new SessieVerlopenBijVersturen();

  return antwoord;
}

/**
 * Een verzoek aan de eigen API. Is de sessie verlopen, dan antwoordt de API met een redirect naar
 * Keycloak; een fetch kan die niet volgen (andere origin), dus de pagina laadt opnieuw en de
 * browser logt dan zelf opnieuw in. Hoogstens één keer per minuut: blijft de redirect na het herladen,
 * dan volgt [SessieVerlopen] in plaats van direct weer herladen. Een scherm dat zichzelf ververst,
 * probeert het daarna opnieuw zolang de gebruiker niet pauzeert, dus ook dan hoogstens één herlaad
 * per minuut.
 */
export async function vraag(pad: string): Promise<Response> {
  const antwoord = await haal(pad, { headers: { Accept: "application/json" }, cache: "no-store" }, ANTWOORD_MS);

  if (antwoord.type !== "opaqueredirect") return antwoord;

  const vorige = Number(sessionStorage.getItem(HERLADEN) ?? 0);

  if (Date.now() - vorige < BINNEN_MS) throw new SessieVerlopen();

  sessionStorage.setItem(HERLADEN, String(Date.now()));
  window.location.reload();

  // De pagina laadt opnieuw; dit verzoek heeft geen antwoord meer.
  return new Promise<Response>(() => {});
}
