import { doelnaam } from "./bestemming";

/**
 * Hoe het magazijn een verwerking aanduidt ("publiceren berichtId=… doel=aanmeld claimId=41 [trace:span]"), leesbaar
 * gemaakt. De nummers blijven staan: daarmee is de verwerking in het logboek en de applicatielog te vinden.
 */
export const verwerking = (tekst: string) =>
  tekst
    .replace(/\bberichtId=/, "van bericht ")
    .replace(/ doel=(\S+)/, (_, doel: string) => ` naar ${doelnaam(doel)}`)
    .replace(/ claimId=(\S+)/, ", aanmelding $1")
    .replace(/ \[([^\]]*)\]?$/, ", in het logboek: $1");
