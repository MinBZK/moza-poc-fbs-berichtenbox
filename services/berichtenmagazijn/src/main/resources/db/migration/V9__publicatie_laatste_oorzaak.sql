-- De oorzaak van de laatste mislukte poging als vaste categorie, met de HTTP-status als er een antwoord was.
--
-- `laatste_fout` is vrije tekst en kan een stuk van het antwoord van de bestemming bevatten. Die tekst
-- is er voor onderzoek in de database en hoort niet op een beheerscherm; deze twee kolommen wel.
--
-- Beide NULL voor een aanmelding zonder mislukte poging, en voor rijen die vóór deze migratie mislukten.

ALTER TABLE publicatie_deliveries
    ADD COLUMN laatste_oorzaak     VARCHAR(32) NULL,
    ADD COLUMN laatste_http_status INT         NULL;
