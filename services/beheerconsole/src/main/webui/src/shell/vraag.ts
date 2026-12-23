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

const BINNEN_MS = 60_000;

// Ruim boven de 5 seconden die de console zelf op een dienst wacht, en onder de halve minuut tot de
// volgende verversing.
const ANTWOORD_MS = 20_000;

/**
 * Een verzoek aan de eigen API. Is de sessie verlopen, dan antwoordt de API met een redirect naar
 * Keycloak; een fetch kan die niet volgen (andere origin), dus de pagina laadt opnieuw en de
 * browser logt dan zelf opnieuw in. Hoogstens één keer per minuut: blijft de redirect na het herladen,
 * dan volgt [SessieVerlopen] in plaats van direct weer herladen. Een scherm dat zichzelf ververst,
 * probeert het daarna opnieuw zolang de gebruiker niet pauzeert, dus ook dan hoogstens één herlaad
 * per minuut.
 */
export async function vraag(pad: string): Promise<Response> {
  let antwoord: Response;

  try {
    antwoord = await fetch(import.meta.env.BASE_URL + pad, {
      headers: { Accept: "application/json" },
      redirect: "manual",
      signal: AbortSignal.timeout(ANTWOORD_MS),
    });
  } catch (e) {
    if ((e as Error).name === "TimeoutError") throw new GeenAntwoord();

    // fetch wijst alleen af zonder antwoord; de tekst van de browser is Engels en per browser anders.
    throw new NietBereikbaar();
  }

  if (antwoord.type !== "opaqueredirect") return antwoord;

  const vorige = Number(sessionStorage.getItem(HERLADEN) ?? 0);

  if (Date.now() - vorige < BINNEN_MS) throw new SessieVerlopen();

  sessionStorage.setItem(HERLADEN, String(Date.now()));
  window.location.reload();

  // De pagina laadt opnieuw; dit verzoek heeft geen antwoord meer.
  return new Promise<Response>(() => {});
}
