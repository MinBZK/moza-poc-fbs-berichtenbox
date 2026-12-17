# Rollen in de beheerportalen

**Status:** Uitgevoerd

Issue: MinBZK/MijnOverheidZakelijk#1798. Bouwt op de twee portalen uit #1797 (PR #572) en de uitrol
van het magazijnportaal op ZAD (PR #575).

## Context

De portalen stonden achter de inlogmuur van ZAD (oauth2-proxy): wie met een rijksaccount inlogde,
zag alles. De muur controleert het token, maar geeft de app alleen kale headers door
(`X-Forwarded-Email`, `X-Forwarded-Groups`) en geen token; een andere pod in dezelfde deployment
kan die headers rechtstreeks op de app-poort meesturen. Rollen op basis van die headers zijn dus te
vervalsen. Daarom logt de app zelf in bij Keycloak.

## Ontwerpkeuzes

**`quarkus-oidc` als web-app, tegen de realm van het ZAD-project, met PKCE en nonce** (OIDC NL GOV),
Secure-cookies, één vaste terugkeer-URI, verversen met het refresh-token en een open pagina na
uitloggen. De dienst `keycloak` geeft het
component `OIDC_URL`, `OIDC_REALM`, `OIDC_CLIENT_ID` en `OIDC_CLIENT_SECRET`. De app doet de
authorization-code-flow zelf en controleert handtekening, `iss`, `aud` en `exp`. De muur gaat eraf.

**Drie rollen per portaal, met het portaal in de naam.** In Keycloak heten ze
`stelsel-meekijker`, `stelsel-beheerder`, `stelsel-logboekinzage` en
`magazijn-<OIN>-meekijker` enzovoort. De OIN maakt een rol aan één magazijn gebonden: de realm van
`mpfm-w3h` delen beide demomagazijnen, en een gebruiker kan rollen voor meer magazijnen hebben. Het
magazijnportaal krijgt zijn OIN mee (`MAGAZIJN_OIN`) en weigert te starten zonder geldige OIN.

**In de app heten de rollen kort: `meekijker`, `beheerder`, `logboekinzage`.** Een
`SecurityIdentityAugmentor` (`Rolvertaling`) vertaalt de rollen uit het token naar die drie, met het
voorvoegsel van dit portaal; elke andere rol valt weg. Resources gebruiken `@RolesAllowed` met de
korte namen, dus een vervolgticket schrijft `@RolesAllowed(Rol.BEHEERDER)` zonder te weten welk
portaal het is. Beheerder omvat meekijker; logboekinzage omvat niets, want alleen daar komen
persoonsgegevens van ondernemers in beeld.

**Rollen uit het access token** (`realm_access.roles`). Keycloak zet realm-rollen standaard alleen
daarin, niet in het ID-token. Een realm met de scope `microprofile-jwt`, zoals de Dev Service van
Quarkus, zet ze in `groups`; die plek telt alleen in dev, zodat in prod geen groep met een rolnaam een
rol kan geven.

**Alles achter inloggen, behalve health en de spec.** `/q/health/*`, `/openapi.json`,
`/api/v1/openapi.json`, `/.well-known/*` en `/uitgelogd.html` blijven open; de rest vraagt een sessie. De beheerpoort
(meldingen van Alertmanager) valt erbuiten: die heeft zijn eigen token.

**403 als problem+json** met `urn:fbs:fout:geen-toegang`, zoals de rest van de API.

**`GET /api/v1/ik`** geeft de app naam en rollen van wie ingelogd is. Het menu toont alleen de
schermen waarvoor de gebruiker een rol heeft; een scherm zonder rol toont "geen toegang". Bij een
verlopen sessie stuurt de API een redirect naar Keycloak; de app herlaadt dan de pagina.

**Dev en test.** In `quarkus:dev` start Keycloak als Dev Service met `alice` (alle rollen van beide
portalen) en `bob` (alleen meekijker). In de tests staat de OIDC-tenant uit en zet `@TestSecurity` de rollen. Twee
testklassen draaien tegen een nagebootste Keycloak (`quarkus-test-oidc-server`): `InloggenInDeBrowserTest`
met de configuratie van prod (authorization-code-flow, PKCE, nonce, Secure-cookies, rollen uit het
access token) en `InloggenMetTokenTest` met echte tokens als bearer.

**Bewuste afwijkingen.** De client authenticeert met een geheim (`client_secret_basic`) dat ZAD
levert; het OAuth NL-profiel vraagt `private_key_jwt`. Dat kan pas als ZAD per client een sleutel
toelaat; tot dan is het een bewuste afwijking (pas-toe-of-leg-uit). Hetzelfde geheim versleutelt de
cookies. Sterke authenticatie (MFA) dwingt de realm af, niet de app: de app vraagt geen `acr`.

**Logging zonder claims.** quarkus-oidc citeert bij een mislukte tokencontrole het hele token (naam,
e-mail); die categorieën staan uit (`QUARKUS_OIDC_MET_TOKEN` in fbs-testhulp), en `InloggenMislukt`
meldt de mislukking met de foutcodes van jose4j, het type van de oorzaak en, bij de terugkeer van
Keycloak, de OAuth-foutcode (alleen die uit RFC 6749 en OIDC Core). Het spoor staat alleen op DEBUG;
een geweigerd verversen is het gewone einde van een sessie en een INFO. Een geweigerde rol logt pad,
rollen en `sub`. Een rol die hier niet geldt, meldt `/ik`: een tikfout in het eigen voorvoegsel
altijd, een rol voor een ander portaal alleen als hier geen rol geldt.

## Gebruikersbeheer

In de beheerconsole van Keycloak, met het beheeraccount van de realm (OM, tabblad Toegang), met een
groep per magazijn en rol. Een scherm in het portaal waarmee een organisatie haar eigen mensen beheert,
valt buiten dit plan. De instructie staat in `demo/environment/zad-demo/beheerconsole.md` en
`magazijnportaal.md`.

## Verificatie

- `./mvnw clean verify -pl services/beheerconsole -am`.
- `RolvertalingTest`: leeg, één, meerdere, andere OIN, onbekende rollen, beheerder omvat meekijker.
- Per portaal: zonder rol 403 met problem+json, met de juiste rol 200, met de rol van een ander
  magazijn 403; `/api/v1/ik`; de nagebootste Keycloak met echte tokens.
