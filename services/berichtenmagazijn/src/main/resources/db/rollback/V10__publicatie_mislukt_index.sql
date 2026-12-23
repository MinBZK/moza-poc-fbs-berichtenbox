-- Rollback voor V10__publicatie_mislukt_index.sql.
-- Handmatig draaien + flyway_schema_history-rij verwijderen.

DROP INDEX IF EXISTS idx_deliveries_mislukt;
