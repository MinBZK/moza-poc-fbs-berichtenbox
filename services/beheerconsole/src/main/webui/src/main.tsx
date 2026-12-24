import "@nldd/design-system/styles";
import { portaal } from "@portaal";
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { BrowserRouter, Route, Routes } from "react-router-dom";
import { GeenToegang } from "./shell/GeenToegang";
import { haalIk, type Ik } from "./shell/ik";
import { NietGevonden } from "./shell/NietGevonden";
import { magZien } from "./shell/onderdeel";
import { Shell } from "./shell/Shell";
import { HERLADEN, SessieVerlopen } from "./shell/vraag";

const root = document.getElementById("root");

if (root === null) throw new Error("element #root ontbreekt in index.html");

document.title = portaal.paginatitel;

function toon(ik: Ik) {
  createRoot(root!).render(
    <StrictMode>
      <BrowserRouter basename={import.meta.env.BASE_URL}>
        <Shell titel={portaal.titel} ondertitel={portaal.ondertitel} onderdelen={portaal.onderdelen} ik={ik}>
          <Routes>
            {portaal.onderdelen.flatMap((onderdeel) =>
              onderdeel.schermen.map((scherm) => (
                <Route
                  key={scherm.pad}
                  path={scherm.pad}
                  element={magZien(ik, scherm) ? scherm.inhoud : <GeenToegang naam={ik.naam} paginatitel={portaal.paginatitel} />}
                />
              )),
            )}
            <Route path="*" element={<NietGevonden paginatitel={portaal.paginatitel} />} />
          </Routes>
        </Shell>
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
