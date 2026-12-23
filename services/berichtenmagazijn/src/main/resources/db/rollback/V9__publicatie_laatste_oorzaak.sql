-- Rollback voor V9__publicatie_laatste_oorzaak.sql.
-- Handmatig draaien + flyway_schema_history-rij verwijderen.
-- De categorie en de status gaan verloren; `laatste_fout` blijft staan.
--
-- Zet eerst de vorige versie van de dienst terug: de entiteit leest en schrijft deze kolommen, dus een
-- pod die ze nog verwacht, kan niet meer aanleveren of publiceren.

ALTER TABLE publicatie_deliveries
    DROP COLUMN IF EXISTS laatste_http_status,
    DROP COLUMN IF EXISTS laatste_oorzaak;
