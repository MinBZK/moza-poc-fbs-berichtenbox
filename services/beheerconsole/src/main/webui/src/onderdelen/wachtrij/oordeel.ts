import { beoordeel, type Oordeel } from "../../shell/oordeel";
import { haalAanmeldingen, type Aanmeldingenlijst, type Wachtrijstatus } from "./api";

const aantal = (n: number, enkel: string, meer: string) => `${n} ${n === 1 ? enkel : meer}`;

export const leeftijd = (iso: string, nu: Date) => {
  const minuten = Math.floor((nu.getTime() - new Date(iso).getTime()) / 60_000);

  if (Number.isNaN(minuten)) return undefined;

  if (minuten < 1) return "minder dan een minuut";

  if (minuten < 60) return aantal(minuten, "minuut", "minuten");

  if (minuten < 48 * 60) return aantal(Math.floor(minuten / 60), "uur", "uur");

  return aantal(Math.floor(minuten / (24 * 60)), "dag", "dagen");
};

export function oordeel(status: Wachtrijstatus, totaal: number): Oordeel {
  if (status === "WACHTEND") {
    return totaal === 0
      ? { variant: "success", tekst: "Er wachten geen aanmeldingen" }
      : { variant: "neutral", tekst: totaal === 1 ? "Er wacht 1 aanmelding" : `Er wachten ${totaal} aanmeldingen` };
  }

  return totaal === 0
    ? { variant: "success", tekst: "Er zijn geen definitief mislukte aanmeldingen" }
    : {
        variant: "warning",
        tekst: totaal === 1 ? "1 aanmelding is definitief mislukt" : `${totaal} aanmeldingen zijn definitief mislukt`,
        toelichting: "Het magazijn probeert deze niet opnieuw. Ze blijven staan voor onderzoek.",
      };
}

/** Beide lijsten samen. [wachtend] is de eerste pagina, en die begint met de oudste. */
function totaaloordeel(wachtend: Aanmeldingenlijst, mislukt: Aanmeldingenlijst, nu: Date): Oordeel[] {
  const oudste = wachtend.aanmeldingen[0];
  const wacht = oudste && leeftijd(oudste.wachtSinds, nu);

  return [
    { ...oordeel("WACHTEND", wachtend.totalElements), toelichting: wacht && `De oudste wacht ${wacht}` },
    oordeel("MISLUKT", mislukt.totalElements),
  ];
}

export const haalStand = () =>
  beoordeel(
    () => Promise.all([haalAanmeldingen("WACHTEND", 0), haalAanmeldingen("MISLUKT", 0)]),
    "De wachtrij is niet opgehaald",
    ([wachtend, mislukt]) => totaaloordeel(wachtend, mislukt, new Date()),
  );
