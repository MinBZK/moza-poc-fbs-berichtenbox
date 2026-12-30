import { doelnaam } from "../../shell/bestemming";
import { isTijdstip } from "../../shell/datum";
import { eisVers } from "../../shell/vers";
import { vraag } from "../../shell/vraag";
import type { HaalNamen } from "./namen";

// De typen volgen het schema Meldingenoverzicht in beheerconsole-api.yaml.
export interface Melding {
  id: string;
  naam: string;
  status: "ACTIEF" | "OPGELOST";
  ernst?: string;
  samenvatting?: string;
  beschrijving?: string;
  handleiding?: string;
  labels: Record<string, string>;
  /** Van de organisatie achter het label `magazijn`; die vult het scherm aan, als hij bekend is. */
  magazijnnaam?: string;
  begonnenOp: string;
  opgelostOp?: string;
  laatstOntvangenOp: string;
}

export interface Meldingenoverzicht {
  meldingen: Melding[];
  opgesteldOp: string;
  volledigVanaf: string;
  laatsteHartslag?: string;
}

const PAD = "api/v1/meldingen";

export async function haalMeldingen(): Promise<Meldingenoverzicht> {
  const antwoord = await vraag(PAD);

  if (!antwoord.ok) throw new Error(`de console kon de meldingen niet ophalen (${antwoord.status})`);

  // Een HTML-pagina in plaats van JSON (bijvoorbeeld van een proxy ervoor) is geen lijst met meldingen.
  if (!antwoord.headers.get("Content-Type")?.includes("application/json")) {
    throw new Error("het antwoord was geen lijst met meldingen; log mogelijk opnieuw in");
  }

  // De melding van de JSON-lezer is Engels en zegt een beheerder niets.
  const overzicht: Meldingenoverzicht | undefined = await antwoord.json().catch(() => undefined);

  // Anders zou een zwijgende monitoring in orde lijken.
  if (!overzicht || ![overzicht.volledigVanaf, overzicht.laatsteHartslag ?? overzicht.volledigVanaf].every(isTijdstip)) {
    throw new Error("het antwoord van de console was niet te lezen");
  }

  eisVers(PAD, overzicht.opgesteldOp);

  return overzicht;
}

/** De alertregel kent alleen de sleutel van een bestemming; een heel woord, want "aanmeld" zit ook in "aanmelding". */
const metBestemming = ({ samenvatting, labels: { doel } }: Melding) =>
  doel && doelnaam(doel) !== doel ? samenvatting?.replace(new RegExp(`\\b${doel}\\b`), doelnaam(doel)) : samenvatting;

/**
 * Met de naam van de organisatie in plaats van haar OIN, die een beheerder niet uit het hoofd kent, en die van de
 * bestemming in plaats van haar sleutel. De labels blijven zoals ze zijn: daarop zoekt een beheerder in de log.
 */
export async function haalMeldingenMetNamen(haalNamen: HaalNamen): Promise<Meldingenoverzicht> {
  const [overzicht, namen] = await Promise.all([haalMeldingen(), haalNamen()]);

  return {
    ...overzicht,
    meldingen: overzicht.meldingen.map((melding) => {
      const oin = melding.labels.magazijn;
      const magazijnnaam = oin ? namen[oin] : undefined;

      const samenvatting = metBestemming(melding);

      if (!magazijnnaam) return { ...melding, samenvatting };

      return { ...melding, magazijnnaam, samenvatting: samenvatting?.replaceAll(oin, () => magazijnnaam) };
    }),
  };
}
