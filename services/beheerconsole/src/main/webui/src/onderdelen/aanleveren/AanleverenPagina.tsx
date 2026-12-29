import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/banner";
import "@nldd/design-system/rich-text";
import "@nldd/design-system/spacer";
import "@nldd/design-system/form";
import "@nldd/design-system/form-field";
import "@nldd/design-system/form-actions";
import "@nldd/design-system/validation-list";
import "@nldd/design-system/dropdown";
import "@nldd/design-system/text-field";
import "@nldd/design-system/multi-line-text-field";
import "@nldd/design-system/file-field";
import "@nldd/design-system/date-field";
import "@nldd/design-system/time-field";
import "@nldd/design-system/button";
import { type FormEvent, useRef, useState } from "react";
import { datum } from "../../shell/datum";
import { useOrganisatie } from "../../shell/portaalgegevens";
import { type Aanlevering, leverAan, NietBekend } from "./api";
import { leesFormulier } from "./formulier";

type Uitkomst = { gelukt: Aanlevering } | { fout: Error };

export function AanleverenPagina() {
  const organisatie = useOrganisatie();
  const [bezig, setBezig] = useState(false);
  const [uitkomst, setUitkomst] = useState<Uitkomst>();
  // Een tweede klik kan binnenkomen voordat React de knop heeft bijgewerkt, en zou een tweede bericht geven.
  const onderweg = useRef(false);

  const verstuur = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();

    if (onderweg.current) return;

    const formulier = e.currentTarget;

    onderweg.current = true;
    setBezig(true);
    setUitkomst(undefined);

    try {
      const gelukt = await leverAan(await leesFormulier(formulier));

      formulier.reset();
      setUitkomst({ gelukt });
    } catch (fout) {
      setUitkomst({ fout: fout as Error });
    } finally {
      onderweg.current = false;
      setBezig(false);
    }
  };

  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>Bericht aanleveren</h1>
      </nldd-title>
      <nldd-rich-text>
        <p>
          Lever met de hand een bericht aan bij het magazijn van je organisatie, bijvoorbeeld als jullie eigen systeem
          dat niet kan. De afzender is altijd <strong>{organisatie ?? "je eigen organisatie"}</strong>. Een aangeleverd bericht kun je niet terughalen. Bij
          Handelingen staat daarna dat jij dit deed.
        </p>
      </nldd-rich-text>
      <nldd-spacer size="24" />
      <nldd-form name="aanleveren" autocomplete="off">
        <form onSubmit={verstuur}>
          <Velden />
          <div role="status">
            {bezig && <p>Het bericht wordt aangeleverd.</p>}
          </div>
          <Melding uitkomst={uitkomst} />
          <nldd-form-actions>
            <nldd-button type="submit" appearance="primary" text="Bericht aanleveren" loading={bezig || undefined} />
          </nldd-form-actions>
        </form>
      </nldd-form>
    </nldd-simple-section>
  );
}

// Zonder spellingcontrole: sommige browsers sturen de tekst daarvoor naar hun leverancier, en hier staan een BSN en
// de inhoud van een bericht.
function Velden() {
  return (
    <>
      <nldd-form-field label="Soort nummer van de ontvanger">
        <nldd-dropdown required>
          <select name="type" defaultValue="">
            <option value="" disabled>
              Kies een soort
            </option>
            <option value="BSN">BSN</option>
            <option value="RSIN">RSIN</option>
            <option value="KVK">KVK-nummer</option>
            <option value="OIN">OIN</option>
          </select>
        </nldd-dropdown>
        <nldd-validation-list>
          <nldd-validation-item id="type-gekozen" required>
            Kies een soort
          </nldd-validation-item>
        </nldd-validation-list>
      </nldd-form-field>
      <nldd-form-field label="Nummer van de ontvanger" supporting-label="8 tot 20 cijfers">
        <nldd-text-field name="waarde" no-spellcheck required keyboard="numeric" autocomplete="off" />
        <nldd-validation-list>
          <nldd-validation-item id="waarde-cijfers" match="^\s*[0-9]{8,20}\s*$">
            8 tot 20 cijfers, zonder punten of spaties ertussen
          </nldd-validation-item>
        </nldd-validation-list>
      </nldd-form-field>
      <nldd-form-field label="Onderwerp">
        <nldd-text-field name="onderwerp" no-spellcheck required maxlength={255} autocomplete="off" />
        <nldd-validation-list />
      </nldd-form-field>
      <nldd-form-field label="Bericht">
        <nldd-multi-line-text-field name="inhoud" no-spellcheck required rows={8} />
        <nldd-validation-list />
      </nldd-form-field>
      <nldd-form-field label="Bijlagen" optional help-text="Alleen pdf, samen hoogstens 25 MB.">
        <nldd-file-field name="bijlagen" multiple accept="application/pdf,.pdf" />
      </nldd-form-field>
      <nldd-form-field label="Datum waarop de ontvanger het bericht krijgt" supporting-label="dd-mm-jjjj" optional help-text="Leeg: meteen.">
        <nldd-date-field name="datum" />
        <nldd-validation-list />
      </nldd-form-field>
      <nldd-form-field label="Tijd op die datum" supporting-label="uu:mm" optional help-text="Nederlandse tijd. Leeg: aan het begin van de dag.">
        <nldd-time-field name="tijd" />
        <nldd-validation-list />
      </nldd-form-field>
    </>
  );
}

function Melding({ uitkomst }: { uitkomst?: Uitkomst }) {
  if (!uitkomst) return null;

  if ("gelukt" in uitkomst) {
    const { berichtId, publicatietijdstip } = uitkomst.gelukt;

    return (
      <nldd-banner
        variant="success"
        text="Het bericht is aangeleverd"
        supporting-text={`De ontvanger krijgt het vanaf ${datum(publicatietijdstip)}. Nummer van het bericht: ${berichtId}.`}
      />
    );
  }

  const { fout } = uitkomst;

  return fout instanceof NietBekend ? (
    <nldd-banner variant="warning" text="Het is niet bekend of het bericht is aangeleverd" supporting-text={fout.message} />
  ) : (
    <nldd-banner variant="critical" text="Het bericht is niet aangeleverd" supporting-text={fout.message} />
  );
}
