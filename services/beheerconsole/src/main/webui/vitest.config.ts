import react from "@vitejs/plugin-react";
import { readFile } from "node:fs/promises";
import type { Plugin } from "vite";
import { defineConfig } from "vitest/config";

const DESIGNSYSTEEM = /@nldd\/design-system\/.*\.js$/;

// Het designsysteem levert sourcemaps zonder de bronnen erbij. Dat geeft per bestand een waarschuwing
// waar wij niets aan kunnen doen, en tientallen regels waartussen een echte verdwijnt.
const zonderSourcemap: Plugin = {
  name: "designsysteem-zonder-sourcemap",
  enforce: "pre",
  async load(id) {
    if (!DESIGNSYSTEEM.test(id)) return;

    return { code: (await readFile(id, "utf8")).replace(/^\/\/# sourceMappingURL=.*$/m, ""), map: null };
  },
};

// Los van vite.config.ts: de tests gaan over de gedeelde schil en de schermen, niet over één portaal.
export default defineConfig({
  plugins: [zonderSourcemap, react()],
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
