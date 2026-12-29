import "@nldd/design-system/banner";

/** Wat een onderdeel over zijn eigen gegevens zegt, op zijn scherm en op de startpagina. */
export interface Oordeel {
  variant: "critical" | "warning" | "neutral" | "success";
  tekst: string;
  toelichting?: string;
  /** De gegevens kwamen er niet, dus dit zegt niets over het onderdeel zelf. */
  nietOpgehaald?: boolean;
}

/** De stand van een scherm op de startpagina. */
export interface Stand {
  haal: () => Promise<Oordeel[]>;
  /** Voor gegevens die zelden veranderen en duur zijn om op te halen: alleen bij het openen, en opnieuw na een fout. */
  eenmalig?: boolean;
}

const ERNST: Oordeel["variant"][] = ["critical", "warning", "neutral", "success"];

// Bij gelijke ernst gaat een bekend probleem voor op gegevens die er niet kwamen.
const rang = (o: Oordeel) => ERNST.indexOf(o.variant) * 2 + (o.nietOpgehaald ? 1 : 0);

/** Het ergste eerst. */
export const opErnst = (oordelen: Oordeel[]) => [...oordelen].sort((a, b) => rang(a) - rang(b));

/** Haalt gegevens op en oordeelt erover. Lukt dat niet, dan is dat het oordeel, met [kop] als tekst. */
export const beoordeel = <T,>(haal: () => Promise<T>, kop: string | ((fout: Error) => string), oordeel: (gegevens: T) => Oordeel[]): Promise<Oordeel[]> =>
  haal()
    .then(oordeel)
    .catch((e: Error) => [{ variant: "critical", tekst: typeof kop === "string" ? kop : kop(e), toelichting: e.message, nietOpgehaald: true }]);

export const Oordeelbanner = ({ oordeel: { variant, tekst, toelichting } }: { oordeel: Oordeel }) => (
  <nldd-banner variant={variant} text={tekst} supporting-text={toelichting} />
);
