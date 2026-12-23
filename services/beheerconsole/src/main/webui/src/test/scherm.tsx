import { act, type ReactNode } from "react";
import { createRoot, type Root } from "react-dom/client";
import { vi } from "vitest";

let root: Root | undefined;

/** Toont [inhoud] in het document en wacht tot de eerste antwoorden verwerkt zijn. */
export async function toon(inhoud: ReactNode): Promise<HTMLElement> {
  const houder = document.createElement("div");

  document.body.append(houder);
  root = createRoot(houder);
  await act(async () => root!.render(inhoud));
  await act(async () => {});

  return houder;
}

export async function ruimOp() {
  await act(async () => root?.unmount());
  root = undefined;
  document.body.replaceChildren();
}

/** Zet de nagebootste klok vooruit, inclusief wat daardoor opgehaald wordt. */
export const wacht = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));

export async function meld(element: Element | null, event: Event) {
  if (element === null) throw new Error("het element staat niet op het scherm");

  await act(async () => {
    element.dispatchEvent(event);
  });
}

export const klik = (element: Element | null) => meld(element, new MouseEvent("click", { bubbles: true, composed: true }));

export const json = (inhoud: unknown, status = 200) =>
  new Response(JSON.stringify(inhoud), { status, headers: { "Content-Type": "application/json" } });

/** Elk verzoek van het scherm gaat naar [antwoord], met het pad en de query. */
export function bootsApiNa(antwoord: (pad: string) => Response | Promise<Response>) {
  const api = vi.fn(async (pad: string) => antwoord(pad));

  vi.stubGlobal("fetch", api);

  return api;
}

/** Wat een gebruiker leest: de gewone tekst plus de teksten die in attributen van het designsysteem staan. */
export const tekst = (houder: Element) =>
  [
    houder.textContent,
    ...[...houder.querySelectorAll("[text], [supporting-text]")].flatMap((e) => [e.getAttribute("text"), e.getAttribute("supporting-text")]),
  ]
    .filter(Boolean)
    .join("\n");
