import "@nldd/design-system/button";
import { useEffect, useRef, useState } from "react";

// Vaak genoeg om een lopende storing te volgen; vaker belast de dienst erachter zonder dat iemand het ziet.
const VERVERSEN_MS = 30_000;

export interface Verversing {
  gepauzeerd: boolean;
  wissel: () => void;
}

/**
 * Roept [haal] aan bij het openen, bij elke nieuwe [sleutel], en daarna elke halve minuut zolang de
 * gebruiker niet pauzeert; dat pauzeren vraagt WCAG 2.2.2.
 *
 * [haal] roept `aanvaard()` aan zodra zijn antwoord of fout er is, en laat het scherm met rust bij
 * `false`: de sleutel veranderde, het scherm is weg, of een later verzoek was al beantwoord. Een ouder
 * verzoek dat nog loopt telt niet mee, anders toont een trage dienst nooit iets.
 *
 * De pauze geldt voor dit scherm en niet langer dan het openstaat, zodat niemand een andere keer
 * ongemerkt naar een oude stand kijkt.
 */
export function useVerversen(haal: (aanvaard: () => boolean) => void, sleutel = ""): Verversing {
  const [gepauzeerd, setGepauzeerd] = useState(false);
  const nieuwste = useRef(haal);
  const begin = useRef<() => void>(() => {});

  useEffect(() => {
    nieuwste.current = haal;
  });

  useEffect(() => {
    let geldig = true;
    let begonnen = 0;
    let beantwoord = 0;

    begin.current = () => {
      const nummer = ++begonnen;

      nieuwste.current(() => {
        if (!geldig || nummer < beantwoord) return false;

        beantwoord = nummer;

        return true;
      });
    };

    begin.current();

    return () => {
      geldig = false;
    };
  }, [sleutel]);

  useEffect(() => {
    if (gepauzeerd) return;

    const timer = window.setInterval(() => begin.current(), VERVERSEN_MS);

    return () => window.clearInterval(timer);
  }, [sleutel, gepauzeerd]);

  const wissel = () => {
    // Na het hervatten staat er meteen weer een verse stand.
    if (gepauzeerd) begin.current();

    setGepauzeerd(!gepauzeerd);
  };

  return { gepauzeerd, wissel };
}

interface VerversknopProps {
  verversing: Verversing;
  /** Datum en tijd van de getoonde gegevens, als die er zijn; een pauze kan dagen duren. */
  stand?: string;
  /** Het laatste verzoek mislukte: tijdens een pauze volgt er vanzelf geen nieuw. */
  mislukt: boolean;
}

/** De knop bij [useVerversen]. */
export function Verversknop({ verversing: { gepauzeerd, wissel }, stand, mislukt }: VerversknopProps) {
  return (
    <>
      {/* Alleen het pauzeren zelf is een statusmelding; met de stand erbij klinkt elke bladeractie mee. */}
      <p role="status">{gepauzeerd ? "Het verversen is gepauzeerd." : "Dit scherm ververst elke halve minuut."}</p>
      {gepauzeerd && mislukt && <p>Hervat het verversen om het opnieuw te proberen.</p>}
      {gepauzeerd && !mislukt && stand && (
        <p>
          Je ziet de stand van {stand}; wat daarna verandert, zie je pas als je het verversen hervat.
        </p>
      )}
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
