import { GeenAntwoord, NietBereikbaar, verstuur } from "../../shell/vraag";

// De typen volgen de schema's AanleveringRequest en Aanlevering in beheerconsole-api.yaml.
export interface Bericht {
  ontvanger: { type: string; waarde: string };
  onderwerp: string;
  inhoud: string;
  publicatietijdstip?: string;
  bijlagen: { naam: string; mimeType: string; inhoud: string }[];
}

export interface Aanlevering {
  berichtId: string;
  publicatietijdstip: string;
}

/** Het bericht is zeker niet aangeleverd; de melding zegt waarom. */
export class NietAangeleverd extends Error {}

/** Het bericht kan er staan of niet. Opnieuw versturen geeft dan mogelijk een tweede bericht. */
export class NietBekend extends Error {
  constructor() {
    super(
      "kijk eerst bij Handelingen. Staat het bericht daar als Geslaagd, dan is het aangeleverd. Staat het er als Mislukt of staat het er niet, dan kun je het opnieuw versturen. " +
        "Is het ook daar niet bekend, vraag het dan na bij de beheerder van het magazijn: opnieuw versturen geeft misschien een tweede bericht.",
    );
  }
}

// Bij deze statussen weigerde het portaal of het magazijn het bericht, met een reden voor de gebruiker.
const GEWEIGERD = [400, 403, 409, 413];

const GEEN_TOEGANG = "je mag met dit account geen berichten aanleveren";

export async function leverAan(bericht: Bericht): Promise<Aanlevering> {
  const antwoord = await verstuur("api/v1/aanleveringen", bericht).catch((e: Error) => {
    if (e instanceof GeenAntwoord || e instanceof NietBereikbaar) throw new NietBekend();

    throw new NietAangeleverd(e.message);
  });

  // Ook een antwoord dat niet te lezen is, kan van een geslaagde aanlevering zijn.
  const inhoud: Partial<Aanlevering & { type: string; detail: string }> | null = await antwoord.json().catch(() => null);

  if (antwoord.status === 201 && inhoud?.berichtId && inhoud.publicatietijdstip) {
    return { berichtId: inhoud.berichtId, publicatietijdstip: inhoud.publicatietijdstip };
  }

  throw fout(antwoord.status, inhoud?.type, inhoud?.detail);
}

function fout(status: number, type?: string, detail?: string): Error {
  // Zonder type komt het antwoord van iets tussen de browser en het portaal in.
  if (GEWEIGERD.includes(status) && type) return new NietAangeleverd(detail ?? (status === 403 ? GEEN_TOEGANG : "het bericht is afgekeurd"));

  if (status === 413) return new NietAangeleverd("het bericht is met zijn bijlagen te groot");

  if (status === 403) return new NietAangeleverd(GEEN_TOEGANG);

  if (status === 503 && type) return new NietAangeleverd("het magazijn kan nu niets aannemen; probeer het later opnieuw");

  if (type === "urn:fbs:fout:configuratie-mismatch") {
    return new NietAangeleverd("het portaal en het magazijn zijn niet goed op elkaar ingesteld; opnieuw proberen helpt niet");
  }

  return new NietBekend();
}
