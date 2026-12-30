-- Wanneer een beheerder een geval van de werklijst als afgehandeld markeerde; leeg zolang het openstaat. Wie dat
-- deed, staat in beheerhandelingen.

ALTER TABLE logboekafwijkingen ADD COLUMN afgehandeld_op TIMESTAMPTZ NULL;
