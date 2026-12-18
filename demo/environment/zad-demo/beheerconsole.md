# De beheerconsole op ZAD

De beheerconsole draait in een eigen project, `fb-m6c` ("FBS Beheerconsole"), met één component
`beheerconsole` op poort 8093. Een eigen project en geen component bij het stelselregister: de
toegangsmuur van ZAD geldt voor een heel project. De console krijgt schermen met niet-openbare
gegevens (magazijnen beheren, inzage in het logboek) en moet dan achter die muur kunnen, terwijl het
stelselregister publiek moet blijven.

Wat de console doet staat in [`services/beheerconsole/README.md`](../../../services/beheerconsole/README.md)
en in het plan [`docs/plans/2026-11-27-beheerconsole.md`](../../../docs/plans/2026-11-27-beheerconsole.md).
Dit bestand is de eenmalige inrichting. Lokaal draait dezelfde console in de demo-stack
([`docs/demo-runbook.md`](../../../docs/demo-runbook.md), §5c), zonder de inlogmuur van ZAD en zonder
token op de beheerpoort; de console logt zelf in bij een eigen Keycloak, zoals in hoofdstuk 5.

`zadctl project use` wist de API-key van het actieve project uit `.env.zadctl`. Werk voor dit
project daarom vanuit een eigen map met een eigen `.env.zadctl`, niet vanuit de root van de repo.

**Doe dit niet terwijl er een uitrol loopt** (`gh run list --workflow "Deploy ZAD"`): Operations
Manager vergrendelt op project.

## Wat er staat

Ingericht op 2026-11-27:

- project `fb-m6c`, aangemaakt met `zadctl project create "FBS Beheerconsole"`. Dat antwoord geeft
  het token `eerste` van het service-account `project-api` (rollen admin en ops), geldig tot
  **2027-11-27**. Het staat als repo-secret `ZAD_API_KEY_BEHEERCONSOLE`. Vernieuwen vóór die datum:
  een nieuw token voor `project-api` uitgeven (vraagt een step-up met 2FA) en het secret vervangen.
  Verloopt het, dan faalt elke uitrol naar dit project, en via `uitrol-poort` elke PR;
- component `beheerconsole`, poort 8093, geheugenlimiet 384 MiB;
- de env-namen hieronder, de alias, de attachment met de root, de health-check en `publish-on-web`;
- de inlogmuur (`keycloak` en `authorization-wall`, hoofdstuk 4), en het token en de netwerkregel
  voor de meldingen (hoofdstuk 3b). Met hoofdstuk 5 logt het portaal zelf in en gaat de muur eraf;
  dat hoofdstuk is nog niet uitgevoerd;
- deployment `test`, nog zonder component: de eerste uitrol naar main zet het component erin met zijn image.

Poorten zijn alleen bij het aanmaken van een component te zetten. Health staat op dezelfde poort
als de app.

## 1. Env

```bash
zadctl component add beheerconsole --port 8093 --memory-limit 384Mi \
  -e HTTP_TLS_TERMINATION=mesh \
  -e STELSELDOCUMENT_UITGEVER_OIN=00000000000000001000 \
  -e STELSELDOCUMENT_OMGEVING=demo
```

Uitgever en omgeving zijn die waarmee het stelselregister van deze omgeving ondertekent
([`stelselregister.md`](stelselregister.md), hoofdstuk 3). `HTTP_TLS_TERMINATION=mesh` zegt dat de
ingress TLS termineert.

## 2. Het stelselregister

Een alias, omdat alleen een alias `$DEPLOYMENT_NAME` kent: een preview leest zo het
stelseldocument van het stelselregister van dezelfde preview. Tussen projecten loopt verkeer alleen
over de publieke route, dus https:

```bash
Z=rig.prd1.gn2.quattro.rijksapps.nl
zadctl alias add -c beheerconsole \
  "STELSELREGISTER_URL=https://stelselregister-\$DEPLOYMENT_NAME-mpfs-rab.$Z"
```

## 3. De root van de stelselbeheerder

De publieke root uit [`stelselregister.md`](stelselregister.md), hoofdstuk 1 (`out/root.pem`), als
env-var. Zonder root weigert de console buiten dev en test te starten.

```bash
zadctl attachment add stelsel-root --from-file demo/environment/stelselregister/pki/out/root.pem
zadctl attachment assign stelsel-root -c beheerconsole \
  --provide-as env-var --env-name STELSELDOCUMENT_ROOT_PEM --yes
```

De vingerafdruk moet gelijk zijn aan die in de
[operator-handleiding van het stelselregister](../../../docs/operator-handleiding-stelselregister.md):
`openssl x509 -in <bestand> -noout -fingerprint -sha256`.

## 3b. Meldingen van Alertmanager

De Alertmanager van `fb-bva` ([`../zad-beheer/`](../zad-beheer/README.md)) stuurt zijn meldingen naar
`POST /q/meldingen` op de beheerpoort (28093), cluster-intern. Niet via de publieke API: die staat
achter de inlogmuur (hoofdstuk 4), en met die muur publiceert de Service alleen de oauth2-proxy
(4180). Een tweede poort van het component komt wel langs de muur, zonder publieke route. Drie dingen:

- **De beheerpoort als tweede poort**, de app-poort eerst (alleen die krijgt de publieke route):

  ```bash
  zadctl component update beheerconsole --ports 8093 --ports 28093
  ```


- **Het token.** Dezelfde waarde als het bestand `meldingen-token` dat `zad-beheer/inrichten.sh`
  aanmaakt; zonder token weigert de console elke melding (`MELDINGEN_ZONDER_TOKEN` bij de start).
  Vanuit een `.env`-bestand, zodat de waarde niet in een argument staat:

  ```bash
  env=$(umask 077 && mktemp) && trap 'rm -f "$env"' EXIT
  printf 'MELDINGEN_TOKEN=%s\n' "$(cat <basis>/fbs-beheer/meldingen-token)" > "$env"
  zadctl env add -c beheerconsole --env-file "$env" || zadctl env set -c beheerconsole --env-file "$env"
  ```

- **De netwerkregel**, inbound bij de console; de outbound-regel `meldingen-naar-beheerconsole` zet
  `zad-beheer/inrichten.sh` al bij `fb-bva`:

  ```bash
  # PATCH …/services/cross-domain-access/config/project/inbound, zie zad-beheer/inrichten.sh (regel())
  {"add":[{"name":"meldingen-naar-beheerconsole","to":{"component":"beheerconsole","port":28093},"from":{"project":"fb-bva","component":"alertmanager"}}]}
  ZAD_API_KEY=… .github/scripts/cross-domain-preview.sh zet fb-m6c test inbound meldingen-naar-beheerconsole
  ```

  De PATCH is een taak: wacht tot `zadctl task status <taak>` `completed` zegt. Vult je direct
  daarna in, dan meldt `cross-domain-preview.sh` dat de projectregel ontbreekt.

## 4. Health-check en publiek adres

```bash
zadctl service config set health-check -c beheerconsole \
  --set scheme=http --set port=8093 \
  --set liveness-path=/q/health/live --set readiness-path=/q/health/ready
zadctl service assign publish-on-web -c beheerconsole
```

Dezelfde probe staat in `gezondheidscontrole.sh` hiernaast. De probes lopen binnen het cluster en
hebben met de muur hieronder niets te maken.

**De inlogmuur** (gezet op 2026-11-30, vervangen door eigen inloggen in hoofdstuk 5). Zonder muur
toont `GET /api/v1/meldingen` aan iedereen welke diensten en magazijnen storing hebben, en wanneer de
bewaking stilligt. De dienst `keycloak` blijft ook na hoofdstuk 5 nodig:

```bash
zadctl service add keycloak
zadctl service config set keycloak --set 'restrict-access.enabled=false'
zadctl service add authorization-wall
zadctl service assign authorization-wall -c beheerconsole
```

## 5. Inloggen, rollen en gebruikersbeheer

Het portaal logt zelf in bij de Keycloak-realm van het project (`quarkus-oidc`), en leest de rollen
uit het token. De inlogmuur hierboven verdwijnt daarmee: die controleert wel het token, maar geeft de
app alleen headers door die een andere pod in dezelfde deployment kan vervalsen.

### 5a. Vóór de eerste uitrol van de versie die zelf inlogt

Dus vóór de PR met het inloggen uit draft gaat: de eerste preview rolt die versie al uit. Zonder
`OIDC_*`-variabelen start hij niet. Deze stappen rollen niet uit en raken de huidige versie niet;
de eerste uitrol van de nieuwe versie neemt ze mee.

**`keycloak` expliciet aan het component.** Het component heeft de dienst al via de muur (hoofdstuk 4),
maar de muur neemt de koppeling niet altijd mee ([`README.md`](README.md), hoofdstuk 2). Met de
koppeling krijgt het component `OIDC_URL`, `OIDC_REALM`, `OIDC_CLIENT_ID` en `OIDC_CLIENT_SECRET`.

```bash
zadctl -p fb-m6c --no-rollout service assign keycloak -c beheerconsole
zadctl -p fb-m6c -o json component list | jq -e '.[] | select(.component == "beheerconsole") | .services | any(. == "keycloak")'
```

**De rollen** heten in Keycloak `stelsel-meekijker`, `stelsel-beheerder` en `stelsel-logboekinzage`.
In de app vallen ze terug op meekijker, beheerder en logboekinzage (`services/beheerconsole/README.md`).
Ze komen uit de config van `keycloak`. **`config set` schrijft die config in zijn geheel**: een veld
dat je niet noemt, verdwijnt, en zonder `restrict-access`-blok weigert de muur. Kijk dus eerst met
`zadctl -p fb-m6c service config get keycloak` wat er staat, en zet dat mee. Een rol die uit de lijst
gaat, blijft in Keycloak staan: ZAD maakt alleen aan wat ontbreekt.

```bash
zadctl -p fb-m6c --no-rollout service config set keycloak \
  --set 'restrict-access.enabled=false' \
  --set 'realm-roles=[{name: stelsel-meekijker}, {name: stelsel-beheerder}, {name: stelsel-logboekinzage}]'
```

**Sterke authenticatie** regelt de realm, niet de app: wie met een rijksaccount inlogt, volgt de
eisen van de rijks-IdP; een lokaal account vraagt een OTP met het template `sso-support-otp`
(hieronder, Gebruikersbeheer).

### 5b. Na de uitrol: de muur eraf

Een versie die niet zelf inlogt, staat zonder muur open op internet, en een `unassign` geldt voor het
component, dus voor elke deployment, ook de previews. Daarom in deze volgorde:

1. **Elke deployment draait de versie die zelf inlogt.** Kijk in de gerenderde repo naar de tag per
   deployment (`test` en elke `pr-<n>`), of in de log naar de startregel `Beheerportaal: stelsel, rollen
   stelsel-*`. Een preview met een oudere versie ruim je eerst op of rol je opnieuw uit.
2. **Met de muur nog aan werkt inloggen.** In de browser: `/` opent na inloggen het portaal,
   `/api/v1/ik` toont de rollen die je toekende, en *Uitloggen* eindigt op `/uitgelogd.html`. Lukt dat
   niet, dan kent de client van de deployment de terugkeer-URI `https://<host>/` of de post-logout-URI
   `https://<host>/uitgelogd.html` niet. Voeg ze toe in de config van `keycloak`, met de rest van die
   config erbij (zie 5a); controleer met `config get` hoe de sleutel heet (de beschrijving van de dienst
   noemt hem `additional_redirect_uris`). Een preview heeft een eigen host. Volgens de beschrijving
   van de dienst komen de extra URI's naast de deployment-URL's, die ZAD zelf registreert; of de
   post-logout-URI daarbij hoort, zie je in deze stap.
3. **De muur eraf**, met uitrol (geen `--no-rollout` en geen `project refresh`):

   ```bash
   zadctl -p fb-m6c service unassign authorization-wall -c beheerconsole
   ```

4. **Controle, voor elke deployment** (`zadctl -p fb-m6c deployment list` geeft ze):

   ```bash
   for D in test pr-<n>; do
     curl -s -o /dev/null -w "$D %{http_code} %{redirect_url}\n" "https://beheerconsole-$D-fb-m6c.$Z/"
   done
   # 302 naar keycloak.rijksapp.nl/realms/fb-m6c-odcn-production: het portaal logt zelf in.
   # 403 met de inlogpagina: de muur staat nog, of de uitrol loopt; kijk zo opnieuw.
   # 200: geen inloggen. Zet dan meteen de muur terug:
   #   zadctl -p fb-m6c service assign authorization-wall -c beheerconsole
   ```

### Gebruikersbeheer

Gebruikers en hun rollen staan in de realm, en die beheer je in de beheerconsole van Keycloak:

1. **Inloggen.** In Operations Manager, project `fb-m6c`, tabblad **Toegang**, staan onder Keycloak
   het beheeraccount van de realm, het wachtwoord en een gedeelde OTP-code. Daarvoor heb je in het
   project de rol admin of owner nodig. Log in op `https://keycloak.rijksapp.nl/admin/` met dat
   account en kies de realm `fb-m6c-odcn-production`.
2. **Een groep per rol**, eenmalig: *Groups* → *Create group*, bijvoorbeeld "Stelselbeheer –
   beheerders", en onder *Role mapping* de realm-rol `stelsel-beheerder`. Zo ook voor meekijkers en
   logboekinzage. Een gebruiker toevoegen is dan één handeling.
3. **Iemand toegang geven.** Wie met een rijksaccount inlogt, staat daarna onder *Users*. Zet die
   gebruiker in de groep (*Users* → gebruiker → *Groups* → *Join group*). De rol geldt bij de volgende
   keer inloggen. Wil je iemand vooraf toevoegen, maak de gebruiker dan aan met hetzelfde e-mailadres
   en zet `account-link=automatic` in de config van `keycloak` (met de rest van die config erbij, zie
   hierboven): bij de eerste inlog met het rijksaccount koppelt Keycloak het aan dat account. Alleen
   voor rijksaccounts: Keycloak koppelt dan op e-mailadres, en dat is alleen veilig als de rijks-IdP dat
   adres heeft geverifieerd. Liever nog: eerst laten inloggen, dan de rol toekennen.
4. **Iemand zonder rijksaccount** krijgt een lokaal account. Daarvoor staat de realm op een template
   met een inlogscherm voor lokale accounts en een verplichte OTP: `template=sso-support-otp` in de
   config van `keycloak`, ook met de rest erbij. Maak de gebruiker aan
   onder *Users*, met een tijdelijk wachtwoord; wachtwoord en OTP stelt de gebruiker zelf in.
5. **Iemand de toegang afnemen:** uit de groep halen, of de gebruiker uitschakelen, en onder
   *Sessions* de lopende sessies beëindigen. Het portaal merkt dat binnen de levensduur van het
   ID-token (standaard 5 minuten): verversen lukt dan niet meer. Wie uit dienst gaat, verliest het
   rijksaccount en kan dan ook niet meer inloggen.

Het beheeraccount is gedeeld: Keycloak legt vast dát een rol is toegekend, niet wie van het team het
deed. Wil je dat herleidbaar (BIO), maak dan in de realm per beheerder een eigen account met alleen
de rol `manage-users` van de client `realm-management` en een eigen OTP, en houd het gedeelde account
voor noodtoegang. Laat de realm niet weghalen: een project dat de dienst `keycloak` verliest, verliest de realm
met alle gebruikers en groepen.

## De eerste uitrol

Een draft-PR bouwt geen image en krijgt geen preview. Loop bij de eerste run (zodra de PR ready for
review staat) deze punten na:

- **Het ghcr-pakket `fbs-beheerconsole` is publiek**, zoals elk nieuw pakket in de organisatie;
  "Controleer de publicatie" in de build-job haalt het anoniem op en vangt het als dat niet zo is.
  Raakt het component na een pull-fout uitgeschakeld, hef dat dan op met
  `zadctl deployment update-image <deployment> -c beheerconsole --image <dezelfde image>`.
- **De eerste preview kloont een lege `test`.** Env, alias, attachment en health-check staan op het
  component en gaan dus mee; het image geeft de action zelf mee. Faalt de kloon toch, zet het
  component dan met de hand in `test`: `zadctl deployment create test -c beheerconsole --image <image>`.
- **Komt de attachment mee in een preview?** Zo niet, dan start de preview niet ("root ontbreekt").
- **Na de merge hangt elke PR naar main aan dit vijfde project.** `uitrol-poort` is verplicht;
  controleer direct na de merge `deploy-test-beheerconsole`.

Daarna:

```bash
U=https://beheerconsole-test-fb-m6c.rig.prd1.gn2.quattro.rijksapps.nl
# Met de muur (vóór hoofdstuk 5): 403 met de inlogpagina op /, 401 op /api/.
# Na hoofdstuk 5: 302 naar Keycloak op beide.
curl -s -o /dev/null -w '%{http_code}\n' "$U/"
curl -s -o /dev/null -w '%{http_code}\n' "$U/api/v1/stelsel"
```

Daarna in de browser, na inloggen: `$U/stelsel` hoort het stelseldocument als geldig te tonen, met
evenveel organisaties als het stelselregister publiceert, en `$U/meldingen` de hartslag van de
monitoring.

## Opruimen van previews

`cleanup-preview.yml` ruimt de preview in dit project op zodra de leg voor `fb-m6c` op main staat.
Previews van de PR die dit project introduceert, ruim je met de hand op
(`zadctl deployment delete pr-<n>`). Het project heeft geen database.
