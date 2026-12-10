# PoC-afwijkingen t.o.v. de doel-architectuur

Het model beschrijft de doel-architectuur van het Federatief Berichtenstelsel. De
Proof of Concept werkt toe naar dat **volledige** doel — geen bewust afgebakende
deelverzameling. Eén samenhangend deel is nog niet gerealiseerd: authenticatie en
autorisatie over de hele keten. Daarvoor is nog geen oplossingsrichting, dus dat
stellen we uit en werken we door aan wat we wél in de hand hebben. Deze pagina houdt
bij wat daardoor nu nog niet gebouwd is, zodat het model leesbaar blijft als doelbeeld
zonder te suggereren dat alles al gebouwd is.

## Nog niet gerealiseerd: authenticatie, autorisatie en vertrouwen over de keten

Deze onderdelen zijn gemodelleerd als doelbeeld, maar wachten op een
oplossingsrichting voor keten-brede authenticatie en autorisatie binnen MOZa.

- **Interactielaag, DigiD, eHerkenning** — authenticatie en token-uitgifte (OIDC NL GOV)
  zijn gemodelleerd maar nog niet gerealiseerd. Er is geen browser-/portaal-laag.
- **Token Validatie** (JWT bearer) in de Berichten Uitvraag Service is nog niet gerealiseerd.
  De ontvanger wordt in de PoC meegegeven via de `X-Ontvanger`-header (`BSN:<waarde>` /
  `RSIN:<waarde>` / OIN), niet via een gevalideerd JWT.
- **BSNk Transformatie en PseudoniemService** (PP → EP per magazijn) — geen pseudonimisering
  in de PoC. Identificatie loopt rechtstreeks via getypeerde ontvanger-identificatienummers.
- **AuthZEN PEP/PDP** — de Autorisatie Service is in het model een PEP/PDP-container; de PoC
  doet ontvanger-autorisatie centraal in-process via `opslag/BerichtAutorisatie` in
  berichtenmagazijn (één `vereisOntvanger`-check, geen externe PDP).
- **Rechtstreeks ophalen** (views `RechtstreeksOphalen`, `RechtstreeksOphalenBurger` en
  `RechtstreeksOphalenOndernemer`) — alleen het Stelselregister is gebouwd. De Berichten-app, de
  App Manager en het rechtstreeks ophalen bij een magazijn volgens BK Connect zijn doelbeeld;
  welke variant daarvoor geldt (HTTPS-JWT of OpenID4VP) is nog niet gekozen. Voor ondernemers is
  bovendien open hoe de eHerkenning-machtiging, inclusief ketenmachtiging, in het credential
  meekomt, zodat het magazijn kan zien namens welke onderneming iemand handelt.

## Deels gerealiseerd: de FSC-transportlaag

Relaties gemarkeerd als `Digikoppeling REST API via FSC` lopen via FSC zodra de verbinding een
grant-hash krijgt: de dienst stuurt het verkeer dan naar de eigen outway, met de FSC-headers.
Zonder grant-hash gaat het rechtstreeks. Elke verbinding die in het model via FSC loopt, is zo in te
stellen. Welke dat ook echt doen, verschilt per omgeving:

| Verbinding | ZAD `test` | ZAD-previews (`pr-<n>`) | Lokale federatie |
|---|---|---|---|
| Uitvraag → magazijn A | Via FSC | Rechtstreeks ([#1328](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1328)) | Via FSC |
| Uitvraag → magazijn B, gesimuleerde magazijnen | Rechtstreeks: geen eigen FSC-peer | Rechtstreeks | Rechtstreeks |
| Uitvraag → Profiel Service | Via FSC | Rechtstreeks | Rechtstreeks (FSC alleen bewezen in de peer-harness van logius) |
| Magazijn → Profiel Service | Rechtstreeks, wel in te stellen | Rechtstreeks | Rechtstreeks |
| Magazijn → Notificatie Service | Rechtstreeks: magazijn A heeft op ZAD geen outway | Rechtstreeks | Via FSC |
| Magazijn → aanmelding bij de uitvraag | Rechtstreeks, wel in te stellen ([#1834](https://github.com/MinBZK/MijnOverheidZakelijk/issues/1834)) | Rechtstreeks | Rechtstreeks |

Wat FSC op ZAD wel en niet levert:

- **Twee peers**, elk in een eigen deployment naast `test`: `fsc-logius` (uitvraag-organisatie:
  manager, controller, outway, inway, transactielog) en `fsc-magazijna` (magazijn A: hetzelfde,
  zonder outway). Previews krijgen geen peer.
- **mTLS met een eigen test-CA** uit het gesloten testnet (`moza-fsc-testnet`), met de directory
  daarvan. Geen PKIoverheid.
- **Contracten:** het contract voor het ophalen bij magazijn A sluiten de twee peers automatisch af;
  de aanbieder tekent alleen voor de diensten en afnemers die hij kent. Het contract voor de Profiel
  Service en het publiceren van diensten gebeuren met de hand in de beheer-UI van de peer.
- **Ophalen blijft binnen het cluster:** de uitvraag bereikt de outway op zijn interne adres, en de
  inway van magazijn A het magazijn ook. De inway van de uitvraag-organisatie bereikt de Profiel
  Service via haar publieke adres.

De diensten aan de andere kant (Profiel Service, Notificatie Service) zijn op ZAD stubs. Dat FSC de
identiteit van de afnemer doorgeeft, vervangt de keten-brede authenticatie en autorisatie hierboven
niet.
