import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/rich-text";

export function MagazijnStartPagina() {
  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>Beheer van het berichtenmagazijn</h1>
      </nldd-title>
      <nldd-rich-text>
        <p>
          Hier beheert een organisatie haar eigen berichtenmagazijn. Dit portaal draait naast dat
          magazijn en toont alleen gegevens van deze organisatie.
        </p>
        <p>
          Verkeer en fouten in de tijd staan in de dashboards van de monitoring. De meldingen die
          daaruit voortkomen, komen hier binnen, onder Meldingen.
        </p>
      </nldd-rich-text>
    </nldd-simple-section>
  );
}
