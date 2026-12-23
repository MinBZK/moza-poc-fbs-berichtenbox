-- De lijst met definitief mislukte aanmeldingen, de laatste mislukking eerst.
--
-- Mislukte rijen blijven staan tot de retentie het bericht wist, dus na een storing zijn ze al gauw
-- ouder dan een grote hoeveelheid geslaagde rijen. idx_deliveries_achterstand levert deze volgorde niet;
-- zonder eigen index leest de database die geslaagde rijen bij elke verversing van het scherm mee.
--
-- Partial op MISLUKT: een aflevering die slaagt, raakt de index niet.

CREATE INDEX idx_deliveries_mislukt
    ON publicatie_deliveries (volgende_poging DESC, id DESC)
    WHERE status = 'MISLUKT';
