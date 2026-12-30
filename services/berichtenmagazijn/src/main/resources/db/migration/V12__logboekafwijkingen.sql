-- Gevallen waarin het Logboek Dataverwerkingen een verwerking mogelijk onjuist weergeeft, en die iemand met de
-- hand moet herstellen.
--
-- `betreft` wijst de verwerking aan, met een bericht-id en waar bekend de plek in het logboek; nooit een
-- identificatienummer van een ontvanger. Geen foreign key: het bericht kan al definitief gewist zijn.

CREATE TABLE logboekafwijkingen (
    id            BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    opgetreden_op TIMESTAMPTZ  NOT NULL,
    soort         VARCHAR(64)  NOT NULL,
    betreft       VARCHAR(500) NOT NULL
);

-- Voor het tonen, de nieuwste eerst.
CREATE INDEX idx_logboekafwijkingen_opgetreden_op ON logboekafwijkingen (opgetreden_op, id);
