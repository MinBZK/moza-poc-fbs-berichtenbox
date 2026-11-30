import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/banner";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/cell";
import "@nldd/design-system/badge";
import "@nldd/design-system/link";
import { useEffect, useState } from "react";
import { haalMeldingen, type Melding } from "./api";

// Alertmanager stuurt een lopende melding elke paar uur opnieuw; nieuwe en herstelde komen binnen
// een halve minuut. Elke halve minuut verversen houdt het scherm bij zonder het te laten knipperen.
const VERVERSEN_MS = 30_000;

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
    .map((sleutel) => `${sleutel} ${labels[sleutel]}`)
    .join(", ");

export function MeldingenPagina() {
  const [meldingen, setMeldingen] = useState<Melding[]>();
  const [fout, setFout] = useState<string>();

  useEffect(() => {
    const ververs = () =>
      haalMeldingen().then(
        (m) => {
          setMeldingen(m);
          setFout(undefined);
        },
        (e: Error) => setFout(e.message),
      );

    ververs();

    const timer = window.setInterval(ververs, VERVERSEN_MS);

    return () => window.clearInterval(timer);
  }, []);

  const lopend = meldingen?.filter((m) => m.status === "ACTIEF").length ?? 0;

  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>Meldingen</h1>
      </nldd-title>
      {fout && <nldd-banner variant="critical" text="Geen meldingen" supporting-text={fout} />}
      {!fout && !meldingen && <p>De meldingen worden opgehaald.</p>}
      {meldingen && lopend > 0 && (
        <nldd-banner variant="warning" text={lopend === 1 ? "Er loopt een melding" : `Er lopen ${lopend} meldingen`} />
      )}
      {meldingen && lopend === 0 && <nldd-banner variant="success" text="Er lopen geen meldingen" />}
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
            {m.status === "ACTIEF" ? (
              <nldd-badge color={m.ernst === "critical" ? "critical" : "warning"} text={m.ernst === "critical" ? "Kritiek" : "Waarschuwing"} />
            ) : (
              <nldd-badge color="success" text="Opgelost" />
            )}
          </nldd-cell>
          <nldd-text-cell row-header text={m.samenvatting ?? m.naam} supporting-text={m.beschrijving} overline={m.naam} />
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
