/**
 * Een verzoek aan de eigen API. Is de sessie verlopen, dan antwoordt de API met een redirect naar
 * Keycloak; een fetch kan die niet volgen (andere origin), dus de pagina laadt opnieuw en de
 * browser logt dan zelf opnieuw in.
 */
export async function vraag(pad: string): Promise<Response> {
  const antwoord = await fetch(import.meta.env.BASE_URL + pad, {
    headers: { Accept: "application/json" },
    redirect: "manual",
  });

  if (antwoord.type === "opaqueredirect") {
    window.location.reload();

    // De pagina laadt opnieuw; dit verzoek heeft geen antwoord meer.
    return new Promise<Response>(() => {});
  }

  return antwoord;
}
