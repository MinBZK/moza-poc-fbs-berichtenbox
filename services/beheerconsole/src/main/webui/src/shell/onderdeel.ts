import type { ReactNode } from "react";
import type { Ik, Rol } from "./ik";
import type { Stand } from "./oordeel";

/**
 * Eén scherm van een onderdeel. Het pad is relatief aan het basispad van de app. [rol] is de rol die
 * het scherm vraagt, of een lijst waarvan er een genoeg is; zonder rol staat het niet in het menu en toont
 * het "geen toegang". De backend eist dezelfde rol (`@RolesAllowed`), dit is alleen wat de gebruiker te zien krijgt.
 */
export interface Scherm {
  pad: string;
  rol: Rol | Rol[];
  menutekst: string;
  icoon?: string;
  inhoud: ReactNode;
  /** Staat het scherm met zijn stand op de startpagina, dan hoe die op te halen is. */
  stand?: Stand;
}

/**
 * Een onderdeel levert zijn eigen schermen en praat alleen met zijn eigen API. De shell kent
 * geen inhoud: een tweede onderdeel (bijvoorbeeld de schermen van het NMC-portaal) komt erbij
 * door het in de lijst van de app op te nemen.
 */
export interface Onderdeel {
  naam: string;
  schermen: Scherm[];
}

export const magZien = (ik: Ik, scherm: Scherm) => [scherm.rol].flat().some((rol) => ik.rollen.includes(rol));
