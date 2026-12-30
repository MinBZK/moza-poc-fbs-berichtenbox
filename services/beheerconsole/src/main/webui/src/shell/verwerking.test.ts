import { expect, test } from "vitest";
import { verwerking } from "./verwerking";

test.each([
  ["verwijderen berichtId=1a-2b", "verwijderen van bericht 1a-2b"],
  ["geval 12: status wijzigen berichtId=1a-2b", "geval 12: status wijzigen van bericht 1a-2b"],
  ["wissen berichtId=1a-2b, onbekend of het gewist is", "wissen van bericht 1a-2b, onbekend of het gewist is"],
  [
    "publiceren berichtId=1a-2b doel=aanmeld claimId=41 [aa:bb, cc:dd]",
    "publiceren van bericht 1a-2b naar Berichtenuitvraag, aanmelding 41, in het logboek: aa:bb, cc:dd",
  ],
  // Afgekapt op de breedte van de kolom.
  ["aanleveren berichtId=1a-2b [aa:b", "aanleveren van bericht 1a-2b, in het logboek: aa:b"],
  ["iets anders", "iets anders"],
  ["", ""],
])("'%s' heet '%s'", (tekst, leesbaar) => {
  expect(verwerking(tekst)).toBe(leesbaar);
});
