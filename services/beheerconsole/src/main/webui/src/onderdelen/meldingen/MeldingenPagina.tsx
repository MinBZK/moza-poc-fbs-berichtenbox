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
import { useVerversen, Verversknop } from "../../shell/verversen";
import { haalMeldingen, type Melding, type Meldingenoverzicht } from "./api";

// De hartslag van de monitoring komt elke minuut; tien minuten stilte is geen toeval meer.
const HARTSLAG_MAX_MS = 10 * 60_000;

const datum = (iso?: string) => {
  if (!iso) return "";

  const d = new Date(iso);

  if (Number.isNaN(d.getTime())) return iso;

  return new Intl.DateTimeFormat("nl-NL", { dateStyle: "medium", timeStyle: "short", timeZone: "Europe/Amsterdam" }).format(d);
};

const tijd = (iso: string) =>
  new Intl.DateTimeFormat("nl-NL", { timeStyle: "short", timeZone: "Europe/Amsterdam" }).format(new Date(iso));

// NLDD maakt `**…**` in een tekstattribuut vet; tekst van buiten hoort letterlijk te blijven. Een
// woordscheiding zonder breedte tussen de sterretjes breekt die opmaak zonder iets te laten zien.
const letterlijk = (tekst?: string) => tekst?.replaceAll("**", "*\u200B*");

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
  const lopend = meldingen?.filter((m) => m.status === "ACTIEF").length ?? 0;
  // Afgezet tegen het moment van ophalen en niet tegen nu: na een lange pauze is de stand oud, en zou de
  // monitoring ten onrechte zwijgen tot het verse antwoord er is.
  const toen = opgehaaldOm ? new Date(opgehaaldOm).getTime() : 0;
  // Kort na een herstart van de console kan een lopende melding nog ontbreken.
  const onvolledig = overzicht !== undefined && toen < new Date(overzicht.volledigVanaf).getTime();
  const hartslag = overzicht?.laatsteHartslag;
  const monitoringStil = hartslag !== undefined && toen - new Date(hartslag).getTime() > HARTSLAG_MAX_MS;
  // Nooit een hartslag sinds de start: na de herhaaltermijn en nog tien minuten is dat geen opstarten
  // meer maar een keten die zwijgt (een fout token, een ontbrekende netwerkregel).
  const nooitHartslag =
    overzicht !== undefined &&
    hartslag === undefined &&
    toen > new Date(overzicht.volledigVanaf).getTime() + HARTSLAG_MAX_MS;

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
      {!fout && monitoringStil && hartslag && (
        <nldd-banner
          variant="critical"
          text={`De monitoring zwijgt sinds ${tijd(hartslag)}`}
          supporting-text="Prometheus of Alertmanager staat mogelijk stil: zolang komt er van geen enkele regel een melding."
        />
      )}
      {!fout && overzicht && !onvolledig && hartslag === undefined && (
        <nldd-banner
          variant={nooitHartslag ? "critical" : "neutral"}
          text="Nog geen hartslag van de monitoring"
          supporting-text="Sinds de start kwam er geen teken van leven van Alertmanager. Zonder monitoring komen hier geen meldingen."
        />
      )}
      {!fout && overzicht && lopend > 0 && (
        <nldd-banner variant="warning" text={lopend === 1 ? "Er loopt een melding" : `Er lopen ${lopend} meldingen`} />
      )}
      {!fout && overzicht && onvolledig && (
        <nldd-banner
          variant="neutral"
          text="De lijst is mogelijk nog niet volledig"
          supporting-text={`De console is net gestart. Lopende meldingen komen uiterlijk om ${tijd(overzicht.volledigVanaf)} opnieuw binnen.`}
        />
      )}
      {!fout && overzicht && !onvolledig && !monitoringStil && hartslag !== undefined && lopend === 0 && (
        <nldd-banner variant="success" text="Er lopen geen meldingen" />
      )}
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
