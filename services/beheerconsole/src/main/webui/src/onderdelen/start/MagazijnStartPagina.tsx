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
          Onder Wachtrij staan de berichten die het magazijn nog moet aanmelden bij zijn bestemmingen,
          en de aanmeldingen die definitief mislukt zijn.
        </p>
        <p>
          Onder Aansluiting staat of het magazijn in het stelseldocument staat, met welke naam en welk
          adres.
        </p>
        <p>
          Onder Afhankelijkheden staat of de diensten die het magazijn aanroept bereikbaar zijn, zoals de
          profielservice.
        </p>
        <p>Onder Controle op wissen staat of verwijderde berichten op tijd definitief gewist worden.</p>
        <p>
          Verkeer en fouten in de tijd staan in de dashboards van de monitoring. De meldingen die
          daaruit voortkomen, komen hier binnen, onder Meldingen.
        </p>
        <p>
          Onder Handelingen staat wie iets veranderde in dit portaal. Dat zie je met de rol beheerder of
          logboekinzage.
        </p>
      </nldd-rich-text>
    </nldd-simple-section>
  );
}
