import { tijdstipInNederland } from "../../shell/datum";
import { type Bericht, NietAangeleverd } from "./api";

const PDF = "application/pdf";
const MIB = 1024 * 1024;

// Als Base64 een derde groter, en dan met de tekst nog onder de 40 MiB die het portaal en het magazijn aannemen.
const MAX_BIJLAGEN = 25 * MIB;
const MAX_INHOUD = MIB;

/** Wat er is ingevuld, als bericht voor de API. Wat een veld zelf niet kan controleren, geeft [NietAangeleverd]. */
export async function leesFormulier(formulier: HTMLFormElement): Promise<Bericht> {
  const veld = (naam: string) => formulier.querySelector<HTMLInputElement>(`[name="${naam}"]`);
  const waarde = (naam: string) => veld(naam)?.value ?? "";
  const bestanden = [...(veld("bijlagen")?.files ?? [])];
  const inhoud = waarde("inhoud");
  const dag = waarde("datum");
  const tijd = waarde("tijd");

  if (new TextEncoder().encode(inhoud).length > MAX_INHOUD) throw new NietAangeleverd("de tekst van het bericht is langer dan 1 MB");

  if (tijd && !dag) throw new NietAangeleverd("je koos wel een tijd, maar geen datum");

  controleer(bestanden);

  return {
    ontvanger: { type: waarde("type"), waarde: waarde("waarde").trim() },
    onderwerp: waarde("onderwerp"),
    inhoud,
    ...(dag && { publicatietijdstip: tijdstipInNederland(dag, tijd || "00:00") }),
    bijlagen: await Promise.all(bestanden.map(async (b) => ({ naam: b.name, mimeType: PDF, inhoud: await alsBase64(b) }))),
  };
}

function controleer(bestanden: File[]) {
  // Het venster van de computer laat ook andere soorten kiezen; niet elke computer kent het type van een pdf.
  const anders = bestanden.find((b) => b.type !== PDF && !(b.type === "" && b.name.toLowerCase().endsWith(".pdf")));

  if (anders) throw new NietAangeleverd(`'${anders.name}' is geen pdf`);

  const leeg = bestanden.find((b) => b.size === 0);

  if (leeg) throw new NietAangeleverd(`'${leeg.name}' is leeg`);

  if (bestanden.reduce((som, b) => som + b.size, 0) > MAX_BIJLAGEN) throw new NietAangeleverd("de bijlagen zijn samen groter dan 25 MB");
}

const alsBase64 = (bestand: File) =>
  new Promise<string>((klaar, mislukt) => {
    const lezer = new FileReader();

    // Een data-URL: alles na de komma is de inhoud.
    lezer.onload = () => klaar((lezer.result as string).split(",", 2)[1]);
    lezer.onerror = () => mislukt(new NietAangeleverd(`'${bestand.name}' is niet te lezen; kies het bestand opnieuw`));
    lezer.readAsDataURL(bestand);
  });
