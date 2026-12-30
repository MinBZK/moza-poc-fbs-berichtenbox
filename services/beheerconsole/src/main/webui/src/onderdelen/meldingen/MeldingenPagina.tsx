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
import { haalMeldingen, type Melding, type Meldingenoverzicht } from "./api";
import { letterlijk, oordeel } from "./oordeel";

const datum = (iso?: string) => {
  if (!iso) return "";

  const d = new Date(iso);

  if (Number.isNaN(d.getTime())) return iso;

  return new Intl.DateTimeFormat("nl-NL", { dateStyle: "medium", timeStyle: "short", timeZone: "Europe/Amsterdam" }).format(d);
};

// Waar de melding speelt, in de volgorde waarin een beheerder zoekt.
const waar = (labels: Record<string, string>) =>
  ["omgeving", "magazijn", "address", "doel", "code", "soort"]
    .filter((sleutel) => labels[sleutel])
    .map((sleutel) => `${sleutel} ${letterlijk(labels[sleutel])}`)
    .join(", ");

export function MeldingenPagina() {
  const [overzicht, setOverzicht] = useState<Meldingenoverzicht>();
  const [opgehaaldOm, setOpgehaaldOm] = useState<string>();
  const [fout, setFout] = useState<string>();

  const verversing = useVerversen((aanvaard) => {
    haalMeldingen().then(
      (o) => {
        if (!aanvaard()) return;

        setOverzicht(o);
        setOpgehaaldOm(new Date().toISOString());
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
      <Verversknop verversing={verversing} stand={datum(opgehaaldOm)} mislukt={fout !== undefined} />
      <nldd-spacer size="16" />
      {fout && (
        <nldd-banner
          variant="critical"
          text="De meldingen zijn niet opgehaald"
          supporting-text={opgehaaldOm ? `${fout}. Hieronder de stand van ${datum(opgehaaldOm)}.` : fout}
        />
      )}
      {!fout && !overzicht && <p>De meldingen worden opgehaald.</p>}
      {/* Afgezet tegen het moment van ophalen en niet tegen nu: na een lange pauze is de stand oud, en zou de
          monitoring ten onrechte zwijgen tot het verse antwoord er is. */}
      {!fout && overzicht && opgehaaldOm && oordeel(overzicht, new Date(opgehaaldOm)).map((o) => <Oordeelbanner key={o.tekst} oordeel={o} />)}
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
          <nldd-text-cell text={waar(m.labels)} />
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
