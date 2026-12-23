import "@nldd/design-system/button";
import { useEffect, useRef, useState } from "react";

const VERVERSEN_MS = 30_000;

export interface Verversing {
  gepauzeerd: boolean;
  wissel: () => void;
}

/**
 * Roept [haal] aan bij het openen, bij elke nieuwe [sleutel], en daarna elke halve minuut zolang de
 * gebruiker niet pauzeert. `actueel()` is `false` zodra de sleutel veranderde of het scherm weg is: een
 * antwoord van daarvoor hoort het scherm niet meer te wijzigen.
 *
 * De pauze geldt voor dit scherm en niet langer dan het openstaat, zodat niemand een andere keer
 * ongemerkt naar een oude stand kijkt.
 */
export function useVerversen(haal: (actueel: () => boolean) => void, sleutel = ""): Verversing {
  const [gepauzeerd, setGepauzeerd] = useState(false);
  const nieuwste = useRef(haal);
  const actueel = useRef<() => boolean>(() => false);

  useEffect(() => {
    nieuwste.current = haal;
  });

  useEffect(() => {
    let geldig = true;
    const isActueel = () => geldig;

    actueel.current = isActueel;
    nieuwste.current(isActueel);

    return () => {
      geldig = false;
    };
  }, [sleutel]);

  useEffect(() => {
    if (gepauzeerd) return;

    const timer = window.setInterval(() => nieuwste.current(actueel.current), VERVERSEN_MS);

    return () => window.clearInterval(timer);
  }, [sleutel, gepauzeerd]);

  const wissel = () => {
    // Na het hervatten staat er meteen weer een verse stand.
    if (gepauzeerd) nieuwste.current(actueel.current);

    setGepauzeerd(!gepauzeerd);
  };

  return { gepauzeerd, wissel };
}

/** De knop bij [useVerversen]; [stand] is de tijd van de getoonde gegevens, als die er zijn. */
export function Verversknop({ verversing: { gepauzeerd, wissel }, stand }: { verversing: Verversing; stand?: string }) {
  const uitleg = gepauzeerd
    ? `Het verversen staat stil.${stand ? ` Dit is de stand van ${stand}.` : ""}`
    : "Dit scherm ververst elke halve minuut.";

  return (
    <>
      <p>{uitleg}</p>
      <nldd-button
        size="sm"
        appearance="secondary"
        start-icon={gepauzeerd ? "play" : "pause"}
        text={gepauzeerd ? "Verversen hervatten" : "Verversen pauzeren"}
        onClick={wissel}
      />
    </>
  );
}
