-- Per status een index op de volgorde van de lijst: de startpagina van het portaal telt de open gevallen steeds
-- opnieuw, en de afgehandelde worden er alleen maar meer.

DROP INDEX idx_logboekafwijkingen_opgetreden_op;

CREATE INDEX idx_logboekafwijkingen_open ON logboekafwijkingen (opgetreden_op, id) WHERE afgehandeld_op IS NULL;

CREATE INDEX idx_logboekafwijkingen_afgehandeld ON logboekafwijkingen (afgehandeld_op, id) WHERE afgehandeld_op IS NOT NULL;
