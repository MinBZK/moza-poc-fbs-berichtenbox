# Verificatie ná apply — logius-peer op ZAD

> Draaiboek: wat de operator ná een geslaagde `upsert-peer.sh apply` + cert-attachments (zie
> `cert-manifest.md`) nog controleert.

## Volgorde

1. `upsert-peer.sh apply` gedraaid → deployment `fsc-logius` + componenten bestaan in het gedeelde
   ZAD-project `mpfb-8wh`, elk met zijn `ports`-array (logius-fscmgr `8443,9443,9444`; logius-fscctl
   `8080,9443,9444`; logius-fscoutway/logius-fsctxlog `8443`; logius-fscinway `8443`) zodat de
   interne mTLS-poorten een cluster-Service (`fsc-logius-logius-<comp>:<poort>`) krijgen.
2. Cert-attachments gemount (zie `cert-manifest.md`) + "Publicatie op het web"
   (passthrough-TLS, modus 2) op logius-fscmgr **en** logius-fscinway ingesteld in de ZAD-UI. De
   outway logius-fscoutway is functioneel egress-only richting de mesh; zijn serve-poort `8443`
   is de lokale ingang waarop de `berichtenuitvraag`-app hem aanroept. Die poort hóórt TLS te
   draaien met het interne cert (`LISTEN_HTTPS=true`), zodat de app hem op zijn cluster-interne
   Service-naam mag aanroepen: uitgaande endpoints moeten buiten dev/test https zijn.

   **Let op: `upsert-peer.sh` zet dit niet op een bestaande component.** ZAD past `env_vars` uit
   een component-body alleen toe bij component-*creatie*, dus het script draagt de sleutel wel
   maar een re-apply verandert niets aan de draaiende outway. Zet 'm met `zadctl env add`
   (stap 1 van het cutover-draaiboek) en controleer de boot-log op `starting HTTPS server` —
   ontbreekt die regel, dan luistert de poort nog plain HTTP.

   Het omzetten van de app naar dat interne adres is een cutover met een eigen draaiboek:
   [`cutover-interne-outway.md`](cutover-interne-outway.md).

   De outway is verder egress-only en heeft sinds 2026-08-13 een publicatie op het web
   (`tls: standard`, geen passthrough). Die was nodig omdat de per-deployment
   tenant-baseline-NetworkPolicy `test` en `fsc-logius` van elkaar isoleerde — elke deployment
   mag alleen naar zichzelf + platform-namespaces, ongeacht dat ze in hetzelfde project en
   dezelfde namespace zitten — waardoor de ClusterIP-service vanuit `test` onbereikbaar was en
   alleen de ingress-route overbleef. Met een gerichte NetworkPolicy-uitzondering (de
   platform-service `cross-domain-access`) vervalt die omweg.

   **Die publicatie is ingetrokken** (stap 5 van het cutover-draaiboek): de gerenderde manifests
   van `fsc-logius` bevatten geen `logius-fscoutway-ingress.yaml` meer, en de `uitvraag` in `test`
   bereikt de outway via de `cross-domain-access`-regel op poort 8443. Terugrollen naar het
   publieke adres vraagt dus eerst een nieuwe publicatie.
3. Componenten herstart en boot-logs foutloos (zie `cert-manifest.md`, laatste sectie) — in het
   bijzonder GEEN `x509: certificate signed by unknown authority` meer op de controller: die
   bereikt de manager nu intern op `fsc-logius-logius-fscmgr:9443` (interne-PKI) i.p.v. de `:443`-group-ingress.

## (a0) logius-fscinway (inway) — draait en registreert zich

- **Pod draait** — geen restart-loop op de logius-fscinway-component in de ZAD-UI.
- **Geen cert-ketenfout in de boot-log** — met name geen `certificate signed by unknown authority`
  (verkeerde group/internal-cert verwisseld, zie `cert-manifest.md`) en geen handshake-fout tegen
  `fsc-logius-logius-fscctl:9443` of `fsc-logius-logius-fscmgr:9444`.
- **Registratie bij logius-fscctl zichtbaar** — de controller-UI (of de Registration-API) toont de inway
  als geregistreerde inway voor deze peer. De UI staat achter de `authorization-wall`: een aanvraag
  zonder sessie krijgt HTTP 403 met de inlogpagina, dus doe dit in een browser waarin je bent
  ingelogd.

## (a) Announce — consumer-OIN vindbaar in de directory

Verwacht gedrag (analoog aan `deploy/local/smoke-announce.sh`, maar tegen de
ZAD-directory-DB i.p.v. de lokale compose-postgres):

```bash
# Via de logius-fscmgr-mesh-host (:443), met de group-cert als client-cert:
curl -sS --cert <group-cert> --key <group-key> --cacert <group-root> \
  "https://<dirmgr-host-op-ZAD>/v1/peers" | jq '.[] | select(.id == "00000000000000001000")'
```

Verwacht: één entry met `id: "00000000000000001000"` en een `manager_address` die eindigt op
`:443` en het logius-fscmgr-hostpatroon (`logius-fscmgr-<deployment>-<project>.<base-domain>`) bevat.

Alternatief (UI): log in op de directory-UI (repo A's `dirui`-component) en zoek de peer op OIN.

## (b) Discover + data-pad naar `berichtenmagazijn`

Draait op `test`: het data-pad `uitvraag → logius-fscoutway → magazijna-fscinway → magazijna`.
Het afnemer-contract (ServiceConnectionGrant) sluiten de bootstrap-componenten van beide peers
zelf af en houden ze in stand; zie `../../../federatie/contracts/zad-runbook.md`. Previews roepen hun
`magazijna` nog rechtstreeks aan (MinBZK/MijnOverheidZakelijk#1328).

`berichtenuitvraag`'s `MAGAZIJN_A_URL` wijst op `test` naar
`https://fsc-logius-logius-fscoutway.rig-prd-mpfb-8wh.svc.cluster.local:8443` (cluster-interne
Service-DNS; de Service heet `<deployment>-<component>` en de namespace is `rig-prd-<project>`).
Twee dingen moeten daarvoor staan, en beide horen bij elkaar:

- de outway serveert TLS op die poort (`LISTEN_HTTPS=true`, stap 2);
- de app kent het anchor: `QUARKUS_TLS_OUTWAY_TRUST_STORE_PEM_CERTS` wijst naar het mount-pad
  `/etc/fsc/internal/logius/ca/root.pem`, een bijlage op het `uitvraag`-component (zo heet het
  component in ZAD; `berichtenuitvraag` is de applicatie). Zonder dat anchor
  faalt de handshake — de interne CA staat niet in de JVM-default trust-store. Voor de
  profiel-service-client hoort daar
  `QUARKUS_REST_CLIENT_PROFIEL_SERVICE_TLS_CONFIGURATION_NAME=outway` bij; de magazijn-clients
  pakken de configuratie zelf op zodra hij bestaat.

### Inbound data-pad — profiel-service (draait op `test`)

> **Op `test` wijst de `endpoint_url` van `profiel-service` bewust naar
> `https://toxiproxy-profiel-test-mpfpsm-lcl.rig.prd1.gn2.quattro.rijksapps.nl`**, niet rechtstreeks
> naar `profiel-test-…`: de storingsknop "Profielservice uit" van de demo werkt via die proxy. Zet hem
> niet "terug"; de reden staat in `demo/environment/zad-demo/README.md` §6.

Lokaal bewezen in `deploy/local/` (`publish-service.sh` + `smoke-discover.sh` +
`consume-service.sh`, zie `docs/plans/2026-08-12-logius-profiel-service-fsc-publicatie.md`):
`logius` publiceert de dienst `profiel-service` op zijn eigen inway en heeft een geldig,
zelfreferentieel afnemer-contract (consumer-OIN = provider-OIN, want `berichtenuitvraag`'s
eigen outway IS de logius-outway). Op ZAD `test` is hetzelfde met de hand ingericht; de stappen
hieronder zijn het draaiboek om het opnieuw te doen, bijvoorbeeld na het opnieuw opzetten van de
manager-database. De bootstrap-componenten kennen deze dienst niet, dus het contract komt er niet
vanzelf terug.

1. `ZAD_LOGIUS_UPSTREAM_URL` in `upsert-peer.sh` (cross-deployment ingress-URL, https/:443,
   naar analogie van magazijn-a's `ZAD_MAGAZIJNA_UPSTREAM_URL`). Op `test` is dat de
   profielservice-stub achter `toxiproxy-profiel`, zie de callout hierboven.
2. `CreateService` via de `logius-fscctl` Administration-API (`SERVICE_NAME=profiel-service`,
   `endpoint_url=<ZAD_LOGIUS_UPSTREAM_URL>`, `inway_address=SELF_ADDRESS` van `logius-fscinway`,
   `https://logius-fscinway-fsc-logius-mpfb-8wh.<base-domain>:443`).
3. Het zelfreferentiële `serviceConnection`-contract opnieuw opzetten tegen de ZAD-manager
   (zelfde POST+PUT-stroom als `consume-service.sh`, met de ZAD-groep-cert-thumbprint van
   `logius-fscoutway`).
4. `PROFIEL_SERVICE_URL=https://fsc-logius-logius-fscoutway.rig-prd-mpfb-8wh.svc.cluster.local:8443`,
   `PROFIEL_SERVICE_GRANT_HASH=<content_hash uit stap 3>` en
   `QUARKUS_REST_CLIENT_PROFIEL_SERVICE_TLS_CONFIGURATION_NAME=outway` als env-vars op de
   gedeployde `berichtenuitvraag`-app zetten (project `mpfb-8wh`), naast het anchor uit
   sectie (b).
5. Controleer het pad `berichtenuitvraag → logius-fscoutway → logius-fscinway → upstream`: een
   ophaalronde in de berichtenbox op `test` levert een nieuwe transactie in `logius-fsctxlog`.

### Inbound data-pad — notificatieservice (lokaal bewezen, nog niet op ZAD)

Op ZAD ontbreekt aan magazijn-kant de outway (`magazijna-fscoutway`, zie
`../../../magazijn-a/deploy/zad/verify-zad.md` (d)), dus de stappen hieronder kunnen pas daarna.
De aanmelding bij de uitvraag hoort langs dezelfde weg (MinBZK/MijnOverheidZakelijk#1834).

Lokaal bewezen met `federatie/smoke-notificatie.sh` (zie
`docs/plans/2026-08-17-notificatie-via-fsc-plan.md`): `logius` biedt naast `profiel-service` ook
`notificatieservice` aan op dezelfde inway, met de notificatie-stub als upstream, en het magazijn
pusht zijn CloudEvents daarheen door zijn eigen outway. Op ZAD moet dit nog worden herhaald tegen
de échte infrastructuur:

1. `CreateService` via de `logius-fscctl` Administration-API (`SERVICE_NAME=notificatieservice`,
   `endpoint_url` = de echte notificatiedienst, `inway_address` = `SELF_ADDRESS` van
   `logius-fscinway`). Eén inway kan meerdere diensten dragen; dit komt náást `profiel-service`.
2. Het `serviceConnection`-contract met het magazijn opzetten — `bootstrap-consumer.sh` draait aan
   magazijn-kant, `bootstrap-provider.sh` hier. Zie `federatie/contracts/zad-runbook.md`.
3. Drie env-vars samen op het gedeployde `berichtenmagazijn` (project `mpfm-w3h`) — het volledige
   Service-adres, zie `cutover-interne-outway.md` voor de vorm `<deployment>-<component>` in
   namespace `rig-prd-<project>`:
   - `NOTIFICATIE_URL=https://fsc-magazijna-magazijna-fscoutway.rig-prd-mpfm-w3h.svc.cluster.local:8443/events`
   - `NOTIFICATIE_GRANT_HASH=<grant-hash uit stap 2>`
   - `OUTWAY_HOST=fsc-magazijna-magazijna-fscoutway.rig-prd-mpfm-w3h.svc.cluster.local`

   Alle drie of geen: alleen de hash, of een URL die niet op `OUTWAY_HOST` wijst, laat het
   magazijn de aflevering buiten `dev` weigeren met een configuratiefout; alleen de URL levert
   `service not found`. `OUTWAY_HOST` is wat de SSRF-uitzondering op de URL rechtvaardigt.
   Voorwaarde vooraf: `cross-domain-access` tussen de twee deployments en `LISTEN_HTTPS` op de
   outway, beide beschreven in `cutover-interne-outway.md`.
4. Een smoke voor het pad `berichtenmagazijn → magazijna-fscoutway → logius-fscinway → upstream`.

## Acceptatiecriteria — afvinklijst

- [x] Peer (echte OIN) draait op ZAD: manager + controller + outway + inway + txlog + DB
      (deployment-isolatie binnen het gedeelde project `mpfb-8wh`)
- [x] Peer heeft een geldige group-cert (getekend onder fsc-testnet's group-CA)
- [x] Peer meldt zich aan bij de directory (announce)
- [x] `logius-fscinway` draait en registreert zich bij `logius-fscctl` (zie hierboven, punt a0)
- [x] `profiel-service` lokaal gepubliceerd + vindbaar + zelfreferentieel contract geldig
      (zie `deploy/local/run-smokes.sh`)
- [x] Contract + data-pad naar `berichtenmagazijn` op ZAD `test` (sectie (b))
- [x] `profiel-service` gepubliceerd op ZAD, zelfreferentieel contract geldig, uitvraag op `test`
      erdoorheen
- [ ] `notificatieservice` op ZAD: wacht op de outway van magazijn-a
- [ ] Previews door de peer: MinBZK/MijnOverheidZakelijk#1328

Elk vinkje vereist een operator met ZAD-toegang, gegenereerde certs en een draaiende peer. De
aangevinkte stand is afgeleid uit de gerenderde manifests en de env-sleutels van `test`
(december 2026), niet uit een nieuwe doorloop van deze lijst.
