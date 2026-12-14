---
paths:
  - "services/berichtenuitvraag/**"
  - "libraries/fbs-berichtensessiecache/**"
  - "bruno/berichtenuitvraag/**"
  - "demo/demo-console/src/**/sessie/**"
  - "docs/operator-handleiding-uitvraag.md"
  - "beheer/**/berichtenuitvraag.*"
  - "charts/**/berichtenuitvraag.yaml"
  - "docs/plans/*sessiecache*"
  - "docs/plans/*berichtenuitvraag*"
---

# Uitvraagroute

Deze regels gelden alleen voor de uitvraagroute: portaal → berichtenuitvraag → magazijnen. Ze gelden
niet voor de app-route, waar een app zonder uitvraag bij de magazijnen ophaalt.

- **Caching:** library `fbs-berichtensessiecache`, in-process in `berichtenuitvraag`: Redis via de interne `BerichtenCache`-laag. Geen sliding TTL: gegevens leven zolang de ontvanger een levende sessie heeft (inactiviteit `berichtensessiecache.sessie.inactiviteit`, hard plafond `max-duur`) en worden actief gewist bij de laatste uitlog of het verlopen van de laatste sessie (`SessieVeger`, elke wis in het LDV). De Redis-TTL (`max-duur` + `vangnet-marge`, gezet bij elke schrijfactie) is alleen vangnet en wist als enige zonder LDV-regel; dat komt pas in beeld na een alert (`opruimen_na_schrijven`, `sessie_veger_faalt`). Consumers gebruiken uitsluitend de publieke `Sessiecache`-facade.
- **Sessies:** `POST /api/v1/sessies` start een sessie, `DELETE /api/v1/sessies/huidige` beëindigt hem; `GET` en `POST .../_verlengen` op hetzelfde pad lezen en verlengen hem. Het portaal is de klok: het verlengt bij activiteit van de gebruiker en kan bij de start zijn eigen plafond meegeven; de timers van FBS zijn vangnet. `SessieFilter` weigert standaard: elk pad onder `/api/v1` vereist `X-Sessie`, behalve een expliciete vrijstellingslijst. Het filter faalt dicht, ook bij een ontbrekende of herhaalde header. Het sessie-id staat nooit in logs of URL's.
- **Cache alleen succesvolle responses**: error handling in de resource, niet in de service, zodat de Redis-cache geen foutresultaten opslaat.
- **Ontvanger:** komt bij ophalen en beheren binnen in `X-Ontvanger` en gaat in die header door naar het
  magazijn. Een aanmelding van het magazijn (`POST /aanmeldingen`) draagt hem in de body, net als een
  aanvraag bij de Profiel-service.
- **Verkeer naar de magazijnen:** door de eigen FSC-outway zodra er een grant-hash is. Zonder
  grant-hash wordt het magazijn direct aangeroepen. "Rechtstreeks" in comments hier betekent dat, of
  "zonder uitvraag", maar niet de app-route.
