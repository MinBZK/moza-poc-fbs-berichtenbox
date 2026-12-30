-- Rollback voor V14__logboekafwijkingen_indexen.sql.
-- Handmatig draaien + flyway_schema_history-rij verwijderen.

DROP INDEX IF EXISTS idx_logboekafwijkingen_afgehandeld;

DROP INDEX IF EXISTS idx_logboekafwijkingen_open;

CREATE INDEX IF NOT EXISTS idx_logboekafwijkingen_opgetreden_op ON logboekafwijkingen (opgetreden_op, id);
