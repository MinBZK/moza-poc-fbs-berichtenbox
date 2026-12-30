import { isTijdstip } from "./datum";

/**
 * Weigert een antwoord dat niet te beoordelen is: zonder leesbaar [opgesteldOp], of met hetzelfde als het vorige van
 * [pad]. Alle tijden in een antwoord schuiven samen op, dus een antwoord dat onderweg bewaard wordt, zou anders altijd
 * in orde blijven. Op gelijkheid en niet op "ouder dan": bij overlappende verzoeken kan het oudste later aankomen.
 */
export function eisVers(pad: string, opgesteldOp: string | undefined) {
  if (!isTijdstip(opgesteldOp)) throw new Error("dit portaal begrijpt het antwoord niet; laad de pagina opnieuw, mogelijk is er een andere versie");

  const sleutel = `opgesteld ${pad}`;

  if (sessionStorage.getItem(sleutel) === opgesteldOp) {
    throw new Error("er kwam een oud antwoord terug; mogelijk bewaart iets tussen de browser en het portaal de antwoorden");
  }

  sessionStorage.setItem(sleutel, opgesteldOp);
}
