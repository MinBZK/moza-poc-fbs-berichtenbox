# ZAD deploy & GitOps (debug)

Debug-gids voor de ZAD-omgeving: waar de grond-waarheid staat, wat een component wel en niet kan,
en welke valkuilen een deploy-onderzoek op een dwaalspoor zetten. CLAUDE.md vat hiervan alleen de
kern samen en verwijst hierheen.

ZAD draait op **Argo CD GitOps**: de bron van waarheid is Git, niet de cluster of de
Operations-Manager-API. Argo-Applications hebben `selfHeal: true` + `prune: true`, dus
een directe `kubectl`- of live-OM-wijziging aan een draaiende deployment wordt
teruggedraaid naar wat in Git staat. Reactiveren/schalen moet dus via OM (dat commit
naar de Git-repo die Argo volgt), niet handmatig in de cluster of in de gerenderde repo.

**Projecten (project-id = OM-project; staat in de env van `.github/workflows/deploy.yml` én in de
matrix van `.github/workflows/cleanup-preview.yml` — wijzig een id op beide plekken, anders
ruimt de opruiming een ánder project op en verifieert ze daar: zolang dat project bestaat is de
run groen en blijft de preview staan):**
`berichtenuitvraag` = `mpfb-8wh` (`redis`, `uitvraag`, `toxiproxy-aanmeld`, `toxiproxy-redis`),
`magazijnen` = `mpfm-w3h` (`magazijna`, `magazijnb`, `magazijnportaala`, `magazijnportaalb`, `democonsole`, `demopersonas`,
`magazijnsimulator`, `portaal`), `externe-stubs` = `mpfpsm-lcl` (`profiel`, `notificatie`,
`toxiproxy-profiel`, `toxiproxy-notificatie`), `stelselregister` = `mpfs-rab` (`stelselregister`), `beheerconsole` = `fb-m6c` (`beheerconsole`).
Deployment-namen: `test` (baseline, push→main) en `pr-<n>` (previews, clone-from `test`).
Een draft-PR krijgt geen preview; die rolt uit zodra de PR ready for review is. Previews worden
opgeruimd door `cleanup-preview.yml` bij het sluiten van de PR; een gemiste opruiming haal je in
met `gh workflow run cleanup-preview.yml -f pr=<n>`.

`democonsole` is het bedieningspaneel van de demo. Het staat in `mpfm-w3h` en niet in een eigen
deployment omdat `postgresql-database` deployment-gebonden is: alleen een component ín dezelfde
deployment als de magazijnen erft hun database-secret, en dat secret is wat de legen-knop mogelijk
maakt. De eenmalige creatie staat in `demo/environment/zad-demo/README.md`.

**Eerste blik bij een vastgelopen `test`: het statusdashboard** (groep `fbs-test`, zie
[`statusdashboard.md`](statusdashboard.md)). Dat laat zien welk onderdeel wegvalt en sinds wanneer,
vóór je een manifest opent.

Zes ZAD-eigenschappen die bepalen wat een component wél en niet kan, alle zes geverifieerd in
`RijksICTGilde/RIG-Cluster`:

- De inhoud van een **attachment** wordt ongewijzigd gemount (geen `$DEPLOYMENT_NAME`-substitutie,
  anders dan bij aliassen).
- **`command`** staat niet in `AddComponentRequest`/`UpdateComponentRequest` en kent `zadctl` niet,
  dus een startcommando is UI-handwerk.
- Een **`cross-domain-access`-regel** noemt altijd één concrete peer-deployment — een regel waarvan
  die open blijft, wordt bij het genereren overgeslagen. Eén regel opent bovendien één poort op één
  component bij één peer (`cross_domain_access/merge.py`), dus elke hop is een eigen regel. Gevolg:
  cluster-intern verkeer naar een ánder project volgt geen preview, tenzij de regel per deployment
  wordt bijgeschreven
  (`PATCH /api/v2/projects/{p}/services/cross-domain-access/config/deployment/{d}/{inbound,outbound}`).
- Zo'n regel wordt **opgelost op het moment dat OM de deployment rendert**: noemt hij een
  peer-deployment die dan nog niet bestaat, dan slaat OM hem stil over en rendert hem niet opnieuw
  zodra die peer er wél is (`cross_domain_access/resolve.py`). Met `rollout=false` (API) of
  `--no-rollout` (`zadctl`) sla je een wijziging alleen op; de resolver leest het projectbestand, dus
  zo'n deployment telt al als bestaand. `.github/scripts/preview-klaarzetten.sh` zet zo een nieuwe
  preview klaar vóór zijn eerste uitrol, met elk eigen image vastgepind op zijn digest
  (`<image>:<tag>@sha256:…`): OM rolt een upsert die het projectbestand niet verandert **niet** uit,
  ook niet met `rollout=true` (taakresultaat `processing: skipped`, zonder `reason`; zo sinds de
  taken van OM `rollout_project` heten, half december 2026). Stonden de kale tags er al, die de
  deploy daarna upsert, dan bleef de preview `Pending`, zonder gerenderde manifests. Met de digest
  draait een render van buitenaf ertussen evengoed de code van de PR. Een uitgestelde wijziging telt in OM als "wacht op uitrol"
  tot een refresh van het héle project, ook nadat een deploy hem uitrolde (`core/task_rollout.py`).
  De per deployment ingevulde regels staan in de projectspec ónder die deployment
  (`deployments[].services`) en verdwijnen met hem; ze apart weghalen hoeft dus niet. Een patch mét
  uitrol op één deployment laat OM wel het héle project herverwerken en op elke deployment wachten,
  en een patch op een deployment die niet bestaat wordt een mislukte taak die het project toch
  vergrendelt.
- Een component **draagt meer dan één poort** (`ports: [...]`), maar publiceert er één: elke poort
  ná de eerste wordt een extra Service-poort en de Ingress pakt alleen `ports[0]`
  (`service.yaml.jinja`, `project_manager.py`). Zo blijft een beheerpoort cluster-intern terwijl de
  eerste poort publiek gaat.
- Zonder de **`health-check`**-dienst rendert ZAD drie blinde TCP-probes op `ports[0]` — een
  `startupProbe`, een `livenessProbe` (30s × 3 → herstart) en een `readinessProbe` (2s × 3), af te
  lezen uit elk `*-deployment.yaml` in `rig-cluster-application-test`. Sluit de applicatie die poort
  bewust (een proxy die je uitzet), dan herstart de pod anderhalve minuut later; is het een
  TLS-luisteraar, dan logt hij elke twee seconden een afgebroken handshake. Mét de dienst kies je
  scheme, poort en twee paden: `liveness-path` voedt de startup- én de livenessProbe, dus nooit een
  pad dat meezakt met een database. De configuratielaag hangt aan het component binnen het project,
  niet aan een deployment, dus elke deployment van dat component leest dezelfde instelling. De keuze
  per demo-component staat in `demo/environment/zad-demo/README.md` hoofdstuk 9, met het script dat
  hem zet. Twee eigenschappen bij de eerste apply vastgesteld: de dienst slaat óók aan op een
  component dat al bestond (geen hercreatie nodig), en ZAD rendert een probe op een poort die niet
  in `ports.inbound` staat. De API-key is per project, dus `-p <ander project>` met de verkeerde key
  geeft 401.

**Drie GitOps-lagen (allemaal `RijksICTGilde`-repos, `gh api` leest ze — deels private):**

| Repo / pad | Wat |
|------------|-----|
| `rig-cluster-projects` → `projects/<project-id>.yaml` | OM-projectspec: componenten, resources (auto-tune-history), aliassen (cross-project-URL's op `$DEPLOYMENT_NAME`), SOPS-versleutelde env. `redis` pint hier zijn `image:`; app-componenten krijgen hun tag uit de deploy. |
| `argo-applications` → `odcn-production/<project-id>/` | Eén `*-<deployment>-argocd-application.yaml` per deployment. Toont `spec.source.repoURL`/`path`/`targetRevision` + `syncPolicy` (bevestigt `selfHeal`/`prune`). |
| `rig-cluster-application-test` → `odcn-production/<project-id>/<deployment>/` | **Gerenderde k8s-manifests die Argo daadwerkelijk synct.** Hier staat de échte image-tag én `replicas` per component (bv. `test/uitvraag-deployment.yaml`). Dit is de grond-waarheid bij elk pull-/schaal-probleem. |

**ZAD CLI (`zadctl`) — eerste ingang, boven handmatige OM-API-calls.**
[RijksICTGilde/zad-cli](https://github.com/RijksICTGilde/zad-cli) (EUPL-1.2) dekt hetzelfde
OM-API-oppervlak plus ontdekbaarheid, JSON-output en exitcodes; `zadctl logs` is het
belangrijkste dat we met de hand nooit gebruikten. Val terug op rauwe OM-calls voor wat de
CLI niet aanbiedt.

```bash
# Linux (Intel/AMD; ARM: linux_arm64)
mkdir -p ~/.local/bin && curl -fsSL -o /tmp/zadctl.tgz \
  https://github.com/RijksICTGilde/zad-cli/releases/latest/download/zadctl_linux_amd64.tar.gz
tar -xzf /tmp/zadctl.tgz -C ~/.local/bin zadctl && zadctl --version   # `zad` = tweede naam

# macOS (Apple Silicon; Intel-Mac: darwin_amd64)
mkdir -p ~/.local/bin && curl -fsSL -o /tmp/zadctl.tgz \
  https://github.com/RijksICTGilde/zad-cli/releases/latest/download/zadctl_darwin_arm64.tar.gz
tar -xzf /tmp/zadctl.tgz -C ~/.local/bin zadctl
xattr -d com.apple.quarantine ~/.local/bin/zadctl 2>/dev/null || true   # zonder dit weigert Gatekeeper de ongesigneerde binary
zadctl --version

zadctl login                    # SSO (Keycloak); de ZAD_API_KEY_*-secrets zijn niet lokaal leesbaar
zadctl project use mpfb-8wh     # of mpfm-w3h / mpfpsm-lcl / mpfs-rab / fb-m6c; schrijft .env.zadctl (0600, gitignored)
```

**Een projecttoken komt niet uit de login.** De projectlijst draagt geen token, en de
API neemt het SSO-token niet aan (`401 … provide X-API-Key header`). Maak per project een token in
OM, tabblad **Team** → **Leden en tokens**; het hoort bij jou, doet wat jouw rol daar mag en verloopt
na hoogstens 90 dagen. Zet het als `ZAD_API_KEY` (omgeving of `.env.zadctl`); een 401 op een token
dat eerder werkte, is meestal een verlopen token.

**Inloggen vanuit een container** (onze dev-omgeving): `zadctl login` zet een loopback-listener
op in de container, terwijl de browser op de host draait — `http://127.0.0.1:<poort>/callback`
komt daar nooit aan, en de device-flow is op de Keycloak-client `zad-cli` uitgeschakeld
(*"The flow is disabled for the client"*). Werkende route: start `zadctl login --browser
--no-open` op de achtergrond, open de geprinte URL in de browser, en stuur na het inloggen de
volledige — in de browser falende — callback-URL uit de adresbalk vanuit de container naar de
wachtende listener met `curl -s "<callback-url>"`. Dat moet hetzelfde login-proces zijn (het
houdt `state` en de PKCE-verifier vast) en de `code` verloopt binnen ~1 minuut. Het
geschreven `.env.zadctl` hoort bij de directory waar je de login draaide en wordt nergens
anders gelezen: kopieer hem mee naar de werkmap van waaruit je de CLI gebruikt.

| Commando | Waarvoor |
|----------|----------|
| `zadctl logs <deployment> -c <component> -n 200 --since 1h` | Pod-logs (API-equivalent: `GET /api/logs/{project}?deployment=&component=&lines=`, max 1000) |
| `zadctl deployment list` / `describe <d>` / `url <d> -c <c>` | Deployments, component-images, publieke adressen |
| `zadctl deployment update-image` / `refresh <d>` | Image zetten / reconcilen; beide zetten een uitgeschakeld component ook weer aan (zie de valkuilen hieronder) |
| `zadctl deployment delete <d>` → `create <d> …` | De delete+upsert-herstelroute; **destructief**, lees eerst de waarschuwing onderaan |
| `zadctl resource tune` / `sanitize` | Auto-tune CPU/geheugen op werkelijk gebruik; kapotte deployments detecteren |
| `zadctl project pending` / `refresh` | Wat is opgeslagen maar nog niet uitgerold, en alles alsnog uitrollen |
| `zadctl guide [--section <naam>]` | Volledige uitleg, zonder credentials; `--output json` voor agent-gebruik |

**Niet elke log staat in dezelfde tijdzone.** Onze eigen diensten en demo-onderdelen draaien in
`Europe/Amsterdam` en zetten de offset in elke logregel (`2026-09-10 11:15:30,123+02:00`), dus hun
tijdstip is eenduidig. Componenten uit een extern image — `redis`, de FSC-componenten — loggen in
UTC, en de WireMock-stubs in Nederlandse tijd; geen van drieën zet er een offset bij. Het `portaal`
is ook een extern image en krijgt op ZAD geen `TZ` mee; ga er bij zijn log niet van uit dat een
tijdstip in Nederlandse tijd staat. Leg zo'n tijdstempel dus niet zomaar naast een regel van onze
diensten of naast je klok. `--since 1h` is relatief en heeft er nergens last van.

Voor scripts en agents: `-o json` op elk commando (data naar stdout, diagnostiek naar
stderr), `--dry-run` toont de request zonder te sturen (en bereikt OM dus niet: een verlopen
sessie of een component dat niet bestaat blijkt er niet uit), `--yes` beantwoordt de
bevestigingsprompts. Dat zijn er meer dan `delete`/`remove`/`clear`/`unset`/`restore`:
`service config set` schrijft het hele document en vraagt bevestiging vóór het een veld
weggooit, dus in een reeks hoort `--yes` erbij. `--strict` maakt "gelukt maar degraded"
non-zero — maar niet bij een taak die door een gelijktijdige uitrol is overruled: die meldt
`status: superseded`, is een succes met exit 0 en géén waarschuwing. Daarvoor is `zadctl
project pending` het instrument. Exitcodes: `1` = eigen input/config/app, `2` =
platform/netwerk (retry zinvol), `3` = niet te attribueren. **De API-key is per project**: met
`-p <ander project>` en de key uit een andere `.env.zadctl` krijg je 401. CI blijft
`zad-actions` gebruiken; de CLI is voor handwerk en debuggen.

**OM-API rechtstreeks** — vanuit CI, of waar de CLI niets voor heeft (per-project
`X-API-Key`, secrets `ZAD_API_KEY_UITVRAAG`/`_MAGAZIJNEN`/`_PROFIEL`): basis
`https://operations-manager.rig.prd1.gn2.quattro.rijksapps.nl/api`, spec op `/openapi.json`.
Handig (v2, read-only tenzij anders): `GET /projects/{p}/deployments` (lijst),
`GET …/deployments/{d}` (detail incl. component-images), `PUT …/deployments/{d}/image`
(zet image per component), `POST …/deployments/{d}/:refresh` (reconcile; heft een
image-pull-uitschakeling op, zie de valkuilen hieronder).

**OM vergrendelt op project, niet op deployment.** Een nieuwere taak waarvan het bereik dat van
een lopende deploy omvat, neemt diens wachtstap over: dezelfde deployment die opnieuw wordt
uitgerold, of een projectbrede taak (zoals `project refresh`). De wachtende taak eindigt dan als
`superseded`, met in `superseded_by` de taak die het werk afmaakt. Uitrollen van verschillende
deployments in één project nemen elkaar niet over.

`zadctl` zelf eindigt daarbij met 0 en zonder waarschuwing. `zad-actions/deploy` volgt de overname
(vanaf v4.3.0): de stap wacht met `zad task wait` op de overnemende taak, meldt de overname als
`notice` in het log en schrijft pas daarna `Deployment successful`. De stap faalt in twee gevallen,
en de melding noemt beide keren de oorzaak:

- de overnemende taak eindigt `failed` of `cancelled` — de melding noemt die taak;
- de wijziging is opgeslagen maar niet uitgerold — de melding noemt het aantal wachtende
  wijzigingen en `zad project refresh`, het commando dat ze alsnog uitrolt.

Vanaf v4.4.0 leest de stap ook het eindresultaat van de overnemende taak op ongezonde componenten,
zoals bij een directe uitrol (zie "Gelukt, maar ongezond" hieronder); `zad task wait` doet dat zelf
niet. Alleen componenten van déze deployment tellen: een projectbrede taak noemt ook de buren.

Elke wachtstap is afzonderlijk begrensd door `task-timeout`, de keten door tien overnames. De
preview-deploys laten twee volle wachtstappen toe (`timeout-minutes: 35` bij een `task-timeout` van
900 s). Een langere keten loopt tegen die grens aan; de job is dan afgebroken, niet mislukt, en
opnieuw draaien volstaat zodra het project stil is (`gh run list --workflow "Deploy ZAD"`).

Blijft staan: **geen handmatig OM-werk terwijl er een deploy loopt**. Een projectbrede taak neemt
de lopende deploy over, en een handmatige taak die faalt, laat die deploy nu mee falen. De
concurrency-groepen in `deploy.yml` staan per project **en** PR, dus die sluiten zo'n samenloop niet
uit.

**Gelukt, maar ongezond: een groene deploy-job zegt niet dat alles draait.** OM kan een uitrol
accepteren en tegelijk melden dat componenten ongezond zijn:

```
"headline": "The operation succeeded, but some components are unhealthy.",
"details": ["uitvraag (image_pull): Registry kon de container image niet leveren"]
```

Meestal is het `image_pull` met "Registry kon de container image niet leveren": de
pull-through-mirror `rcr.rijksapps.nl` levert een net gepusht image nog niet. Dat gebeurt bij
vrijwel elke uitrol van een eigen, vers gebouwd image (26 van 28 deploy-jobs in de week na v4.4.0)
en leidde in die week nergens tot een uitgeschakeld component (`disabled-image`, zie hieronder):
het ophalen wordt opnieuw geprobeerd, en de oude pod blijft antwoorden tot de nieuwe draait.
`zad-actions/deploy` maakt van die melding vanaf v4.4.0 een `::warning::`-annotatie in de
samenvatting van de run, ook na een overname. De job blijft groen: met `fail-on-warnings` aan zou
vrijwel elke deploy rood worden (meting in
`docs/plans/2026-10-15-zad-deploy-faalt-op-waarschuwingen.md`). Valt een deployment raar om, kijk
dan eerst in de annotaties van zijn laatste deploy-run, ook als die groen is. Ontbrekende resources
(een Service, de Redis van een preview) staan er niet in: die meldt OM niet als waarschuwing.

Draait een component na zo'n melding blijvend niet (oude tag of `replicas: 0` in het gerenderde
manifest), dan is herstellen opnieuw uitrollen (zie "Een door OM uitgeschakeld component"
hieronder). Let op: sinds half december 2026 slaat OM een upsert over die het projectbestand niet
verandert (`processing: skipped`, zonder `reason`), en dat geldt ook voor dezelfde tag nogmaals. Is
de taak zo overgeslagen, gebruik dan `zadctl deployment refresh <d>`. Twee valkuilen bij het
herdraaien:

- **`gh run rerun --failed` draait een groene job niet opnieuw.** Struikelt pas een afhankelijke job
  over de half gelukte uitrol (`deploy-preview-magazijnen` die de Redis van het uitvraag-project
  niet bereikt), dan wijst de rode job naar het verkeerde project en verandert herhalen niets. Draai
  op een PR de hele run opnieuw (`gh run rerun <run-id>`). Vanaf poging 2 krijgt de PR-tag een
  `-r<poging>`-suffix, dus rolt alles echt opnieuw uit. Met `--failed` draait `meta` niet mee en
  blijft de tag gelijk: de herhaalde deploy-jobs upserten dan niets nieuws, OM slaat ze over, en ze
  worden groen zonder dat er iets gerenderd of afgewacht is. Alleen de uitvraag valt daarbuiten,
  want daar toetst `uitvraag-preview-uitrol.sh wacht` de deployment zelf.
- **Op `main` alleen de nieuwste run opnieuw draaien.** De tag `main-<sha7>` heeft geen
  poging-suffix, en de concurrency-groepen `zad-*-test` zetten jobs achter elkaar, niet op volgorde
  van commit. Een oudere run rolt `test` dus groen terug naar de images van zijn commit. De volgende
  uitrol naar `test` herstelt een uitgeschakeld component vanzelf; wie niet wil wachten, zet het
  aan met één `update-image` op de huidige tag.

**Valkuilen bij debuggen (geleerd uit een ImagePullBackOff-melding):**
- De UI-melding **"uitgeschakeld: image ontbreekt"** + logs **"No resources found in
  namespace"** = `replicas: 0` in het gerenderde `*-deployment.yaml`. Er draait niets;
  het is een schaal-/enable-probleem, geen image-probleem.
- De **"Technische details"-ImagePullBackOff kan een bevroren, verouderd event zijn**
  (bv. een oude `:main`-tag) terwijl de gesyncte manifest allang een geldige tag heeft.
  **Verifieer altijd eerst de tag/`replicas` in het gerenderde `*-deployment.yaml`** vóór
  je de UI-fouttekst gelooft.
- De workflow pusht tags `main-<sha7>` (push→main) en `pr-<n>-<sha7>` (PR) — **nooit** een
  kale `:main` of `:pr-<n>`. Zie de `meta`-job in `deploy.yml`. Een deployment die `:main`
  verwacht, is handmatig/verouderd geconfigureerd.
- **Image-tags moeten uniek zijn per commit.** Argo synct op verschil in het gerenderde
  manifest; een herbruikte tag laat dat manifest ongewijzigd, dus rolt er niets uit en
  blijft de preview op de eerste build hangen terwijl de deploy-check groen is
  (`imagePullPolicy: Always` werkt pas bij een herstart). Bij PR-sluiten ruimt
  `cleanup-preview-images` alle `pr-<n>-*`-versies in ghcr op.
- **`main-<sha7>`-tags hebben een bewaartermijn.** `preview-resten.yml` verwijdert ze zodra ze
  ouder zijn dan de laatste geslaagde uitrol van main, ouder dan 14 dagen en niet bij de 10
  nieuwste van hun package horen. Wat de deploy-workflow uitrolde, blijft dus staan; wat je met de
  hand terugzet (`update-image` op een oudere tag), niet. Wil je zo'n versie houden, hang er dan een
  tweede tag aan: een versie met een andere tag dan `main-<sha7>` wordt nooit verwijderd.

  ```bash
  docker buildx imagetools create --prefer-index=false \
    --tag ghcr.io/minbzk/<package>:behouden-<reden> ghcr.io/minbzk/<package>:main-<sha7>
  ```

  `--prefer-index=false` is nodig: zonder maakt `imagetools` van een enkel manifest een nieuwe
  index met de tag erop, en blijft de versie zelf onbeschermd. Een getagde index laat bovendien de
  opruiming van ongetagde versies in dat package stilvallen. Controleer daarom met
  `docker buildx imagetools inspect` dat beide tags dezelfde digest tonen. `crane tag` werkt ook.

  Een tag die al weg is, terugzetten kan niet; bouw die commit dan opnieuw.
- De ghcr-images (`ghcr.io/minbzk/fbs-*`) zijn **public**; ZAD trekt ze via de
  pull-through-mirror `rcr.rijksapps.nl/ghcr-rig/minbzk/*`. Een 404 op een bestaande,
  publieke tag wijst op de mirror/registry-config aan ZAD-zijde, niet op onze push.
- **Faalt elke uitrol in één project op `Timeout waiting for application '<project>-project' to
  be synced and healthy`, kijk dan naar de andere deployments in dat project**, niet naar de
  eigen. `zadctl deployment describe <d>` op een oude preview kan `OutOfSync` geven met een
  `SharedResourceWarning`: een resource hoort bij twee Argo-Applications tegelijk. Zo ging het
  toen OM op 14 december 2026 de namespacebrede NetworkPolicies van elke deployment naar
  `_project` verhuisde. Een preview die daarna niet opnieuw gerenderd was (pr-410 in `mpfs-rab`),
  droeg ze nog zelf, en `mpfs-rab-project` werd nooit meer gezond: elke uitrol van het
  stelselregister, die naar `test` incluis, liep op de time-out stuk. Een nieuwe preview bleef
  daarbij `Pending` en antwoordde met "Applicatie niet gevonden". Herstel:
  `zadctl deployment refresh <oude preview>` rendert hem opnieuw zonder die resources; na een
  paar minuten is de waarschuwing weg.
- **Een door OM uitgeschakeld component zet je weer aan met een rollout, niet met een
  delete.** Eén `update-image` volstaat — **ook met exact dezelfde tag**:

  ```bash
  zadctl -p <project> deployment update-image <deployment> -c <component> --image <zelfde image>
  ```

  Het `disabled`-blok verdwijnt daarmee uit de projectspec en het gerenderde manifest gaat
  van `replicas: 0` terug naar 1. Niet opnieuw vastgesteld sinds OM een upsert zonder wijziging
  overslaat (half december 2026); het weghalen van dat blok is wel een wijziging. Eindigt de taak
  toch op `processing: skipped`, kijk dan in de projectspec of het blok er nog staat. Twee
  mechanismen doen dat, met verschillende reikwijdte:

  | Route | Wat het opheft |
  |-------|----------------|
  | `update-image`, en een upsert van een bestaande deployment (dus ook een herdraai van onze deploy-workflow) | **elke** uitschakeling, ongeacht de reden — image-pull, OOM, crashloop |
  | Een door een mens gestarte (her)verwerking: `zadctl project refresh`, `deployment refresh`, UI-"herverwerken" | alleen een **image-pull**-uitschakeling; die is als enige aan `disabled-image` te herkennen |

  De eerste route loopt over `ActionEvent.REDEPLOY`: nieuwe inhoud maakt het oordeel over de
  oude inhoud ongeldig, dus wist elke dienst wat hij had vastgelegd. De tweede is de
  `disabled-image`-sweep, die op een handmatige (her)verwerking ook een ongewijzigde tag
  opnieuw probeert — precies het geval van een transiënte registry-fout. De automatische
  herverwerking ná een uitschakeling doet dat bewust niet, anders gaat een echt kapot
  component flapperen. Blijf je na een rollout op `replicas: 0` staan, kijk dan naar
  `disabled-reason` in de projectspec: OM heeft het component dan opnieuw uitgezet, met een
  verse reden.

  Noem het component expliciet (`-c <component>`): de hook raakt alleen wat in de
  image-update genoemd wordt.

- **Herscheppen is het zware alternatief, alleen als een rollout de uitschakeling niet
  houdt.** `DELETE /api/v2/projects/{p}/{d}` (let op: korte pad, zónder `/deployments/`) →
  `POST /api/v2/projects/{p}/:upsert-deployment` (body: `deploymentName` +
  `components:[{reference,image}]`). Upsert-na-delete = create → start **enabled**, synct
  gezond, trekt de geldige tag prima. Env overleeft (staat in de project-spec, niet in de
  deployment). Dit is precies wat onze zad-actions **cleanup** (delete) + **deploy**
  (upsert) doen; de workflow verwijdert `test` nooit, dus doe het met de hand tegen de
  baseline. **DESTRUCTIEF:** `DELETE` draait Argo `prune`+`Delete`
  en, voor projecten met de `postgresql-database`-service, `database_cleanup` →
  DB-data weg — geverifieerd 2026-07-02 voor magazijnen `mpfm-w3h`. Hetzelfde geldt
  voor uitvraag `mpfb-8wh` zodra de LDV-PostgreSQL-migratie die service daar aan het
  `uitvraag`-component koppelt (handmatige OM-stap — voor uitvraag niet apart
  geverifieerd). Projecten zónder DB (externe-stubs `mpfpsm-lcl`: enkel wiremock-stubs,
  ephemeral) verliezen niets.

## De database-rol van een deployment: de connection limit

Elke deployment krijgt van OM één PostgreSQL-rol `<project>_<deployment>` (plus een `_ro`-rol) met
een `CONNECTION LIMIT`. Een rol is in PostgreSQL het account waarmee een client inlogt; alle
componenten van een deployment loggen in met dezelfde gebruikersnaam en hetzelfde wachtwoord. Die
limiet zit op de rol en niet op de database of het component: in `mpfm-w3h` delen `magazijna`,
`magazijnb` (met hun logboek), `democonsole` en `magazijnsimulator` hem samen.

**Hij is een instelling van de dienst `postgresql-database`**, veld `connection-limit` (1–500,
platformstandaard 20). Een deploymentwaarde wint van de projectwaarde, die wint van de standaard. OM
leest bij elke verwerking `rolconnlimit` en zet de rol bij een verschil op de berekende waarde, ook
een bestaande rol. Een `ALTER ROLE` met de hand houdt daardoor niet langer stand dan de volgende
verwerking — zo verloor `test` begin oktober 2026 ongemerkt zijn handmatig opgehoogde limiet en zakte
hij terug naar twintig.

```bash
zadctl -p mpfm-w3h service config get postgresql-database
zadctl -p mpfm-w3h service config set postgresql-database --target project --set connection-limit=100
```

`config set` schrijft het hele document van die laag: een veld dat je niet noemt, verdwijnt. Lees
dus eerst met `get` wat er staat.

**Wat er staat:** `mpfm-w3h` heeft `connection-limit: 100` op projectniveau, en dus elke deployment,
ook een nieuwe preview, zonder handwerk. Honderd is de som van wat de componenten maximaal
openhouden, met een kleine marge:

| component | max |
|---|---|
| `magazijna`, `magazijnb` | 2 × 21 (`quarkus.datasource.jdbc.max-size=20`, plus één logboek-connection) |
| `democonsole` | 2 × 2 (`jdbc.max-size` per datasource) |
| `magazijnsimulator` | 50 (`DB_POOL_MAX`-default) |
| **som** | **96** |

Groeit een van die pools, verhoog dan de limiet mee; kies hem niet ruimer dan de som, want elke rol
claimt ruimte op de databaseserver die alle projecten delen. `mpfb-8wh` (alleen de ene
logboek-connection van de uitvraag) en `mpfpsm-lcl` (geen database) staan op de standaard.

**Hoe een te krappe limiet zich meldt.** In de log van het component `FATAL: too many connections for
role "<rol>"` en reeksen `Retrying establishment of connection`, terwijl zijn pool-regel gezond oogt —
een geweigerde poging telt niet mee in de tellers van de pool, en de piek blijft steken onder het
maximum. Aan de aanroepende kant zie je alleen time-outs: op 2026-09-15 brak de uitvraag in één
ophaalronde ruim veertig gesimuleerde magazijnen af op `timeout period of 12000ms`, terwijl de
berichten gewoon in de database stonden. Wie dan naar de vulling kijkt, zoekt op de verkeerde plek.

### Env per component en per deployment

`zadctl env` kent twee lagen, en dat is precies wat een preview van `test` laat verschillen:

```bash
zadctl env add -c <component> KEY=waarde                      # geldt voor elke deployment
zadctl env add -c <component> --deployment test KEY=waarde    # alleen voor test, wint van de regel erboven
```

- **Uitlezen kan alleen componentbreed:** `zadctl env list` kent geen `--deployment`, en de API geeft
  waarden niet terug (`(set, not returned by the API)`). De laag lees je af uit de projectspec:
  componentbreed staat onder `components[<c>].user-env-vars`, een override onder
  `deployments[<d>].components[<c>].user-env-vars`.
- **Een override op `test` reist niet mee naar een preview.** `ProjectManager.upsert_deployment`
  kopieert bij `cloneFrom` alles van de bron behalve `["name", "components", "backup", …]`, en bouwt
  de componenten van de nieuwe deployment uitsluitend uit de `{reference, image}`-paren die de
  workflow meestuurt. Diensten op deploymentniveau (cross-domain-access, postgresql-database) worden
  wél gekopieerd — dat was de oorzaak van de preview-netwerkregels die naar `test` bleven wijzen.
- **Hetzelfde geldt voor geheugen.** Op `test` stond de uitvraag (`mpfb-8wh`) op 733Mi, terwijl een
  preview de componentwaarde kreeg: 196Mi, ooit door `resource tune` zo afgesteld. Bij een
  ophaalronde over honderd organisaties herstartte de uitvraag op de preview daardoor midden in de
  ronde; zichtbaar als een stroom die halverwege afbreekt en een readiness-check die even `503`
  geeft. Lees bij twijfel de `resources` in het gerenderde manifest van béide deployments. Sinds
  2026-10-14 staat 733Mi op componentniveau. Een volgende `resource tune` stemt af op het gebruik
  van dat moment en kan de limiet weer laten krimpen; tune dus pas ná een volle fan-out.
- **Een env-wijziging rolt direct uit:** OM rendert opnieuw en de pods herstarten binnen een minuut
  (gemeten 2026-09-16), ondanks dat de waarden via `envFrom` uit een secret komen zonder
  checksum-annotatie.
- **Meet nooit de eerste ophaalronde ná zo'n herstart.** Die viel op een preview op 93 van de 98
  gesimuleerde magazijnen in een time-out; twee minuten later waren het er twee. Een demo direct na
  een uitrol oogt daardoor kapot terwijl er niets stuk is.
