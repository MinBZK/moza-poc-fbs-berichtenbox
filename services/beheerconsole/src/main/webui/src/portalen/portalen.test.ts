import { expect, test } from "vitest";
import { portaal as magazijn } from "./magazijn";
import { portaal as stelsel } from "./stelsel";

// Het menu vouwt achteraan in wat niet past; een lopende melding moet je zien zonder te zoeken.
test.each([
  ["magazijn", magazijn],
  ["stelsel", stelsel],
])("in het portaal %s staan de meldingen direct na de start", (_, portaal) => {
  expect(portaal.onderdelen.flatMap((o) => o.schermen).slice(0, 2).map((s) => s.pad)).toEqual(["/", "/meldingen"]);
});

test("alleen het magazijnportaal is van één organisatie", () => {
  expect(magazijn.haalOrganisatie).toBeDefined();
  expect(stelsel.haalOrganisatie).toBeUndefined();
});
