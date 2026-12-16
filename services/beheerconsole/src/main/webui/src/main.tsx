import "@nldd/design-system/styles";
import { portaal } from "@portaal";
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { BrowserRouter, Route, Routes } from "react-router-dom";
import { GeenToegang } from "./shell/GeenToegang";
import { haalIk, type Ik } from "./shell/ik";
import { NietGevonden } from "./shell/NietGevonden";
import { Shell } from "./shell/Shell";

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
                  element={ik.rollen.includes(scherm.rol) ? scherm.inhoud : <GeenToegang naam={ik.naam} />}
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

// Zonder antwoord op "wie ben ik" valt er niets te tonen: dan staat de fout op de pagina.
haalIk().then(toon, (fout: Error) => {
  root.textContent = `Het beheerportaal kon niet starten: ${fout.message}`;
});
