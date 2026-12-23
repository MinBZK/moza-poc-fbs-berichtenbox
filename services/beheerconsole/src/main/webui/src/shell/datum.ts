const LANG = new Intl.DateTimeFormat("nl-NL", { dateStyle: "long", timeStyle: "short", timeZone: "Europe/Amsterdam" });

/** Een ongeldig stelseldocument kan elke waarde bevatten; een onleesbare datum mag het scherm niet breken. */
export const langeDatum = (iso: string) => {
  const d = new Date(iso);

  return Number.isNaN(d.getTime()) ? iso : LANG.format(d);
};
