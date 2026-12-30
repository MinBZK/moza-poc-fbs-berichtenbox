import { type ReactNode, useEffect, useState } from "react";
import { Route, Routes } from "react-router-dom";
import type { Portaal } from "../portalen/portaal";
import { GeenToegang } from "./GeenToegang";
import type { Ik } from "./ik";
import { NietGevonden } from "./NietGevonden";
import { magZien, type Scherm } from "./onderdeel";
import { PortaalgegevensProvider, useTabtitel } from "./portaalgegevens";
import { Shell } from "./Shell";

/** Het hele portaal voor een ingelogde gebruiker; de router eromheen kiest de aanroeper. */
export function Beheerportaal({ portaal, ik }: { portaal: Portaal; ik: Ik }) {
  const organisatie = useOrganisatienaam(portaal, ik);

  return (
    <PortaalgegevensProvider paginatitel={portaal.paginatitel} organisatie={organisatie} rollen={ik.rollen}>
      <Shell titel={portaal.titel} ondertitel={portaal.ondertitel} organisatie={organisatie} onderdelen={portaal.onderdelen} ik={ik}>
        <Routes>
          {portaal.onderdelen.flatMap((onderdeel) =>
            onderdeel.schermen.map((scherm) => (
              <Route
                key={scherm.pad}
                path={scherm.pad}
                element={magZien(ik, scherm) ? <MetTitel scherm={scherm}>{scherm.inhoud}</MetTitel> : <GeenToegang naam={ik.naam} />}
              />
            )),
          )}
          <Route path="*" element={<NietGevonden />} />
        </Routes>
      </Shell>
    </PortaalgegevensProvider>
  );
}

function MetTitel({ scherm, children }: { scherm: Scherm; children: ReactNode }) {
  useTabtitel(scherm.menutekst);

  return children;
}

/**
 * De naam van de organisatie. Is die niet op te halen, dan de OIN: die is in het portaal van een organisatie altijd bekend, en zonder een van beide
 * zien de portalen van twee organisaties er gelijk uit.
 */
function useOrganisatienaam({ haalOrganisatie }: Portaal, { oin }: Ik) {
  const [naam, setNaam] = useState<string>();

  useEffect(() => {
    if (!haalOrganisatie) return;

    const opOin = oin && `OIN ${oin}`;

    haalOrganisatie().then(
      (gevonden) => setNaam(gevonden?.trim() || opOin),
      () => setNaam(opOin),
    );
  }, [haalOrganisatie, oin]);

  return naam;
}
