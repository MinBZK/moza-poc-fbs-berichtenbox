import "@nldd/design-system/banner";

/** Wat een onderdeel over zijn eigen gegevens zegt, op zijn scherm en op de startpagina. */
export interface Oordeel {
  variant: "critical" | "warning" | "neutral" | "success";
  tekst: string;
  toelichting?: string;
  /** Vervangt de toelichting op de startpagina, waar geen plaats is voor aanwijzingen. */
  kort?: string;
  /** De gegevens kwamen er niet, dus dit zegt niets over het onderdeel zelf. */
  nietOpgehaald?: boolean;
}

/** De stand van een scherm op de startpagina. */
export interface Stand {
  haal: () => Promise<Oordeel[]>;
  /** Voor gegevens die zelden veranderen en duur zijn om op te halen; anders gaat het mee met elke verversing. */
  hoogstensElkeMinuten?: number;
}

const ERNST: Oordeel["variant"][] = ["critical", "warning", "neutral", "success"];

// Bij gelijke ernst gaat een bekend probleem voor op gegevens die er niet kwamen.
const rang = (o: Oordeel) => ERNST.indexOf(o.variant) * 2 + (o.nietOpgehaald ? 1 : 0);

/** Het ergste eerst. */
export const opErnst = (oordelen: Oordeel[]) => [...oordelen].sort((a, b) => rang(a) - rang(b));

export const isErnstiger = (a: Oordeel, b: Oordeel) => ERNST.indexOf(a.variant) < ERNST.indexOf(b.variant);

/** Haalt gegevens op en oordeelt erover. Lukt dat niet, dan is dat het oordeel, met [kop] als tekst. */
export const beoordeel = <T,>(haal: () => Promise<T>, kop: string | ((fout: Error) => string), oordeel: (gegevens: T) => Oordeel[]): Promise<Oordeel[]> =>
  haal().then(
    (gegevens) => {
      try {
        return oordeel(gegevens);
      } catch (e) {
        // De bron antwoordde wel; wie daar gaat zoeken, vindt niets.
        console.error("Beoordelen mislukt", e);

        return [{ variant: "critical", tekst: "Dit portaal begrijpt de gegevens niet", toelichting: "Ververs de pagina; mogelijk is er een nieuwe versie", nietOpgehaald: true }];
      }
    },
    (e: Error) => [{ variant: "critical", tekst: typeof kop === "string" ? kop : kop(e), toelichting: e.message, nietOpgehaald: true }],
  );

export const Oordeelbanner = ({ oordeel: { variant, tekst, toelichting } }: { oordeel: Oordeel }) => (
  <nldd-banner variant={variant} text={tekst} supporting-text={toelichting} />
);
