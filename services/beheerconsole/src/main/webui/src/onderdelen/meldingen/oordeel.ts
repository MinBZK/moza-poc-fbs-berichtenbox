import { beoordeel, type Oordeel } from "../../shell/oordeel";
import type { Melding, Meldingenoverzicht } from "./api";

// De hartslag van de monitoring komt elke minuut; tien minuten stilte is geen toeval meer.
const HARTSLAG_MAX_MS = 10 * 60_000;

const tijd = (iso: string) =>
  new Intl.DateTimeFormat("nl-NL", { timeStyle: "short", timeZone: "Europe/Amsterdam" }).format(new Date(iso));

// NLDD maakt `**…**` in een tekstattribuut vet; tekst van buiten hoort letterlijk te blijven. Een
// woordscheiding zonder breedte tussen de sterretjes breekt die opmaak zonder iets te laten zien.
export const letterlijk = (tekst?: string) => tekst?.replaceAll("**", "*\u200B*");

const GENOEMD = 3;

// De kritieke eerst; bij meer staat de rest in de tabel.
const genoemd = (lopend: Melding[]) => {
  const teksten = [...lopend]
    .sort((a, b) => Number(b.ernst === "critical") - Number(a.ernst === "critical"))
    .map((m) => letterlijk(m.samenvatting ?? m.naam));

  return [...teksten.slice(0, GENOEMD), ...(teksten.length > GENOEMD ? [`en nog ${teksten.length - GENOEMD}`] : [])].join("; ");
};

/** Rekent met de klok van de console, die de tijdstippen ook zette; die van de browser kan minuten afwijken. */
export function oordeel({ meldingen, opgesteldOp, volledigVanaf, laatsteHartslag }: Meldingenoverzicht): Oordeel[] {
  const lopend = meldingen.filter((m) => m.status !== "OPGELOST");
  const toen = new Date(opgesteldOp).getTime();
  const volledig = new Date(volledigVanaf).getTime();
  // Kort na een herstart van de console kan een lopende melding nog ontbreken.
  const onvolledig = toen < volledig;
  const oordelen: Oordeel[] = [];

  if (laatsteHartslag !== undefined && toen - new Date(laatsteHartslag).getTime() > HARTSLAG_MAX_MS) {
    oordelen.push({
      variant: "critical",
      tekst: `De monitoring zwijgt sinds ${tijd(laatsteHartslag)}`,
      toelichting: "Prometheus of Alertmanager staat mogelijk stil: zolang komt er van geen enkele regel een melding.",
    });
  }

  if (laatsteHartslag === undefined && !onvolledig) {
    oordelen.push({
      // Na de herhaaltermijn en nog tien minuten is dat geen opstarten meer maar een keten die zwijgt (een fout token,
      // een ontbrekende netwerkregel).
      variant: toen > volledig + HARTSLAG_MAX_MS ? "critical" : "neutral",
      tekst: "Nog geen hartslag van de monitoring",
      toelichting: "Sinds de start kwam er geen teken van leven van Alertmanager. Zonder monitoring komen hier geen meldingen.",
    });
  }

  if (lopend.length > 0) {
    oordelen.push({
      variant: lopend.some((m) => m.ernst === "critical") ? "critical" : "warning",
      tekst: lopend.length === 1 ? "Er loopt een melding" : `Er lopen ${lopend.length} meldingen`,
      toelichting: genoemd(lopend),
    });
  }

  if (onvolledig) {
    oordelen.push({
      variant: "neutral",
      tekst: "De lijst is mogelijk nog niet volledig",
      toelichting: `De console is net gestart. Lopende meldingen komen uiterlijk om ${tijd(volledigVanaf)} opnieuw binnen.`,
    });
  }

  return oordelen.length > 0 ? oordelen : [{ variant: "success", tekst: "Er lopen geen meldingen" }];
}

export const haalStand = (haal: () => Promise<Meldingenoverzicht>) => beoordeel(haal, "De meldingen zijn niet opgehaald", oordeel);
