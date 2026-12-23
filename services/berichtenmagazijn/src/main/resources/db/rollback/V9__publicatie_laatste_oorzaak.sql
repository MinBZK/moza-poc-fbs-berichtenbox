-- Rollback voor V9__publicatie_laatste_oorzaak.sql.
-- Handmatig draaien + flyway_schema_history-rij verwijderen.
-- De categorie en de status gaan verloren; `laatste_fout` blijft staan.

ALTER TABLE publicatie_deliveries
    DROP COLUMN IF EXISTS laatste_http_status,
    DROP COLUMN IF EXISTS laatste_oorzaak;
