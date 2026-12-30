import { haalVanBron } from "../../shell/bron";

// De typen volgen het schema Aansluiting in beheerconsole-api.yaml.
export interface Aansluiting {
  oin: string;
  verificatie: { status: "GELDIG" | "ONGELDIG" | "NIET_GETOETST"; reden?: string };
  inschrijving?: { naam: string; magazijnUrl: string };
  document?: { uitgever: string; omgeving: string; versie: string; uitgegevenOp: string; geldigTot: string };
}

// De typen volgen het schema Instellingenlijst. Een nieuwer magazijn kan een code sturen die hier niet staat.
export interface Instelling {
  code: string;
  soort: "ONVEILIG" | "ONVOLLEDIG";
  instelling: string;
}

export const haalInstellingen = () =>
  haalVanBron<{ meldingen: Instelling[] }>("api/v1/instellingen", {
    configuratie: "het portaal is niet ingesteld op het magazijn, of het magazijn weigert het token; opnieuw proberen helpt niet",
    bron: "het magazijn gaf geen bruikbaar antwoord",
    portaal: "het portaal kon de instellingen niet ophalen",
    vorm: "het antwoord was geen lijst met instellingen; log mogelijk opnieuw in",
  }).then((lijst) => lijst.meldingen);

// De typen volgen het schema Contractenlijst.
export interface Contract {
  soort: "PUBLICATIE" | "AANGEBODEN" | "AFGENOMEN";
  dienst: string;
  partij: string;
  partijNaam?: string;
  status: "GELDIG" | "VERLOOPT_BINNENKORT" | "VOORGESTELD" | "VERLOPEN" | "AFGEWEZEN" | "INGETROKKEN" | "ONBEKEND";
  geldigVanaf: string;
  geldigTot: string;
}

export interface Contractenlijst {
  ingericht: boolean;
  contracten: Contract[];
}

export const haalContracten = () =>
  haalVanBron<Contractenlijst>("api/v1/contracten", {
    configuratie: "de FSC-manager weigert het certificaat van het portaal; opnieuw proberen helpt niet",
    bron: "de FSC-manager gaf geen bruikbaar antwoord",
    portaal: "het portaal kon de contracten niet ophalen",
    vorm: "het antwoord was geen lijst met contracten; log mogelijk opnieuw in",
  });

// De typen volgen het schema Certificatenlijst.
export interface Certificaat {
  naam: string;
  adres?: string;
  status: "GELDIG" | "VERLOOPT_BINNENKORT" | "VERLOPEN" | "NOG_NIET_GELDIG" | "NIET_GELEZEN";
  geldigVanaf?: string;
  geldigTot?: string;
  reden?: string;
}

export const haalCertificaten = () =>
  haalVanBron<{ certificaten: Certificaat[] }>("api/v1/certificaten", {
    configuratie: "de instellingen van het portaal kloppen niet; opnieuw proberen helpt niet",
    bron: "de certificaten waren niet te lezen",
    portaal: "het portaal kon de certificaten niet lezen",
    vorm: "het antwoord was geen lijst met certificaten; log mogelijk opnieuw in",
  }).then((lijst) => lijst.certificaten);

export const haalAansluiting = () =>
  haalVanBron<Aansluiting>("api/v1/aansluiting", {
    configuratie: "het portaal is niet ingesteld op het stelselregister, dus opnieuw proberen helpt niet",
    bron: "het stelselregister gaf geen bruikbaar antwoord",
    portaal: "het portaal kon de aansluiting niet ophalen",
    vorm: "het antwoord was geen aansluiting; log mogelijk opnieuw in",
  });

/**
 * De naam van de eigen organisatie; niet uit een document dat bij de controle is afgekeurd. Uit een document dat niet
 * getoetst is wel: het portaal is dan bewust zonder root gestart, en het scherm Aansluiting waarschuwt daarvoor.
 */
export const haalOrganisatie = async () => naamUit(await haalAansluiting());

const naamUit = ({ verificatie, inschrijving }: Aansluiting) => (verificatie.status === "ONGELDIG" ? undefined : inschrijving?.naam);

/** De naam van de eigen organisatie bij haar OIN, volgens dezelfde regel als [haalOrganisatie]. */
export async function haalEigenNaam(): Promise<Record<string, string>> {
  const aansluiting = await haalAansluiting();
  const naam = naamUit(aansluiting);

  return naam ? { [aansluiting.oin]: naam } : {};
}
