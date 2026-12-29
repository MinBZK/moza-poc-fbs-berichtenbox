import { vraag } from "./vraag";

/** De rollen in een beheerportaal; de typen volgen het schema `Ik` in beheerconsole-api.yaml. */
export type Rol = "meekijker" | "beheerder" | "logboekinzage";

export interface Ik {
  naam: string;
  rollen: Rol[];
  /** De OIN van het eigen magazijn; ontbreekt in het stelselportaal. */
  oin?: string;
}

export async function haalIk(): Promise<Ik> {
  const antwoord = await vraag("api/v1/ik");

  if (!antwoord.ok) throw new Error(`het portaal kon niet nagaan wie er ingelogd is (${antwoord.status})`);

  return antwoord.json();
}
