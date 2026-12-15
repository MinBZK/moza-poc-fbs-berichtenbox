import { fileURLToPath } from "node:url";
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// Welk beheerportaal deze build is. Quinoa geeft het door uit de build-time-property
// beheerconsole.portaal, zodat backend en schermen hetzelfde portaal zijn. `@portaal` wijst naar het
// bestand van dat portaal; wat alleen het andere portaal importeert, komt niet in de bundel. Geen
// standaardwaarde: een build zonder keuze zou stil het verkeerde portaal kunnen opleveren.
const PORTALEN = ["stelsel", "magazijn"];
const portaal = process.env.BEHEERCONSOLE_PORTAAL;

if (portaal === undefined || !PORTALEN.includes(portaal)) {
  throw new Error(`BEHEERCONSOLE_PORTAAL moet een van ${PORTALEN.join(", ")} zijn, niet '${portaal ?? ""}'`);
}

// Vite zet het basispad in de asset-adressen en de router leest het terug via
// import.meta.env.BASE_URL; het komt uit BEHEERCONSOLE_BASE. Draait de console onder een subpad,
// dan moet quarkus.http.root-path mee.
export default defineConfig({
  base: process.env.BEHEERCONSOLE_BASE ?? "/",
  plugins: [react()],
  resolve: {
    alias: {
      "@portaal": fileURLToPath(new URL(`./src/portalen/${portaal}.tsx`, import.meta.url)),
    },
  },
  build: {
    outDir: "dist",
    // Geen data:-URL's voor fonts en media: font-src en media-src vallen terug op default-src 'self'.
    assetsInlineLimit: 0,
  },
});
