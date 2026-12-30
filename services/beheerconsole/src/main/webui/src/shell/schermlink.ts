import type { MouseEvent } from "react";
import { useLocation, useNavigate } from "react-router-dom";

/**
 * De eigenschappen van een link naar een eigen scherm. Het is een echte link, zodat openen in een nieuw tabblad blijft
 * werken; een gewone klik blijft binnen de app in plaats van de pagina opnieuw te laden.
 */
export function useSchermlink() {
  const navigeer = useNavigate();
  const { pathname } = useLocation();

  return (pad: string) => ({
    href: import.meta.env.BASE_URL + pad.replace(/^\//, ""),
    onClick: (event: MouseEvent) => {
      if (event.metaKey || event.ctrlKey || event.shiftKey || event.button !== 0) return;

      event.preventDefault();
      // Een klik op het open scherm is geen stap waar de terugknop langs hoeft.
      navigeer(pad, { replace: pad === pathname });
    },
  });
}
