import { createContext, type ReactNode, useContext, useEffect } from "react";

interface Portaalgegevens {
  paginatitel: string;
  /** Van welke organisatie dit portaal is; ontbreekt als het portaal niet van één organisatie is, of zolang dat niet bekend is. */
  organisatie?: string;
}

const Gegevens = createContext<Portaalgegevens>({ paginatitel: "Beheerportaal" });

export const PortaalgegevensProvider = ({ paginatitel, organisatie, children }: Portaalgegevens & { children: ReactNode }) => (
  <Gegevens value={{ paginatitel, organisatie }}>{children}</Gegevens>
);

export const useOrganisatie = () => useContext(Gegevens).organisatie;

/**
 * Zet de titel van het tabblad op [kop], gevolgd door het portaal en de organisatie. Een screenreader leest hem
 * voor, en wie meer portalen open heeft, houdt ze zo uit elkaar (WCAG 2.4.2).
 */
export function useTabtitel(kop: string) {
  const { paginatitel, organisatie } = useContext(Gegevens);

  useEffect(() => {
    document.title = [kop, paginatitel, organisatie].filter(Boolean).join(" - ");
  }, [kop, paginatitel, organisatie]);
}
