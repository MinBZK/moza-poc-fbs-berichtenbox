import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/banner";
import "@nldd/design-system/link";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/rich-text";
import "@nldd/design-system/spacer";
import { useState } from "react";
import { datumVan } from "../../shell/datum";
import { Oordeelbanner } from "../../shell/oordeel";
import { useVerversen, Verversknop } from "../../shell/verversen";
import { Voortgang } from "../../shell/Voortgang";
import { haalAfhankelijkheden, type Afhankelijkheid, type Afhankelijkhedenlijst } from "./api";
import { DIENSTEN, naam, oordeel } from "./oordeel";

const OORZAKEN: Record<string, string> = {
  http_fout: "Er kwam een foutantwoord",
  timeout: "Er kwam niet op tijd een antwoord",
  netwerkfout: "Er kwam geen verbinding tot stand, of ze viel weg",
  tls_fout: "De beveiligde verbinding lukte niet",
  fsc_fout: "Een FSC-inway of -outway gaf een fout",
  onleesbaar: "Het antwoord was leeg of niet te lezen",
  configuratiefout: "De instellingen van het magazijn kloppen niet",
  onverwacht: "Er ging iets mis in het magazijn zelf",
};

const oorzaak = (a: Afhankelijkheid) => (a.oorzaak ? (OORZAKEN[a.oorzaak] ?? `Oorzaak: ${a.oorzaak}`) : undefined);

// Zonder outway is een verkeerd ingesteld adres niet te onderscheiden van een dienst die weg is.
const oorzaakBijDienst = (a: Afhankelijkheid) =>
  a.oorzaak === "netwerkfout" ? `${OORZAKEN.netwerkfout}. Controleer ook of het ingestelde adres klopt` : oorzaak(a);

const oorzaakInKoppeling = (a: Afhankelijkheid) =>
  a.oorzaak === "http_fout"
    ? "De dienst nam het verzoek niet aan. Controleer het adres, de toegang en het contract"
    : oorzaak(a);

const metVerloop = (a: Afhankelijkheid, tekst?: string) =>
  a.percentageMislukt !== undefined && a.percentageMislukt < 100 ? [tekst, "Eerder dit kwartier lukte het nog"].filter(Boolean).join(". ") : tekst;

const STAND: Record<Afhankelijkheid["stand"], (a: Afhankelijkheid) => [stand: string, toelichting?: string]> = {
  BEREIKBAAR: (a) => (a.percentageMislukt ? ["Wisselend bereikbaar", `${a.percentageMislukt}% van de aanroepen mislukte`] : ["Bereikbaar"]),
  STORING_BIJ_DIENST: (a) => ["Storing bij de dienst", metVerloop(a, oorzaakBijDienst(a))],
  FOUT_IN_KOPPELING: (a) => ["Fout in de eigen koppeling", metVerloop(a, oorzaakInKoppeling(a))],
  GEEN_AANROEPEN: () => ["Niet bekend", "Er zijn geen aanroepen gemeten; kort na een start van het magazijn kunnen de eerste ontbreken"],
};

const ONBEKEND = (): [string, string] => ["Niet bekend", "Dit scherm kent deze stand niet. Ververs de pagina; mogelijk is er een nieuwe versie"];

export function AfhankelijkhedenPagina() {
  const [stand, setStand] = useState<{ lijst: Afhankelijkhedenlijst; opgehaaldOm: Date }>();
  const [fout, setFout] = useState<string>();

  const verversing = useVerversen((aanvaard) => {
    haalAfhankelijkheden().then(
      (lijst) => {
        if (!aanvaard()) return;

        setStand({ lijst, opgehaaldOm: new Date() });
        setFout(undefined);
      },
      (e: Error) => {
        if (aanvaard()) setFout(e.message);
      },
    );
  });

  const lijst = stand?.lijst;
  const heeftRijen = lijst !== undefined && lijst.afhankelijkheden.length > 0;

  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>Afhankelijkheden</h1>
      </nldd-title>
      <nldd-rich-text>
        <p>
          Het magazijn roept andere diensten aan. Hier staat of dat het laatste kwartier lukte. Mislukten de laatste
          aanroepen, dan staat erbij of het waarschijnlijk aan die dienst ligt of aan de eigen koppeling, zoals het
          certificaat, het contract of de eigen outway.
        </p>
      </nldd-rich-text>
      <Verversknop verversing={verversing} stand={stand && datumVan(stand.opgehaaldOm)} mislukt={fout !== undefined} />
      <nldd-spacer size="24" />
      {fout && (
        <nldd-banner
          variant="critical"
          text="De afhankelijkheden zijn niet opgehaald"
          supporting-text={stand && heeftRijen ? `${fout}. Hieronder de stand van ${datumVan(stand.opgehaaldOm)}.` : fout}
        />
      )}
      {!fout && lijst && <Oordeelbanner oordeel={oordeel(lijst)} />}
      <Voortgang laadt={!fout && !stand} bezig="De afhankelijkheden worden opgehaald." klaar={fout ? "" : "De afhankelijkheden zijn opgehaald."} />
      {heeftRijen && (
        <>
          <nldd-spacer size="16" />
          <nldd-table columns="minmax(130px,1fr) minmax(130px,1fr)" accessible-label="Diensten die je magazijn aanroept">
            <nldd-table-row slot="header">
              <nldd-text-cell text="Dienst" />
              <nldd-text-cell text="Laatste kwartier" />
            </nldd-table-row>
            {lijst.afhankelijkheden.map((a) => {
              const [tekst, toelichting] = (STAND[a.stand] ?? ONBEKEND)(a);

              return (
                <nldd-table-row key={a.naam}>
                  <nldd-text-cell row-header text={naam(a)} supporting-text={DIENSTEN[a.naam]?.[1]} />
                  <nldd-text-cell text={tekst} supporting-text={toelichting} />
                </nldd-table-row>
              );
            })}
          </nldd-table>
          <p>Gemeten in de omgeving {lijst.omgeving}.</p>
        </>
      )}
      {lijst?.dashboardUrl && (
        <>
          <nldd-spacer size="16" />
          <nldd-link href={lijst.dashboardUrl} text="Bekijk het verloop in het dashboard" target="_blank" rel="noopener noreferrer" />
        </>
      )}
    </nldd-simple-section>
  );
}
