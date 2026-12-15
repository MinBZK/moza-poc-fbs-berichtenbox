import "@nldd/design-system/styles";
import { portaal } from "@portaal";
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { BrowserRouter, Route, Routes } from "react-router-dom";
import { NietGevonden } from "./shell/NietGevonden";
import { Shell } from "./shell/Shell";

const root = document.getElementById("root");

if (root === null) throw new Error("element #root ontbreekt in index.html");

document.title = portaal.paginatitel;

createRoot(root).render(
  <StrictMode>
    <BrowserRouter basename={import.meta.env.BASE_URL}>
      <Shell titel={portaal.titel} ondertitel={portaal.ondertitel} onderdelen={portaal.onderdelen}>
        <Routes>
          {portaal.onderdelen.flatMap((onderdeel) =>
            onderdeel.schermen.map((scherm) => (
              <Route key={scherm.pad} path={scherm.pad} element={scherm.inhoud} />
            )),
          )}
          <Route path="*" element={<NietGevonden paginatitel={portaal.paginatitel} />} />
        </Routes>
      </Shell>
    </BrowserRouter>
  </StrictMode>,
);
