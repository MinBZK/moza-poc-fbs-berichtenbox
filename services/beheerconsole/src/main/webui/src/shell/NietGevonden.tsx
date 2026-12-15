import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/rich-text";

/**
 * Voor een pad zonder scherm, zoals een link naar een scherm van het andere portaal. Zonder deze
 * route bleef de pagina leeg.
 */
export function NietGevonden() {
  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>Deze pagina bestaat niet</h1>
      </nldd-title>
      <nldd-rich-text>
        <p>
          Deze pagina hoort niet bij dit beheerportaal. <a href={import.meta.env.BASE_URL}>Naar de startpagina</a>
        </p>
      </nldd-rich-text>
    </nldd-simple-section>
  );
}
