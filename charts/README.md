# Helm-chart voor de berichtendiensten

`fbs-dienst` installeert één dienst van het Federatief Berichtenstelsel op Kubernetes:
berichtenuitvraag, berichtenmagazijn, magazijnportaal of stelselregister. De chart is gemaakt voor
[Fundament](https://docs.fundament-poc.nl/docs/), dat routeert met Envoy Gateway en HTTPRoutes,
maar werkt op elk cluster met Gateway API of een Ingress-controller. Het ontwerp staat in
[`docs/plans/2026-11-11-helm-chart-fbs-dienst.md`](../docs/plans/2026-11-11-helm-chart-fbs-dienst.md).

| Pad | Inhoud |
|---|---|
| `fbs-dienst/values.yaml` | standaarden voor elke dienst |
| `fbs-dienst/diensten/<dienst>.yaml` | image, poort, uitgaand verkeer en vaste instellingen per dienst |
| `fbs-dienst/ci/` | scenario's die `controleer.sh` doorloopt |
| `fbs-dienst/charts/common/` | de common-chart van mijn-bureau-infra, ongewijzigd (zie `HERKOMST.md`) |
| `policy/` | beleidsregels voor conftest: overgenomen van mijn-bureau-infra, plus eigen regels met tests |
| `controleer.sh` | controle zonder cluster |
| `lokaal-testcluster.sh` | de drie diensten op een k3d-cluster achter Envoy Gateway |
| `fundament-testcluster.sh` | de drie diensten op een sandbox van Fundament, met de echte plug-ins |
| `sandbox-relay.sh` | die opstelling bereikbaar maken vanuit de claude-sandbox |
| `voorbeelden/` | values voor een opzet die niet bij elke installatie hoort, zoals een database uit CloudNativePG |
| `fbs-demo/` | de demo (berichtenbox, bedieningspaneel, simulator, stubs) naast de drie diensten; zie [`fbs-demo/README.md`](fbs-demo/README.md) |
| `demo-op-fundament.sh` | de demo installeren en controleren op een cluster van Fundament; zie [`fbs-demo/README.md`](fbs-demo/README.md) |

## Installeren

Geef per dienst het values-bestand uit `diensten/` mee, een image-tag (`main-<sha7>` of
`pr-<n>-<sha7>`, bij een herdraai of ready-for-review met `-r<n>`/`-k<n>` erachter, zoals de keten
ze publiceert; anders een digest), de plek waar TLS eindigt, en wat per omgeving verschilt:

```bash
helm upgrade --install berichtenmagazijn charts/fbs-dienst --namespace fbs \
  -f charts/fbs-dienst/diensten/berichtenmagazijn.yaml \
  -f mijn-omgeving/berichtenmagazijn.yaml \
  --set dienst.image.tag=main-8e9f467
```

met in `mijn-omgeving/berichtenmagazijn.yaml` bijvoorbeeld:

```yaml
dienst:
  tlsTermination: mesh       # zie hieronder
  env:
    DB_JDBC_URL: jdbc:postgresql://db.example.nl:5432/magazijn?sslmode=require
    DB_USERNAME: magazijn
    DB_SCHEMA: magazijn
    MAGAZIJN_OIN: "00000001003214345000"
    # ...
  extraEnvVarsSecret: berichtenmagazijn-geheimen   # DB_PASSWORD, LDV_POSTGRES_PASSWORD

cluster:
  gateway:
    name: web                # in de eigen namespace, zie "Op Fundament"
    sectionName: https

ingress:
  enabled: true
  allowUnauthenticated: true # de API authenticeert niet; zie hieronder
  hostname: magazijn.organisatie.example.nl
```

Welke instellingen een dienst nodig heeft, staat bovenin zijn bestand onder `diensten/` en in de
operatorhandleiding van die dienst. Waarden in `dienst.env` mogen templates bevatten, zoals
`{{ .Release.Namespace }}`.

**`dienst.tlsTermination` is een bewuste keuze, zonder standaard.** De chart ondersteunt alleen
`mesh`: TLS eindigt vóór de dienst, en het laatste stuk van de Gateway naar de pod loopt als
platte HTTP. Kies dat alleen als het pod-netwerk dat stuk afschermt: over die verbinding gaan het
BSN en de inhoud van berichten. TLS in de dienst zelf (`app`) vraagt een https-poort, probes op
HTTPS en TLS vanaf de Gateway; de render weigert die keuze.

**Geheimen staan nooit in values.**
- Wachtwoorden komen uit een bestaand Secret (`dienst.extraEnvVarsSecret`).
- Het stelselregister leest zijn ondertekensleutel uit het Secret `<fullname>-keystore`, data-key
  `keystore.p12`.

**Wat TLS kan uitzetten, weigert de render.** De namen in `dienst.env` en `dienst.extraEnvVars`
worden getoetst in elke schrijfwijze die Quarkus leest, ook met een profielvoorvoegsel als
`_PROD_`.
- De `FBS_*_UNSAFE_*`-kleppen alleen met `dienst.allowUnsafeFlags=true`.
- Altijd geweigerd, ook met `allowUnsafeFlags`:
  - een ander Quarkus-profiel of config-bestand: `QUARKUS_PROFILE` en alles wat begint met
    `QUARKUS_CONFIG_` of `SMALLRYE_CONFIG_`, zoals de profile-parents en `*_CONFIG_LOCATIONS`;
  - alles wat begint met `GC_`, `JAVA_`, `JDK_`, `_JAVA_` of `JBOSS_`: het image start via
    `run-java.sh`, dat die op de java-opdrachtregel zet of er scripts uit laadt, en daar past ook
    `-Dquarkus.profile` in;
  - een eigen `dienst.command` of `dienst.args`;
  - `HTTP_TLS_TERMINATION` en `QUARKUS_HTTP_PORT`: die zet de chart zelf.

  In het profiel `dev` of `test` vervalt elke TLS-eis, zonder alert-token.
- Deze controles vangen vergissingen, geen opzet. Wat in `extraEnvVarsCM`, `extraEnvVarsSecret`,
  een gemount config-bestand, een sidecar of `extraDeploy` staat, ziet de chart niet: wie de
  values beheert, kan de TLS-eisen altijd omzeilen.

**De API's authenticeren hun aanroepers niet.** Wie de route bereikt, bereikt de API. Een route
vraagt daarom `ingress.allowUnauthenticated=true`; de chart beperkt de toegang zelf niet. Beperk
de toegang dan in de Gateway of in het netwerk ervoor. Het
stelselregister zet de schakelaar zelf, want het stelseldocument is openbaar. Voor uitvraag en
magazijn is hij in de praktijk nodig zodra ze elkaar aanroepen: de uitvraag eist een https-adres
voor een magazijn, en binnen het cluster spreekt de pod alleen HTTP, dus dat verkeer loopt via de
Gateway. Aanroepers binnen het cluster komen binnen met het podlabel
`client.fbs.minbzk.nl/<fullname>: "true"`, één per dienst die ze aanroepen.

**De beheerpoort staat standaard dicht.** Elke dienst heeft een tweede poort (`2<poort>`, bij het magazijn
28090) met de meetgegevens en, bij het magazijn, de API voor het magazijnportaal. Bij het portaal zelf komen er
alleen de meldingen van Alertmanager binnen. Met `beheerpoort.enabled=true`
komt hij op de Service en laat de NetworkPolicy pods in dezelfde namespace binnen met het label
`beheer.fbs.minbzk.nl/<fullname>: "true"`. Hij komt nooit in de route. De dienst vraagt er zelf een token. De render weigert hem zonder NetworkPolicy en
bij een ander `service.type` dan `ClusterIP`.

**Het magazijnportaal** installeer je naast een magazijn, met `diensten/magazijnportaal.yaml` en
[`voorbeelden/magazijnportaal.yaml`](voorbeelden/magazijnportaal.yaml) als begin. De stappen staan in de
[operatorhandleiding](../docs/operator-handleiding.md#het-magazijnportaal-installeren). Het laat gebruikers zelf
inloggen (`ingress.eigenInlog`), en zijn route noemt elk scherm bij naam: een nieuw scherm hoort ook in
`ingress.paths`, en `controleer.sh` faalt zolang het daar ontbreekt.

## Op Fundament

Zo ziet een cluster van het fieldlab eruit (Kubernetes 1.36, Envoy Gateway 1.9 met Gateway API
1.6), en wat dat van de installatie vraagt:

- **Gedeelde organisatie.** Op het fieldlab delen meerdere teams één organisatie en één cluster,
  en iedereen is beheerder van elk project. Elk ander team kan dus elk Secret lezen en elk object
  wijzigen of verwijderen. Daaruit volgt:
  - alleen proefgegevens en demo-persona's, geen echte berichten of BSN's;
  - sleutels en wachtwoorden die alleen voor dat cluster bestaan. Het stelselregister krijgt er
    een eigen ondertekensleutel: met de sleutel van een andere omgeving kan iedereen in de
    organisatie een stelseldocument tekenen dat die omgeving vertrouwt;
  - values en manifests in git, zodat de opstelling na een storing of een vergissing van een
    ander team snel opnieuw te installeren is.
- **Namespace.** Maak project en namespace in de console; de namespace heet dan
  `tnt-<project>--<naam>`. Begin de projectnaam met het prefix van het product, voor dit stelsel
  `fbs-` (bijvoorbeeld `fbs-poc` of `fbs-fe`), zodat andere teams zien van wie een project is.
  Installeer zonder `--create-namespace`: een namespace die je met kubectl of Helm maakt, geeft
  projectleden geen rechten.
- **Team-label.** Zet in de values van de omgeving een label met het team, bijvoorbeeld
  `commonLabels: {team: mijnoverheid-zakelijk}`; dan staat het op elk object van de chart, en
  ziet wie in het cluster kijkt van wie het is (`-l team=mijnoverheid-zakelijk`). Het vult de standaard `app.kubernetes.io/part-of: fbs` aan. De selectors gebruiken alleen naam en
  instance, dus een label erbij of eraf breekt een upgrade niet.
- **Rechten.** Projectbeheerders hebben in hun namespace de ClusterRole `admin`. De chart maakt
  alleen objecten binnen de namespace, en een beleidsregel weigert andere soorten, ook via
  `extraDeploy`. HTTPRoute hoort niet bij de standaardrol `admin` van Kubernetes; het fieldlab
  maakt routes wel met `kubectl apply`, maar dat het met jouw rol mag, controleer je met
  `kubectl auth can-i create httproutes -n <namespace>`. Een projectlid met alleen `admin` krijgt
  daar `no`. Installeer dan met `ingress.enabled=false`, maar mét `cluster.gateway.name` (en
  `cluster.gateway.namespace` als de Gateway elders staat): daarop laat de NetworkPolicy de
  proxy's van de Gateway binnen. Zonder die naam geeft de Gateway een 503; NOTES.txt waarschuwt
  dan. Een beheerder maakt de route met dezelfde values, zodat de render hem eerst toetst:
  `helm template <release> charts/fbs-dienst -f ... --set ingress.enabled=true
  --show-only templates/httproute.yaml | kubectl apply -f -`.
- **Gateway.** Fundament installeert Envoy Gateway (GatewayClass `eg`) maar maakt geen Gateway.
  Maak die zelf in de eigen namespace, bijvoorbeeld `web` met een listener `https` op 443, en zet
  `cluster.gateway.name=web` en `cluster.gateway.sectionName=https`. `cluster.gateway.namespace`
  mag leeg blijven. De proxy's draaien in `envoy-gateway-system`; daar staat de NetworkPolicy al
  op ingesteld. Op een gedeeld cluster:
  - het certificaat via cert-manager met een `Issuer` in de eigen namespace (annotatie
    `cert-manager.io/issuer` op de Gateway), geen `ClusterIssuer`: die geldt voor het hele
    cluster, en elk team kan hem wijzigen of verwijderen;
  - `allowedRoutes` op de listener op de standaard `Same` laten, zodat alleen routes uit de eigen
    namespace aan de Gateway hangen.
- **Hostnaam.** De Gateway krijgt een publiek IPv4-adres, maar Fundament maakt geen DNS. Volgorde:
  maak eerst de Gateway, wacht op het adres (`kubectl get gateway web`), en installeer dan de chart
  met als `ingress.hostname` een eigen A-record of `<ip-met-streepjes>.sslip.io`. Die hostnaam moet
  passen bij de `hostname` van de https-listener. Een route zonder hostnaam weigert de chart: die
  zou al het verkeer op de Gateway vangen.
- **Pod Security.** Op de namespaces van plug-ins dwingt Fundament `restricted` af. De pod van de
  chart haalt dat, en de beleidsregels toetsen het: `allowPrivilegeEscalation: false`, geen
  `hostPort`, alleen de volumesoorten die `restricted` toelaat.
- **Resources.** Een beheerde LimitRange `fundament-defaults` zet alleen standaardwaarden voor
  containers zonder eigen requests en limits. De chart zet ze zelf, dus die botsen niet.
- **Database.** PostgreSQL komt uit CloudNativePG, met een Secret `<cluster>-app`.
  [`voorbeelden/berichtenmagazijn-cnpg.yaml`](voorbeelden/berichtenmagazijn-cnpg.yaml) laat zien
  hoe het magazijn en zijn logboek daaruit verbinden, met `sslmode=verify-full` tegen de CA uit
  `<cluster>-ca`: via het logboek gaan BSN's over die verbinding, en `require` controleert niet
  welke server antwoordt.

## Wat de chart standaard afdwingt

- **Pod en container:**
  - UID 185 en `runAsNonRoot`.
  - Een read-only root-filesystem, met een `emptyDir` op `/tmp`.
  - Geen capabilities, seccomp `RuntimeDefault`, geen service-account-token.
  - Dezelfde regels gelden voor initContainers.
- **Probes en resources:** liveness, readiness en startup op `/q/health/*`; requests en limits op
  cpu, geheugen en ephemeral-storage.
- **Een route die alleen `/api/v1`, `/openapi.json` en `/.well-known` doorlaat**, met padtype
  `PathPrefix` of `Exact`; bij het magazijnportaal ook de schermen, elk bij naam. `/q` (health, Swagger UI) blijft binnen het cluster; een health-antwoord
  noemt bij een storing interne hostnamen.
- **Timeouts in de HTTPRoute.** Envoy breekt een antwoord standaard na 15 seconden af. Uitvraag,
  magazijn en magazijnportaal zetten daarom `ingress.requestTimeout: 5m`, voor een bijlage tot 25 MiB. De SSE-paden van
  de uitvraag krijgen een eigen regel zonder request-timeout. Bij `routingMode=ingress` gelden deze
  instellingen niet: daar regelt de Ingress-controller de timeouts, en de render weigert
  `streamPaths` en `requestTimeout`.
- **Een route alleen aan een benoemde listener** (`cluster.gateway.sectionName`). Zonder hangt een
  HTTPRoute aan elke listener van de Gateway, ook aan een zonder TLS.
- **Een NetworkPolicy, inkomend op de applicatiepoort.** Alleen vanaf de proxy's van de eigen Gateway (in
  `envoy-gateway-system`, instelbaar met `networkPolicy.ingressNSMatchLabels`) en vanaf pods met
  het label `client.fbs.minbzk.nl/<fullname>: "true"`.
- **Een NetworkPolicy, uitgaand.** Alleen:
  - DNS op 53 en 8053; op Gardener luistert CoreDNS op 8053;
  - de poorten in `networkPolicy.allowedEgressPorts`, naar elke bestemming;
  - bij uitvraag, magazijn en magazijnportaal de proxy's van Envoy Gateway op 10443, voor een https-adres van een
    dienst in hetzelfde cluster. Envoy laat een listener op 443 op 10443 luisteren.
- **Een PodDisruptionBudget.**
- **Het stelselregister en het magazijnportaal draaien met precies één replica, en rollen uit met
  `Recreate`.** Twee instanties van het register ondertekenen elk op hun eigen moment, en een afnemer
  weigert dan het oudere document. Het portaal houdt de meldingen en het geheim van het inlogcookie in
  het geheugen.
- **Geen HSTS- of andere security-headers in de route:** die zet de dienst zelf.

Een render met een onmogelijke combinatie faalt met een melding. Voorbeelden:
- geen tag, of een meebewegende tag als `latest` of `main`;
- geen keuze voor TLS, of `app`;
- een route zonder `allowUnauthenticated` (of `eigenInlog`), hostnaam, Gateway of listener, met een ander padtype,
  of met `/q`;
- een lege `networkPolicy.dnsPorts` of `gatewayEgress.ports`: een egress-regel zonder poorten laat
  elke poort toe;
- bij een route een lege labelwaarde in `networkPolicy.ingressNSPodMatchLabels`. Bij
  `routingMode=ingress` geldt dat ook voor de standaard, die naar de Gateway kijkt: zet daar de
  labels van de controller-pods, of null;
- een Ingress zonder TLS;
- een onveilige klep zonder `allowUnsafeFlags`, of een ander Quarkus-profiel, of een eigen
  `command`;
- het stelselregister of het magazijnportaal met een ander aantal replica's dan één, of met een HPA;
- `eigenInlog` bij een andere dienst dan het magazijnportaal;
- de beheerpoort zonder NetworkPolicy, of met een ander `service.type` dan `ClusterIP`.

## Controleren zonder cluster

```bash
charts/controleer.sh
```

Per dienst en scenario draait het script:
- `helm lint --strict`;
- `helm template`, met de uitvoer door `kubeconform` (Kubernetes plus de Gateway-API-schema's,
  beide gepind) en door de beleidsregels in `policy/`.

Daarnaast draaien `conftest verify` voor de eigen regels, de bijzondere values en de renders die
moeten falen. Het script vereist `helm`, `conftest` en `kubeconform`; de versies die de CI
gebruikt staan in `.github/workflows/ci-scripts.yml`. De CI draait het script op elke PR.

## Proef op een lokaal cluster

```bash
TAG=main-<sha7> charts/lokaal-testcluster.sh
charts/lokaal-testcluster.sh opruimen
```

Het script:
- zet een k3d-cluster op met Envoy Gateway, met PostgreSQL en Redis Stack als
  proefvoorzieningen;
- installeert de drie diensten;
- controleert per dienst dat de rollout slaagt, dat `/openapi.json` via de Gateway bereikbaar is
  en dat `/q` dat niet is.

Elke aanroep noemt de context van het proefcluster, en het script wisselt de huidige context niet.
Het vereist `k3d`, `kubectl`, `helm`, `openssl` en `curl`, en een host met Docker of podman: in een
container zonder `/dev/fuse` en `/lib/modules` start k3d niet.

## Proef op een Fundament-sandbox

Dichter bij het fieldlab dan de k3d-proef: het lokale platform van Fundament met zijn
plugin-sandbox als cluster, op Kubernetes 1.36. Envoy Gateway, cert-manager en CloudNativePG komen
via de echte plugin-controller, zoals op het fieldlab. Het ontwerp staat in
[`docs/plans/2026-11-11-lokaal-fundament-testcluster.md`](../docs/plans/2026-11-11-lokaal-fundament-testcluster.md).

```bash
TAG=main-<sha7> charts/fundament-testcluster.sh op       # opzetten, installeren, controleren
TAG=main-<sha7> charts/fundament-testcluster.sh op --rol projectlid
TAG=main-<sha7> charts/fundament-testcluster.sh demo      # daarna: de hele demo (fbs-demo)
charts/fundament-testcluster.sh plugin <repo> <commit> <config>   # een eigen plug-in erbij
charts/fundament-testcluster.sh controleer                # alleen controleren
charts/fundament-testcluster.sh af                        # sandbox weg; het platform blijft
charts/fundament-testcluster.sh af --met-platform         # ook het platform
```

`op` doet:
- **Fundament** op een vaste commit (`FUNDAMENT_REF`, een volledige SHA) in een eigen worktree
  van een clone (`FUNDAMENT_REPO`, standaard `~/dev/fundament`), met de tools uit hun
  `mise.toml`. Het voert hun code en recipes uit, met de rechten van Docker;
- **het platform** (`k3d-fundament`), alleen uitgerold als Kubernetes meldt dat het er niet is:
  elke uitrol wist zijn databases. Antwoordt de API niet, dan stopt het script. De eerste keer
  bouwt dit alle images van Fundament. Daarna wacht het tot de authz-worker gereed is en
  organization-api 15 s lang verzoeken afhandelt: na een hervatting weigert zijn circuit breaker ze
  een poos, tot de authz-outbox is bijgewerkt;
- **een API-key** voor `functl`, met het lokale seed-account, zoals hun e2e-suite. Alleen als
  `functl auth status` geen geldige sessie meldt: geen key opgeslagen (zoals na `af`), of een
  verlopen of geweigerde key. Met `FUNCTL_API_KEY` logt het script meteen daarmee in. Kan functl de
  sessie niet controleren, bijvoorbeeld omdat het platform niet antwoordt, dan stopt het script.
  Zonder sessie vraagt functl het platform niets; antwoordt het dan niet, dan meldt het maken van de
  key de fout;
- **de sandbox** (`k3d-fundament-plugin`) op k3s 1.36, met https op `127.0.0.1:$HTTPS_POORT`, en
  de relays van de sandbox naar het platform (Fundaments `just plugins sandbox-catalog`);
- **de plug-ins**: publiceren, goedkeuren en installeren;
- **in `tnt-fbs--fbs`**: Gateway `web` met een https-listener en een certificaat van cert-manager
  uit een lokale CA, twee databases uit CloudNativePG (PostgreSQL 18, TLS) en Redis Stack;
- **de diensten** in twee rollen, elk gevolgd door de controle:
  - als **organisatiebeheerder** (cluster-admin), met route;
  - als **projectlid** (alleen de rol `admin` in de namespace). Die mag geen HTTPRoute maken, dus
    installeert het script zonder route en maakt de beheerder de route apart. Zet ook dan
    `cluster.gateway.name`: zonder laat de NetworkPolicy de proxy's van de Gateway niet binnen.

De controle eist per dienst:
- een rollout waarin alle pods gereed zijn, standaard twee (`REPLICAS`), voor het stelselregister één;
- binnen het cluster `/q/health/ready` 200 vanaf een pod mét het clientlabel, en geen verbinding
  vanaf een pod zonder. Beide probes herhalen ruim een halve minuut, want de policy-controller
  kent een nieuwe pod pas na een vertraging. De weigering telt alleen als curl de verbinding
  geweigerd kreeg (exitcode 7, zonder TCP-verbinding) en alle pods de hele probe gereed bleven:
  een Service zonder gereede pods weigert op dezelfde manier. Een timeout, een probe-pod die niet start,
  of een naam die niet gevonden wordt, is een fout. Een netwerklaag die verkeer stil laat vallen in
  plaats van te weigeren, geeft dus ook een fout;
- via de Gateway, over https met het certificaat getoetst, `/openapi.json` 200 en `/q` 404.

Waarin het afwijkt van het fieldlab:
- opslag via local-path in plaats van Ceph;
- een lokale CA in plaats van Let's Encrypt. Let's Encrypt met HTTP-01 vraagt op het fieldlab ook
  een `http`-listener op 80 voor de challenge; houd de route dan met `sectionName=https` aan de
  https-listener;
- PostgreSQL 18 via een eigen `Cluster`-manifest. De console van de plug-in biedt 16 en 17;
- de NetworkPolicy wordt hier afgedwongen door k3s, op het fieldlab door een andere netwerklaag.
  Toets de weigering daar opnieuw;
- de namespace draagt Pod Security `restricted`, zoals een namespace van een plug-in, en mist
  de beheerlabels van Fundament: de cluster-worker van het lokale platform ziet de sandbox, en
  verwijdert een namespace met die labels die hij niet kent.

`demo` zet na `op` de hele demo neer met `demo-op-fundament.sh`, in dezelfde namespace, zoals op
het fieldlab. De ene magazijn-release van `op` maakt plaats voor magazijn A en B. Een `controleer`
of `op` daarna kent die demo niet: `controleer` zoekt de verwijderde release, en `op` zet de uitvraag
terug op zijn eigen values. Draai na een `op` dus opnieuw `demo`.

Wat de sandbox anders vraagt:
- **De hostnamen.** `*.fbs.localhost` wijst binnen het cluster nergens heen. Een regel in CoreDNS
  (`coredns-custom` in `kube-system`) stuurt die namen naar de proxy's van de Gateway. Op het fieldlab
  doet sslip.io dat via het publieke adres.
- **Het certificaat.** De lokale CA tekent het, en die vertrouwt de JVM niet.
  - Uitvraag en magazijnen krijgen `cacerts` plus de lokale CA als `jssecacerts`. Bestaat dat
    bestand, dan gebruikt de JVM het in plaats van `cacerts`, voor elke client. Het wordt gemaakt
    met de `keytool` van het image, zonder versleuteling: de JVM opent het zonder wachtwoord en
    slaat versleutelde certificaten dan stil over. `demo` leest het daarom ook zonder wachtwoord na.
  - De trust-store van het TLS-register van Quarkus helpt hier niet: de REST-clients gebruiken
    alleen een benoemde configuratie, en anders die van de JVM.
- **Aanmelding en notificatie.** Die stuurt het magazijn niet naar een privé-adres
  (SSRF-blocklist), en in de sandbox resolveert de Gateway naar een privé-adres. Toets aanmelding en
  notificatie dus op het fieldlab: daar is het adres publiek. Berichten ophalen hangt daar niet van
  af.

Wat hier kan omdat de routes alleen op loopback staan, maar op het fieldlab een keuze vraagt:
- **`ingress.allowUnauthenticated=true`.** Op het fieldlab krijgt de Gateway een publiek adres.
  Beperk de toegang in de Gateway, of zet er bewust alleen proefgegevens achter;
- **`dienst.tlsTermination=mesh`.** Ga na of het pod-netwerk van het fieldlab het verkeer tussen
  Gateway en pod versleutelt voordat er echte berichten overheen gaan;
- **Redis zonder TLS**, met de klep `FBS_REDIS_UNSAFE_ALLOW_PLAINTEXT`. Er is geen Redis-plug-in.
  Op het fieldlab hoort het `rediss://` met wachtwoord te zijn, of de klep bewust, met het alert
  `REDIS_UNPROTECTED`.

Wat er op de machine openstaat:
- **op loopback:** de https-poort, de console (8443), de registries (5111, 5112), de database
  van het platform (54328) en de Kubernetes-API's van beide clusters;
- **zonder hostpoort:** de relays naar de catalogus en de inlog van het platform. Ze hangen aan
  beide Docker-netwerken; alleen containers op die netwerken kunnen erbij.

Publiceert een container van de opstelling een poort op alle adressen, ook als hij gestopt is,
dan weigert `op`. Dat gebeurt vóórdat het iets aanmaakt of start, en nog een keer na het opzetten
van platform en sandbox. Zo valt een platform op dat met een oudere versie van Fundament is
gemaakt, toen die zijn poorten nog op alle adressen zette. Een weigering na het opzetten laat staan
wat er al draait. Ruim het dan meteen op met `af --met-platform`.

**Na een proef is wat er met de opstelling gebeurt jouw keuze**; `op` sluit af met de opties.
Laten staan scheelt een volgende keer de opbouw, maar de twee clusters kosten ook zonder verkeer
stroom: op een laptop op batterij gemeten ruim 6 W, bijna een derde van het verbruik bij stilstand.
Werk je op batterij, of heb je de opstelling voorlopig niet nodig, pauzeer hem dan in de worktree
van Fundament (de melding noemt het pad):

```bash
cd "${XDG_CACHE_HOME:-$HOME/.cache}/fbs-fundament-testcluster/fundament-b363604d"   # worktree van Fundament
mise exec -- k3d cluster stop fundament-plugin fundament     # pauzeren; blijft ook na een herstart uit
mise exec -- k3d cluster start fundament fundament-plugin    # hervatten, vóór een volgende op of controleer
cd -
```

Niet met `docker stop` en `docker start`, om de reden hieronder. Opruimen gaat met
`af --met-platform`; een kale `af` laat het platform draaien.

**Na een herstart van de machine of een wissel van netwerk** kan de sandbox-node ghcr.io niet
opzoeken, en blijven pods die starten in ImagePullBackOff hangen. Docker legt de DNS-server vast
bij het starten van een container: na een wissel van netwerk, zoals op het fieldlab, vraagt de node
het nog aan de server van het vorige netwerk. Na een herstart van de machine start Docker draaiende
containers zelf weer (restart-policy `unless-stopped`); ook dan kan de node ghcr.io niet opzoeken
(waarom precies, is niet vastgesteld).
Herstart in beide gevallen de clusters via k3d, en draai daarna `op`: dat koppelt ook de relays
opnieuw, die na een herstart van Docker een ander adres kunnen hebben.

```bash
cd "${XDG_CACHE_HOME:-$HOME/.cache}/fbs-fundament-testcluster/fundament-b363604d"   # worktree van Fundament
mise exec -- k3d cluster stop fundament-plugin fundament
mise exec -- k3d cluster start fundament fundament-plugin
cd -
```

Niet met `docker restart`, maar via k3d, zoals Fundaments eigen `cluster-start`: k3d zet bij het
starten ook de adressen van het netwerk opnieuw in CoreDNS. `op` en `controleer` toetsen of de
sandbox-node ghcr.io kan opzoeken, en noemen deze herstart als dat niet lukt. Een gepauzeerde
opstelling blijft na een herstart van de machine uit.

**Vóór je de laptop op een gedeeld netwerk zet**, zoals op het fieldlab: alles staat op
loopback, maar de opstelling draagt een openbaar seed-wachtwoord en registries zonder
authenticatie. Ruim hem op met `charts/fundament-testcluster.sh af --met-platform`, of pauzeer
hem zoals hierboven.

Het lokale platform installeert bij het aanmaken de mkcert-CA in de trust-stores van de machine
en van de browsers (`mkcert -install`, met `certutil`). De private sleutel van die CA staat
daarna ook in een Secret in het platformcluster. Wie die sleutel heeft, kan elke https-verbinding
van deze machine onderscheppen. De pin op `FUNDAMENT_REF` dekt alleen de broncode van Fundament:
hun builds halen base-images en Helm-charts op tag op.

**Een opstelling op de vorige pin** (Fundament `e18ad710`) ruim je op en zet je opnieuw op: `op`
rolt een bestaand platform niet opnieuw uit, dus dat zou op de code van de vorige pin blijven
draaien. Het makkelijkst gaat het met het script van vóór de ophoging, nog vóór je de branch
bijwerkt: `af --met-platform` haalt dan ook de oude worktree weg. Heb je al bijgewerkt, ruim dan op
met het nieuwe script en verwijder de oude worktree zelf. Het nieuwe script heeft de nieuwe commit
in de clone van Fundament nodig, ook voor `af`:

```bash
git -C "${FUNDAMENT_REPO:-$HOME/dev/fundament}" fetch
charts/fundament-testcluster.sh af --met-platform
# Alleen na het nieuwe script:
git -C "${FUNDAMENT_REPO:-$HOME/dev/fundament}" worktree remove --force \
  "${XDG_CACHE_HOME:-$HOME/.cache}/fbs-fundament-testcluster/fundament-e18ad710"
```

Kom je nog van `b9c12531`, die de contexten in `~/.kube/config` schreef, haal dan na
`af --met-platform` deze resten weg, in plaats van de worktree van `e18ad710`:

```bash
for c in k3d-fundament k3d-fundament-plugin; do
  kubectl config delete-context $c; kubectl config delete-cluster $c; kubectl config delete-user admin@$c
done
git -C "${FUNDAMENT_REPO:-$HOME/dev/fundament}" worktree remove --force \
  "${XDG_CACHE_HOME:-$HOME/.cache}/fbs-fundament-testcluster/fundament-b9c12531"
```

Zet de opstelling daarna opnieuw op met `TAG=main-<sha7> charts/fundament-testcluster.sh op`; de
eerste keer bouwt dat weer alle images van Fundament.

Het vereist Docker met minstens 16 GiB, `mise`, `git`, `kubectl`, `helm` (3 of 4), `jq`, `curl` (7.76 of nieuwer), `ss` (op
macOS `lsof`), `openssl` en `mkcert` met een geïnstalleerde CA. `demo` vraagt daarnaast bash 4.4 of nieuwer en
weigert vooraf als die ontbreekt. De bash van macOS is 3.2; installeer dan eerst een nieuwere met `brew install bash`.
Instelbaar:
- `HTTPS_POORT` (standaard 9443);
- `REPLICAS` (standaard 2): pods per dienst. Twee toetst ook wat één pod verbergt: een tweede pod
  die niet start, en twee pods die tegelijk migreren. Het stelselregister blijft op één: zijn
  chart-values zetten `singleReplica`. Spreiding over nodes en de PodDisruptionBudget toetst de
  proef niet; de sandbox heeft één node;
- `FUNDAMENT_K3D_SUBNET` (standaard `172.29.0.0/16`), dezelfde variabele als in Fundaments eigen
  recipes: Fundament neemt anders 172.19, dat op een machine met meer compose-projecten vaak
  bezet is;
- `FUNCTL_API_KEY`: een eigen key in plaats van een gemaakte. Zet hem met `read -rs
  FUNCTL_API_KEY && export FUNCTL_API_KEY`, niet inline: dan belandt hij niet in de
  shellgeschiedenis.

Ook dit script noemt bij elke aanroep de context, en daarbij de kubeconfig in de worktree van
Fundament (`.dev/kubeconfig`): daar zetten hun recipes de contexten van beide clusters, en
`~/.kube/config` en je huidige context blijven onaangeroerd. Het zet daarom `FUNDAMENT_TEST_ENV`
uit en weigert in hun test-VM: daar schrijven hun recipes wel in `~/.kube/config`. Een kale
`kubectl` of `helm` in het script breekt het af.

### Een eigen plug-in

`plugin` bouwt een plug-in uit een eigen repo, zoals
[fundament-fbs-magazijn](https://code.digitaledienst.overheid.nl/moza/fundament-fbs-magazijn), en
installeert hem op de sandbox zoals een organisatie dat op het fieldlab doet:

```bash
charts/fundament-testcluster.sh plugin ~/dev/moza/fundament-fbs-magazijn <commit> magazijn-c.env
```

- **Uit een vaste commit** (`git archive`), niet uit de werkmap. De versie wordt
  `<metadata.version>-<sha7>`: versies zijn create-only, zo krijgt elke commit de zijne, en een
  tweede run van dezelfde commit vindt hem in de catalogus terug.
- **Image en publicatie** zoals de first-party plug-ins: `linux/amd64` zonder attestaties naar
  `localhost:5112`, gepubliceerd als organisatie `system`, ingediend en goedgekeurd.
- **Configuratie** uit een bestand met regels `SLEUTEL=waarde` (zonder `FUNP_`), als `spec.config`
  van de `PluginInstallation`. Een regel in een andere vorm of een dubbele sleutel is een fout.
- **Wat op het fieldlab een beheerder regelt:** een Role op HTTPRoutes voor ServiceAccount `plugin`
  in `plugin-system--<naam>`, Gateway `web` die routes uit die namespace toelaat (alleen bij
  `GATEWAY_NAAM=web` en `GATEWAY_NAMESPACE=tnt-fbs--fbs`), en met `TRUSTSTORE_SECRET` een kopie
  van die Secret uit `tnt-fbs--fbs` (sleutel `jssecacerts`; `gateway-ca` maakt `demo`). Een nieuwe
  versie is verwijderen en opnieuw installeren (`definitionRef` is onveranderlijk): de namespace
  komt opnieuw, zonder de database en het magazijn van de vorige versie. Het script wacht tot de
  oude weg is en zet alles in de nieuwe.
- `op` zet de Gateway terug op alleen `tnt-fbs--fbs`: draai `plugin` daarna opnieuw.

Binnen het cluster wijzen `*.fbs.localhost` na `demo` via CoreDNS naar de Gateway, op 443. Een
plug-in kan dus `https://aanmelding.fbs.localhost/api/v1/aanmeldingen` gebruiken, zoals magazijn A
en B.

**Via de console** gaat het installeren ook, zoals een organisatie dat op het fieldlab doet; het
script publiceert dan alleen (de versie staat daarna goedgekeurd in de catalogus):

1. Lokaal is er geen Gardener: `cluster-worker` zet het seed-cluster `acme-cluster` op `lost`, en de
   console installeert alleen op een cluster dat draait. Fundaments `just plugin-sandbox-kubeconfig`
   zet het op `ready`; alleen dat deel:
   ```bash
   kubectl --kubeconfig "$KC" --context k3d-fundament -n fundament exec db-1 -c postgres -- \
     psql -U postgres -d fundament -qtAc "UPDATE tenant.clusters SET shoot_status = 'ready', shoot_status_updated = now() WHERE deleted IS NULL"
   ```
   De volgende controle van `cluster-worker` (binnen 30 minuten) zet het terug; een geïnstalleerde
   plug-in draait gewoon door.
2. Log in op https://console.fundament.localhost:8443 als `alice@acme-corp.com` (wachtwoord
   `password`, een openbaar seed-account), en installeer de plug-in op `acme-cluster`. Elk
   cluster-id gaat lokaal naar de sandbox, dus de installatie komt daar.
3. Daarna als beheerder van het cluster, in `plugin-system--<naam>`, wat `plugin` anders zelf doet:
   de Role `httproutes` voor ServiceAccount `plugin`, de uitzondering in `allowedRoutes` van Gateway
   `web`, en met `TRUSTSTORE_SECRET` een kopie van `gateway-ca`. Die laatste is alleen lokaal nodig:
   de diensten van de demo hebben een certificaat van de lokale CA. Op het fieldlab blijft
   `TRUSTSTORE_SECRET` leeg. Zolang de kopie ontbreekt, start het magazijn niet
   (`secret "gateway-ca" not found`); daarna vanzelf.

### Vanuit de claude-sandbox

De opstelling luistert alleen op `127.0.0.1` van de host, en de claude-sandbox (een container)
bereikt dat niet. `sandbox-relay.sh` zet er een relay tussen: een socat-container op het netwerk
van de sandbox en op `k3d-fundament-plugin`, die alleen de Gateway van FBS doorzet, op dezelfde
poort als op de host (9443). De hostnamen van die Gateway wijzen in de sandbox naar de relay.

```bash
charts/sandbox-relay.sh op        # starten; opnieuw na nieuwe HTTPRoutes
charts/sandbox-relay.sh status
charts/sandbox-relay.sh af        # ook na fundament-testcluster.sh af --met-platform
```

- **Niet het platform, niet de API-server.** Anders dan op het fieldlab geeft een projectrol hier
  geen grens: de lokale kube-api-proxy van Fundament draait in mock-modus en stuurt verzoeken van
  gebruikers met de admin-gegevens van de sandbox-cluster door. Met het seed-account (openbaar
  wachtwoord) is dan iedereen die authn bereikt cluster-admin, en de nodes van k3d zijn privileged
  containers op de Docker van de host: root op de machine. `functl` en `kubectl` blijven daarom
  op de host.
- **Niet de sandbox op een k3d-netwerk.** Daar staan ook `registry.localhost` en
  `plugin-registry.localhost`, die zonder authenticatie images aannemen die het platform draait.
- **curl** wijst `*.localhost` altijd naar `127.0.0.1`, zonder DNS. Geef in de sandbox
  `--resolve <host>:9443:<ip van de relay>` mee; `getent hosts demo.fbs.localhost` geeft dat ip.
- De sandbox moet de lokale CA van de Gateway vertrouwen (Secret `web-tls`, `ca.crt`): alleen het
  certificaat. De sleutel staat in Secret `lokale-ca` in `tnt-fbs--fbs`; vertrouw die CA daarom
  niet op de host zelf.
