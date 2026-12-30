import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/banner";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/cell";
import "@nldd/design-system/badge";
import "@nldd/design-system/link";
import "@nldd/design-system/spacer";
import { useState } from "react";
import { Oordeelbanner } from "../../shell/oordeel";
import { useVerversen, Verversknop } from "../../shell/verversen";
import type { Melding, Meldingenoverzicht } from "./api";
import { letterlijk, oordeel } from "./oordeel";

const datum = (iso?: string) => {
  if (!iso) return "";

  const d = new Date(iso);

  if (Number.isNaN(d.getTime())) return iso;

  return new Intl.DateTimeFormat("nl-NL", { dateStyle: "medium", timeStyle: "short", timeZone: "Europe/Amsterdam" }).format(d);
};

// Waar de melding speelt, in de volgorde waarin een beheerder zoekt.
const waar = (labels: Record<string, string>) =>
  ["omgeving", "address", "doel", "code", "soort"]
    .filter((sleutel) => labels[sleutel])
    .map((sleutel) => `${sleutel} ${labels[sleutel]}`);

function Waar({ melding: { labels, magazijnnaam } }: { melding: Melding }) {
  return (
    <nldd-text-cell
      text={letterlijk([...(magazijnnaam ? [magazijnnaam] : []), ...waar(labels)].join(", "))}
      // In kleine letters, want op de grootte van de tekst past een OIN niet op één regel.
      supporting-text={labels.magazijn && `magazijn ${letterlijk(labels.magazijn)}`}
    />
  );
}

export function MeldingenPagina({ haal }: { haal: () => Promise<Meldingenoverzicht> }) {
  const [overzicht, setOverzicht] = useState<Meldingenoverzicht>();
  const [fout, setFout] = useState<string>();

  const verversing = useVerversen((aanvaard) => {
    haal().then(
      (o) => {
        if (!aanvaard()) return;

        setOverzicht(o);
        setFout(undefined);
      },
      (e: Error) => {
        if (aanvaard()) setFout(e.message);
      },
    );
  });

  const meldingen = overzicht?.meldingen;
  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>Meldingen</h1>
      </nldd-title>
      <Verversknop verversing={verversing} stand={datum(overzicht?.opgesteldOp)} mislukt={fout !== undefined} />
      <nldd-spacer size="16" />
      {fout && (
        <nldd-banner
          variant="critical"
          text="De meldingen zijn niet opgehaald"
          supporting-text={overzicht ? `${fout}. Hieronder de stand van ${datum(overzicht.opgesteldOp)}.` : fout}
        />
      )}
      {!fout && !overzicht && <p>De meldingen worden opgehaald.</p>}
      {!fout && overzicht && oordeel(overzicht).map((o) => <Oordeelbanner key={o.tekst} oordeel={o} />)}
      {meldingen && meldingen.length > 0 && <Tabel meldingen={meldingen} />}
    </nldd-simple-section>
  );
}

function Tabel({ meldingen }: { meldingen: Melding[] }) {
  return (
    <nldd-table columns="140px minmax(260px,2fr) minmax(180px,1fr) 170px 170px" accessible-label="Meldingen">
      <nldd-table-row slot="header">
        <nldd-text-cell text="Status" />
        <nldd-text-cell text="Melding" />
        <nldd-text-cell text="Waar" />
        <nldd-text-cell text="Sinds" />
        <nldd-text-cell text="Handleiding" />
      </nldd-table-row>
      {meldingen.map((m) => (
        <nldd-table-row key={m.id}>
          <nldd-cell>
            {m.status !== "OPGELOST" ? (
              <nldd-badge color={m.ernst === "critical" ? "critical" : "warning"} text={m.ernst === "critical" ? "Kritiek" : "Waarschuwing"} />
            ) : (
              <nldd-badge color="success" text="Opgelost" />
            )}
          </nldd-cell>
          <nldd-text-cell
            row-header
            text={letterlijk(m.samenvatting ?? m.naam)}
            supporting-text={letterlijk(m.beschrijving)}
            overline={letterlijk(m.naam)}
          />
          <Waar melding={m} />
          <nldd-text-cell
            text={datum(m.begonnenOp)}
            supporting-text={m.opgelostOp ? `opgelost ${datum(m.opgelostOp)}` : undefined}
          />
          <nldd-cell>{m.handleiding && <nldd-link href={m.handleiding} text="Wat te doen" target="_blank" rel="noopener noreferrer" />}</nldd-cell>
        </nldd-table-row>
      ))}
    </nldd-table>
  );
}
