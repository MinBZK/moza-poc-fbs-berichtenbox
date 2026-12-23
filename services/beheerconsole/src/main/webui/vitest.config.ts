import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";

// Los van vite.config.ts: de tests gaan over de gedeelde schil en de schermen, niet over één portaal.
export default defineConfig({
  plugins: [react()],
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
