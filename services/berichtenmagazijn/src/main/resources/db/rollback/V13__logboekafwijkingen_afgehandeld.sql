-- Rollback voor V13__logboekafwijkingen_afgehandeld.sql.
-- Handmatig draaien + flyway_schema_history-rij verwijderen. Elk afgehandeld geval staat daarna weer open.

ALTER TABLE logboekafwijkingen DROP COLUMN IF EXISTS afgehandeld_op;
