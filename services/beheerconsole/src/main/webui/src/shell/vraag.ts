const HERLADEN = "beheerportaal-herladen";

/** De sessie is verlopen en herladen hielp niet; de melding zegt de gebruiker wat te doen. */
export class SessieVerlopen extends Error {
  constructor() {
    super("je sessie is verlopen; laad de pagina opnieuw om opnieuw in te loggen");
  }
}
const BINNEN_MS = 60_000;

/**
 * Een verzoek aan de eigen API. Is de sessie verlopen, dan antwoordt de API met een redirect naar
 * Keycloak; een fetch kan die niet volgen (andere origin), dus de pagina laadt opnieuw en de
 * browser logt dan zelf opnieuw in. Hoogstens één keer per minuut: blijft de redirect na het herladen,
 * dan volgt [SessieVerlopen] in plaats van direct weer herladen. Een scherm dat zichzelf ververst,
 * probeert het daarna opnieuw, dus ook dan hoogstens één herlaad per minuut.
 */
export async function vraag(pad: string): Promise<Response> {
  const antwoord = await fetch(import.meta.env.BASE_URL + pad, {
    headers: { Accept: "application/json" },
    redirect: "manual",
  });

  if (antwoord.type !== "opaqueredirect") return antwoord;

  const vorige = Number(sessionStorage.getItem(HERLADEN) ?? 0);

  if (Date.now() - vorige < BINNEN_MS) throw new SessieVerlopen();

  sessionStorage.setItem(HERLADEN, String(Date.now()));
  window.location.reload();

  // De pagina laadt opnieuw; dit verzoek heeft geen antwoord meer.
  return new Promise<Response>(() => {});
}
