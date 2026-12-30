import { beforeEach, expect, test, vi } from "vitest";
import { onthoudNamen } from "./namen";

const NAMEN = { "1": "Dienst A" };
const MINUUT = 60_000;

beforeEach(() => {
  vi.useFakeTimers();
});

test("de namen worden vijf minuten onthouden", async () => {
  const haal = vi.fn(async () => NAMEN);
  const namen = onthoudNamen(haal);

  expect(await namen()).toEqual(NAMEN);
  await vi.advanceTimersByTimeAsync(5 * MINUUT - 1);
  await namen();
  expect(haal).toHaveBeenCalledTimes(1);

  await vi.advanceTimersByTimeAsync(1);
  await namen();
  expect(haal).toHaveBeenCalledTimes(2);
});

test("een fout geeft de namen die al bekend waren, en de volgende keer een nieuwe poging", async () => {
  const haal = vi.fn<() => Promise<Record<string, string>>>().mockRejectedValueOnce(new Error("weg")).mockResolvedValueOnce(NAMEN).mockRejectedValueOnce(new Error("weg"));
  const namen = onthoudNamen(haal);

  expect(await namen()).toEqual({});
  expect(await namen()).toEqual(NAMEN);
  await vi.advanceTimersByTimeAsync(5 * MINUUT);
  expect(await namen()).toEqual(NAMEN);
  expect(haal).toHaveBeenCalledTimes(3);
});

test("een trage bron houdt niets langer dan twee seconden op, en telt mee zodra hij antwoordt", async () => {
  let geef: (namen: Record<string, string>) => void = () => {};
  const haal = vi.fn(() => new Promise<Record<string, string>>((klaar) => (geef = klaar)));
  const namen = onthoudNamen(haal);
  const klaar = vi.fn();

  void namen().then(klaar);
  await vi.advanceTimersByTimeAsync(1_999);
  expect(klaar).not.toHaveBeenCalled();
  await vi.advanceTimersByTimeAsync(1);
  expect(klaar).toHaveBeenCalledWith({});

  const tweede = namen();
  geef(NAMEN);
  expect(await tweede).toEqual(NAMEN);
  expect(haal).toHaveBeenCalledTimes(1);
});
