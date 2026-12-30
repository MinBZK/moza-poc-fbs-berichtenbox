import { beoordeel, type Oordeel } from "../../shell/oordeel";
import { haalAfwijkingen } from "./api";

export const oordeel = (open: number): Oordeel =>
  open === 0
    ? { variant: "success", tekst: "Er staan geen gevallen open" }
    : {
        variant: "warning",
        tekst: open === 1 ? "1 geval in het logboek vraagt herstel" : `${open} gevallen in het logboek vragen herstel`,
      };

export const haalStand = () => beoordeel(() => haalAfwijkingen("OPEN", 0), "De werklijst van het logboek is niet opgehaald", (lijst) => [oordeel(lijst.totalElements)]);
