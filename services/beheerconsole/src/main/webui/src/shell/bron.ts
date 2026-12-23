import { vraag } from "./vraag";

const CONFIGURATIE = "urn:fbs:fout:configuratie-mismatch";

/** Wat een scherm zegt als zijn gegevens er niet komen. */
export interface Foutteksten {
  /** Het portaal is niet op de bron ingericht, of die weigert het. */
  configuratie: string;
  /** De bron antwoordde niet, of met een fout. */
  bron: string;
  /** Het portaal zelf gaf een fout; de status komt erachter. */
  portaal: string;
  /** Het antwoord was geen JSON. */
  vorm: string;
}

/** Haalt gegevens op die het portaal zelf bij een andere dienst leest, met een leesbare melding per fout. */
export async function haalVanBron<T>(pad: string, teksten: Foutteksten): Promise<T> {
  const antwoord = await vraag(pad);

  if (antwoord.status === 502) {
    // Een 502 zonder leesbare body komt van iets tussen de browser en het portaal in.
    const probleem: { type?: string } = await antwoord.json().catch(() => ({}));

    throw new Error(probleem.type === CONFIGURATIE ? teksten.configuratie : teksten.bron);
  }

  if (!antwoord.ok) throw new Error(`${teksten.portaal} (${antwoord.status})`);

  // Een HTML-pagina in plaats van JSON, bijvoorbeeld van een proxy ervoor.
  if (!antwoord.headers.get("Content-Type")?.includes("application/json")) throw new Error(teksten.vorm);

  return antwoord.json().catch(() => {
    throw new Error("het antwoord van het portaal was niet te lezen");
  });
}
