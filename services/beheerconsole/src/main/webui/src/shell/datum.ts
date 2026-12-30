const LANG = new Intl.DateTimeFormat("nl-NL", { dateStyle: "long", timeStyle: "short", timeZone: "Europe/Amsterdam" });

/** Een ongeldig stelseldocument kan elke waarde bevatten; een onleesbare datum mag het scherm niet breken. */
export const langeDatum = (iso: string) => {
  const d = new Date(iso);

  return Number.isNaN(d.getTime()) ? iso : LANG.format(d);
};

/**
 * Een datum (`2026-12-24`) en tijd (`09:30`) in Nederland als tijdstip voor de API, ook als de computer van de
 * gebruiker op een andere tijdzone staat. Een tijd die bij het ingaan van de zomertijd wordt overgeslagen, schuift
 * een uur op.
 */
export function tijdstipInNederland(dag: string, tijd: string): string {
  const alsUtc = Date.parse(`${dag}T${tijd}:00Z`);
  // De eerste schatting kan net aan de andere kant van een klokwissel liggen; de tweede niet meer.
  const schatting = alsUtc - verschilMetUtc(alsUtc);

  return new Date(alsUtc - verschilMetUtc(schatting)).toISOString();
}

const KLOK = new Intl.DateTimeFormat("sv-SE", { dateStyle: "short", timeStyle: "medium", timeZone: "Europe/Amsterdam" });

const verschilMetUtc = (ms: number) => Date.parse(`${KLOK.format(ms).replace(" ", "T")}Z`) - ms;

export const datumVan = (d: Date) =>
  new Intl.DateTimeFormat("nl-NL", { dateStyle: "medium", timeStyle: "short", timeZone: "Europe/Amsterdam" }).format(d);

/** Een tijdstip uit de API in Nederlandse tijd; een onleesbare waarde blijft staan zoals hij is. */
export const datum = (iso: string) => {
  const d = new Date(iso);

  return Number.isNaN(d.getTime()) ? iso : datumVan(d);
};

/** Of een tijdstip uit de API te lezen is. Met een onleesbaar tijdstip is elke vergelijking onwaar. */
export const isTijdstip = (iso?: string): iso is string => iso !== undefined && !Number.isNaN(Date.parse(iso));
