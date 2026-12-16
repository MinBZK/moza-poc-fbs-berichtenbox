const HERLADEN = "beheerportaal-herladen";
const BINNEN_MS = 60_000;

/**
 * Een verzoek aan de eigen API. Is de sessie verlopen, dan antwoordt de API met een redirect naar
 * Keycloak; een fetch kan die niet volgen (andere origin), dus de pagina laadt opnieuw en de
 * browser logt dan zelf opnieuw in. Hoogstens één keer per minuut: blijft de redirect na het herladen,
 * dan volgt een fout in plaats van een pagina die zichzelf blijft herladen.
 */
export async function vraag(pad: string): Promise<Response> {
  const antwoord = await fetch(import.meta.env.BASE_URL + pad, {
    headers: { Accept: "application/json" },
    redirect: "manual",
  });

  if (antwoord.type !== "opaqueredirect") return antwoord;

  const vorige = Number(sessionStorage.getItem(HERLADEN) ?? 0);

  if (Date.now() - vorige < BINNEN_MS) throw new Error("de sessie is verlopen; log opnieuw in");

  sessionStorage.setItem(HERLADEN, String(Date.now()));
  window.location.reload();

  // De pagina laadt opnieuw; dit verzoek heeft geen antwoord meer.
  return new Promise<Response>(() => {});
}
