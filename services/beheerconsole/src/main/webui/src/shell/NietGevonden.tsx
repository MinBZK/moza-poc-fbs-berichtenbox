import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/rich-text";
import "@nldd/design-system/link";
import { useEffect } from "react";
import { Link } from "react-router-dom";

/**
 * Voor een pad zonder scherm, zoals een getypt adres met een fout of een link naar een scherm van
 * het andere portaal. Zonder deze route blijft de pagina leeg.
 */
export function NietGevonden({ paginatitel }: { paginatitel: string }) {
  // Een screenreader leest de titel van het tabblad voor; die moet zeggen dat de pagina er niet is.
  useEffect(() => {
    document.title = `Pagina niet gevonden - ${paginatitel}`;

    return () => {
      document.title = paginatitel;
    };
  }, [paginatitel]);

  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>Deze pagina bestaat niet</h1>
      </nldd-title>
      <nldd-rich-text>
        <p>Deze pagina bestaat niet in dit beheerportaal. Controleer het adres of ga naar de startpagina.</p>
      </nldd-rich-text>
      <nldd-link size="md">
        <Link to="/">Naar de startpagina</Link>
      </nldd-link>
    </nldd-simple-section>
  );
}
