import { beoordeel, type Oordeel } from "../../shell/oordeel";
import { haalWissen, type Wisoverzicht } from "./api";

const GEVOLGEN: [soort: string, gevolg: string][] = [
  [
    "wissen",
    "Een bericht dat niet gewist is, komt de volgende ronde weer aan de beurt. Staat er LDV_WISSEN_ONTBREEKT in de log, dan kan het toch gewist zijn, zonder registratie in het logboek.",
  ],
  ["logboek", "Van een gewist bericht ontbreekt de registratie in het logboek; die komt niet vanzelf."],
  ["ronde", "Een ronde stopte voortijdig; de volgende gaat verder waar deze bleef."],
];

const ZOEK = "Laat de technisch beheerder in de log van het magazijn zoeken op hard-delete";

const TE_LANG = "Er kunnen berichten langer bewaard blijven dan de bewaartermijn.";

export function oordeel({ ingericht, omgeving, stand, fouten = [] }: Wisoverzicht): Oordeel {
  if (!ingericht) {
    return {
      variant: "neutral",
      tekst: "Het wissen is hier niet te zien",
      kort: "Dit portaal heeft geen verbinding met de monitoring",
      toelichting: "Dit portaal heeft geen verbinding met de monitoring. Stel BEHEERPORTAAL_PROMETHEUS_URL in.",
    };
  }

  const gevolgen = GEVOLGEN.filter(([soort]) => fouten.some((f) => f.soort === soort)).map(([, gevolg]) => gevolg);

  switch (stand) {
    case "LOOPT":
      return { variant: "success", tekst: "Het wissen loopt" };
    case "FOUTEN": {
      const uitleg = fouten.length === 0 ? ["De laatste ronde had fouten; in het laatste etmaal zijn er geen gemeten."] : gevolgen;

      return {
        variant: "warning",
        tekst: "Bij het wissen ging iets mis",
        kort: "Op het scherm staat wat er misging en wat je kunt doen",
        toelichting: [...uitleg, `${ZOEK} en LDV_WISSEN_ONTBREEKT.`].join(" "),
      };
    }
    case "LOOPT_ACHTER":
      return {
        variant: "critical",
        tekst: "Het wissen loopt meer dan twee dagen achter",
        kort: TE_LANG,
        toelichting: [TE_LANG, ...gevolgen, `${ZOEK} en LDV_WISSEN_ONTBREEKT.`].join(" "),
      };
    case "STAAT_STIL":
      return {
        variant: "critical",
        tekst: "Het wissen staat stil",
        kort: TE_LANG,
        toelichting: [TE_LANG, ...gevolgen, `${ZOEK}. Staat daar niets van de laatste nacht, dan is de ronde niet gestart of niet afgemaakt.`].join(" "),
      };
    case "NOG_GEEN_RONDE":
      return {
        variant: "neutral",
        tekst: "Er is nog geen ronde gemeten",
        toelichting: "Waarschijnlijk draait het magazijn nog maar kort.",
      };
    case "GEEN_MEETGEGEVENS":
      return {
        variant: "warning",
        tekst: "Er zijn geen meetgegevens van je magazijn",
        toelichting: `De monitoring meet nu niets in de omgeving ${omgeving}. Staat het magazijn aan, en leest de monitoring deze omgeving?`,
      };
    default:
      return {
        variant: "warning",
        tekst: "Dit scherm kent de stand van het wissen niet",
        toelichting: "Ververs de pagina; mogelijk is er een nieuwe versie.",
      };
  }
}

export const haalStand = () => beoordeel(haalWissen, "De gegevens over het wissen zijn niet opgehaald", (wissen) => [oordeel(wissen)]);
