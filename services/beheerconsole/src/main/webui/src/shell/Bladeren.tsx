import "@nldd/design-system/pagination";
import { useEvent } from "./event";

/** Bladert door [totaal] pagina's; [pagina] telt vanaf 0, zoals de API. */
export function Bladeren({ pagina, totaal, ga }: { pagina: number; totaal: number; ga: (pagina: number) => void }) {
  // Het component telt vanaf 1.
  const ref = useEvent<HTMLElementTagNameMap["nldd-pagination"], { page: number }>("page-change", (d) => ga(d.page - 1));

  return <nldd-pagination ref={ref} current={pagina + 1} total={totaal} />;
}
