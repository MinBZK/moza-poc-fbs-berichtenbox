import react from "@vitejs/plugin-react";
import { createLogger } from "vite";
import { defineConfig } from "vitest/config";

// Het designsysteem levert sourcemaps zonder de bronnen erbij; dat geeft per bestand een waarschuwing
// waar wij niets aan kunnen doen, en tientallen regels waartussen een echte verdwijnt.
const logger = createLogger();
const { warnOnce } = logger;

logger.warnOnce = (bericht, opties) => {
  if (/@nldd\/design-system.*points to missing source files/.test(bericht)) return;

  warnOnce(bericht, opties);
};

// Los van vite.config.ts: de tests gaan over de gedeelde schil en de schermen, niet over één portaal.
export default defineConfig({
  plugins: [react()],
  customLogger: logger,
  test: {
    environment: "jsdom",
    include: ["src/**/*.test.{ts,tsx}"],
    setupFiles: ["src/test/opzet.ts"],
    restoreMocks: true,
    unstubGlobals: true,
    // Vitest laadt pakketten uit node_modules buiten Vite om; het designsysteem importeert CSS.
    server: { deps: { inline: [/@nldd\/design-system/] } },
  },
});
