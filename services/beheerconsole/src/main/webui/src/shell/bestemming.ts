const DOELEN: Record<string, string> = {
  aanmeld: "Berichtenuitvraag",
  notificatie: "Notificatieservice",
};

/** De naam van een bestemming waar het magazijn nieuwe berichten aanmeldt; een onbekende houdt zijn sleutel. */
export const doelnaam = (doel: string) => DOELEN[doel] ?? doel;
