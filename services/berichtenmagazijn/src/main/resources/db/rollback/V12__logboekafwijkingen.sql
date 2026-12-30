-- Rollback voor V12__logboekafwijkingen.sql.
-- Handmatig draaien + flyway_schema_history-rij verwijderen. Gooit de werklijst weg; de gevallen staan dan
-- alleen nog in de applicatielog.

DROP TABLE IF EXISTS logboekafwijkingen;
