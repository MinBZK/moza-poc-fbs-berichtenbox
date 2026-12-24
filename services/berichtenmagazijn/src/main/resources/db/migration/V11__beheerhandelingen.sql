-- Wie welke beheerhandeling deed in het magazijnportaal, wanneer, en of die slaagde.
--
-- `beheerder` is de pseudonieme `sub` uit het token van de identity provider, geen naam of e-mailadres.
-- `betreft` wijst aan wat er veranderde, bijvoorbeeld een bericht-id; nooit een identificatienummer van
-- een ontvanger. De rij staat er voordat de handeling begint: blijft de uitkomst BEGONNEN, dan is niet
-- vastgesteld of de handeling slaagde.

CREATE TABLE beheerhandelingen (
    id          BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    begonnen_op TIMESTAMPTZ  NOT NULL,
    beheerder   VARCHAR(64)  NOT NULL,
    handeling   VARCHAR(64)  NOT NULL,
    betreft     VARCHAR(255) NULL,
    uitkomst    VARCHAR(16)  NOT NULL,
    CONSTRAINT ck_beheerhandelingen_uitkomst CHECK (uitkomst IN ('BEGONNEN', 'GESLAAGD', 'MISLUKT'))
);

-- Voor het tonen, de nieuwste eerst, en voor het opruimen na de bewaartermijn.
CREATE INDEX idx_beheerhandelingen_begonnen_op ON beheerhandelingen (begonnen_op, id);
