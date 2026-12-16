import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/rich-text";

/**
 * Voor een scherm waarvoor de gebruiker de rol niet heeft. De backend weigert de gegevens ook; dit
 * scherm zegt alleen waarom er niets te zien is, en wat eraan te doen is.
 */
export function GeenToegang({ naam }: { naam: string }) {
  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>Geen toegang</h1>
      </nldd-title>
      <nldd-rich-text>
        <p>
          Je bent ingelogd als {naam}, maar je hebt in dit beheerportaal geen rol voor dit scherm. Vraag
          een beheerder van het portaal om je een rol te geven.
        </p>
      </nldd-rich-text>
    </nldd-simple-section>
  );
}
