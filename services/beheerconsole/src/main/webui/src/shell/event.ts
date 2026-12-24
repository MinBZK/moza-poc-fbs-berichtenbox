import { useEffect, useRef } from "react";

/** De componenten melden een keuze met een eigen event; volgens hun typen koppel je dat via een ref. */
export function useEvent<E extends HTMLElement, T>(naam: string, verwerk: (detail: T) => void) {
  const ref = useRef<E>(null);
  const laatste = useRef(verwerk);

  useEffect(() => {
    laatste.current = verwerk;
  });

  useEffect(() => {
    const element = ref.current;
    const luister = (e: Event) => laatste.current((e as CustomEvent<T>).detail);

    element?.addEventListener(naam, luister);

    return () => element?.removeEventListener(naam, luister);
  }, [naam]);

  return ref;
}
