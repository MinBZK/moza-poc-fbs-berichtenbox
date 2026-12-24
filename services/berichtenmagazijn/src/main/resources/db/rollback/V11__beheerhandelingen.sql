-- Rollback voor V11__beheerhandelingen.sql.
-- Handmatig draaien + flyway_schema_history-rij verwijderen. Gooit het spoor van beheerhandelingen weg.

DROP TABLE IF EXISTS beheerhandelingen;
