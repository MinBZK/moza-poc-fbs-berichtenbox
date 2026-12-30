import type { Rol } from "./ik";
import { createContext, type ReactNode, useContext, useEffect } from "react";

interface Portaalgegevens {
  paginatitel: string;
  /** Van welke organisatie dit portaal is; ontbreekt als het portaal niet van één organisatie is, of zolang dat niet bekend is. */
  organisatie?: string;
  /** De rollen van wie er ingelogd is. */
  rollen?: Rol[];
}

const Gegevens = createContext<Portaalgegevens>({ paginatitel: "Beheerportaal" });

export const PortaalgegevensProvider = ({ paginatitel, organisatie, rollen, children }: Portaalgegevens & { children: ReactNode }) => (
  <Gegevens value={{ paginatitel, organisatie, rollen }}>{children}</Gegevens>
);

export const useOrganisatie = () => useContext(Gegevens).organisatie;

/** Of de gebruiker [rol] heeft. Alleen voor wat het scherm toont: de backend eist de rol zelf. */
export const useHeeftRol = (rol: Rol) => useContext(Gegevens).rollen?.includes(rol) ?? false;

/**
 * Zet de titel van het tabblad op [kop], gevolgd door de organisatie en het portaal. Een screenreader leest hem
 * voor, en wie meer portalen open heeft, houdt ze zo uit elkaar (WCAG 2.4.2).
 */
export function useTabtitel(kop: string) {
  const { paginatitel, organisatie } = useContext(Gegevens);

  useEffect(() => {
    document.title = [kop, organisatie, paginatitel].filter(Boolean).join(" - ");
  }, [kop, paginatitel, organisatie]);
}
