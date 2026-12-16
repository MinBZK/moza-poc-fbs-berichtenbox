import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/rich-text";
import { useEffect } from "react";

/**
 * Voor een scherm waarvoor de gebruiker de rol niet heeft. De backend weigert de gegevens ook; dit
 * scherm zegt alleen waarom er niets te zien is, en wat eraan te doen is.
 */
export function GeenToegang({ naam, paginatitel }: { naam: string; paginatitel: string }) {
  // Een screenreader leest de titel van het tabblad voor; die moet zeggen dat er geen toegang is.
  useEffect(() => {
    document.title = `Geen toegang - ${paginatitel}`;

    return () => {
      document.title = paginatitel;
    };
  }, [paginatitel]);

  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>Geen toegang</h1>
      </nldd-title>
      <nldd-rich-text>
        <p>
          Je bent ingelogd als {naam}, maar je hebt in dit beheerportaal geen rol voor dit scherm. Vraag
          wie de gebruikers van dit portaal beheert om je een rol te geven.
        </p>
      </nldd-rich-text>
    </nldd-simple-section>
  );
}
