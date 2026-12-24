import type { CSSProperties } from "react";

const ALLEEN_VOORGELEZEN: CSSProperties = {
  position: "absolute",
  width: 1,
  height: 1,
  margin: -1,
  overflow: "hidden",
  clipPath: "inset(50%)",
  whiteSpace: "nowrap",
};

// Staat er altijd: een schermlezer meldt een wijziging in dit element, maar niet elke meldt er een die gevuld
// binnenkomt. Bij verversen blijft de tekst gelijk, en is er niets te horen.
export function Voortgang({ laadt, bezig, klaar }: { laadt: boolean; bezig: string; klaar: string }) {
  return (
    <p role="status" style={laadt ? undefined : ALLEEN_VOORGELEZEN}>
      {laadt ? bezig : klaar}
    </p>
  );
}
