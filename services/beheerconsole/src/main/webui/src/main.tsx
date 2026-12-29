import "@nldd/design-system/styles";
import { portaal } from "@portaal";
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { BrowserRouter } from "react-router-dom";
import { Beheerportaal } from "./shell/Beheerportaal";
import { haalIk, type Ik } from "./shell/ik";
import { HERLADEN, SessieVerlopen } from "./shell/vraag";

const root = document.getElementById("root");

if (root === null) throw new Error("element #root ontbreekt in index.html");

document.title = portaal.paginatitel;

function toon(ik: Ik) {
  createRoot(root!).render(
    <StrictMode>
      <BrowserRouter basename={import.meta.env.BASE_URL}>
        <Beheerportaal portaal={portaal} ik={ik} />
      </BrowserRouter>
    </StrictMode>,
  );
}

// Zonder antwoord op "wie ben ik" valt er niets te tonen: dan staat de fout op de pagina, als melding
// die een screenreader direct voorleest.
haalIk().then(toon, (fout: Error) => {
  const melding = document.createElement("p");

  melding.setAttribute("role", "alert");
  melding.textContent = `Het beheerportaal kon niet starten: ${fout.message}`;

  if (fout instanceof SessieVerlopen) {
    // Wie zelf opnieuw inlogt, wil niet de grens van één herlaad per minuut tegenkomen.
    sessionStorage.removeItem(HERLADEN);
    const link = document.createElement("a");

    link.href = import.meta.env.BASE_URL;
    link.textContent = "Opnieuw inloggen";
    melding.append(". ", link);
  }

  root.replaceChildren(melding);
});
