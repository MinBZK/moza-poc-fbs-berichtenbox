-- Rollback voor V13__logboekafwijkingen_afgehandeld.sql.
-- Handmatig draaien + flyway_schema_history-rij verwijderen. Elk afgehandeld geval staat daarna weer open.
-- Alleen als er geen pod met V13 of hoger meer draait: die leest de kolom.
--
-- Een versie van vóór V13 kent de handeling LOGBOEKAFWIJKING_AFGEHANDELD niet, en geeft een fout op elke pagina van
-- het spoor waar zij op staat. Bewaar die rijen eerst elders en verwijder ze dan uit beheerhandelingen.

ALTER TABLE logboekafwijkingen DROP COLUMN IF EXISTS afgehandeld_op;
