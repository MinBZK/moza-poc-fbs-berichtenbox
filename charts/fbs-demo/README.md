# De demo op Fundament

`fbs-demo` installeert de demo van het Federatief Berichtenstelsel op een cluster met Gateway API,
zoals Fundament: de Berichtenbox van het MOZa-portaal, het bedieningspaneel, de demo-identiteiten,
de magazijn-simulator, de stubs, Toxiproxy en Redis. Samen met vier releases van
[`fbs-dienst`](../README.md) (uitvraag, magazijn A en B, stelselregister) is dat dezelfde demo als
op de testomgeving. **Alleen voor demo's, met demo-gegevens. Het draait nooit in productie.**

Het ontwerp met de afwegingen staat in
[`docs/plans/2026-11-20-demo-op-fundament.md`](../../docs/plans/2026-11-20-demo-op-fundament.md).

| Pad | Inhoud |
|---|---|
| `values.yaml` | wat per omgeving verschilt: basisdomein, Gateway, image-tag, geheimen, database |
| `templates/_componenten.tpl` | de onderdelen en hun bedrading op één plek: images, poorten, env, wie wie aanroept |
| `stelsel/` | de values waarmee de vier releases van `fbs-dienst` in de demo passen |
| `ci/` | het scenario dat `charts/controleer.sh` doorloopt |

## Wat er draait

De browser kent één adres, `demo.<basisdomein>`. Daarachter zet een nginx (de demo-proxy) alles
onder één origin, zoals lokaal in `compose.yaml`:

| Pad op `demo.<basisdomein>` | Naar | Wachtwoord |
|---|---|---|
| `/berichtenbox` en de rest van `/` | het portaal (Next.js) met de Berichtenbox | nee |
| `/api/keten/` | het portaal, dat de keten server-side aanroept; ophalen en volgen als SSE-stream | nee |
| `/bediening/` | het bedieningspaneel | ja |
| `/api/demo/personas` | de demo-identiteiten, als leeslijst | nee |
| de rest van `/api/demo/` | het gereedschap van het paneel: storingen, vullen, legen | ja |

De demo-proxy heeft geen route naar de uitvraag. Het portaal spreekt haar binnen het cluster aan
(`KETEN_BACKEND_URL`), net als de personadienst (`KETEN_PERSONAS_URL`), en zet zelf `X-Ontvanger`
uit het persona-cookie. Het stuurt daarbij geen `Origin`, dus de uitvraag heeft geen CORS nodig.
Next.js toetst bij een Server Action de `Origin` van de browser aan `X-Forwarded-Host`; de
demo-proxy zet die header daarom op `/` en `/api/keten/`.

De andere routes zijn er omdat de diensten elkaar over https aanroepen. Buiten het profiel `dev`
eisen ze dat. Het magazijn eist daarnaast een publiek adres:

| Hostnaam | Naar | Voor |
|---|---|---|
| `berichtenmagazijn-a.<basisdomein>`, `berichtenmagazijn-b.<basisdomein>` | magazijn A (RVO) en B (Belastingdienst), alleen `/api/v1/berichten` en `/openapi.json` | de uitvraag |
| `simulator.<basisdomein>` | de 98 gesimuleerde magazijnen, alleen `/magazijn/` en alleen lezen, status wijzigen en verwijderen | de uitvraag |
| `profiel.<basisdomein>` | de profiel-stub | de magazijnen |
| `toxiproxy-profiel.<basisdomein>` | de profiel-stub, via Toxiproxy | de uitvraag |
| `notificatie.<basisdomein>` | de notificatie-stub, via Toxiproxy | de magazijnen |
| `aanmelding.<basisdomein>` | de uitvraag (`/api/v1/aanmeldingen`), via Toxiproxy | de magazijnen |
| `stelselregister.<basisdomein>` | het stelseldocument | afnemers |

Wat via Toxiproxy loopt, zet een storingsknop van het paneel uit. Dat is hetzelfde verkeer als
lokaal en op ZAD:
- het profiel voor de uitvraag, maar niet voor de magazijnen: anders weigert een magazijn tijdens
  "profiel uit" ook elke aanlevering;
- notificatie en aanmelding;
- Redis voor de uitvraag. Het paneel spreekt Redis rechtstreeks aan, zodat het de sessiecache ook
  tijdens een Redis-storing kan wissen.

## Wat het cluster vooraf nodig heeft

De chart maakt geen geheimen, databases of Gateway. Maak ze vooraf, in deze volgorde. Op het
fieldlab is iedereen in de organisatie beheerder van elk project. Gebruik dus alleen geheimen die
voor dit cluster bestaan, en zet er alleen demo-gegevens achter.

1. **Namespace.** Maak project en namespace in de console van Fundament (prefix `fbs-`). De
   namespace heet `tnt-<project>--<naam>`. Zie ook "Op Fundament" in [`../README.md`](../README.md).

2. **Gateway, adres en certificaat.** Eén Gateway (`web`) met een https-listener `https` op 443,
   hostnaam `*.<basisdomein>`.
   - Wacht op het publieke adres (`kubectl get gateway web`) en kies dan het basisdomein,
     bijvoorbeeld `fbs.1-2-3-4.sslip.io` voor adres 1.2.3.4.
   - Het certificaat noemt alle negen hostnamen. Let's Encrypt geeft met HTTP-01 geen wildcard.
     Maak daarom een `Certificate` met de namen expliciet.
   - Zet geen `cert-manager.io/issuer` op de Gateway: die annotatie vraagt een certificaat voor de
     wildcard aan.
   - HTTP-01 heeft ook een `http`-listener op 80 nodig. De routes hangen alleen aan `https`, en de
     demo-proxy zet HSTS.

   ```yaml
   apiVersion: cert-manager.io/v1
   kind: Certificate
   metadata:
     name: web-tls
   spec:
     secretName: web-tls
     issuerRef: {name: letsencrypt, kind: Issuer}   # een Issuer in de eigen namespace
     dnsNames:
       - demo.<basisdomein>
       - simulator.<basisdomein>
       - profiel.<basisdomein>
       - toxiproxy-profiel.<basisdomein>
       - notificatie.<basisdomein>
       - aanmelding.<basisdomein>
       - berichtenmagazijn-a.<basisdomein>
       - berichtenmagazijn-b.<basisdomein>
       - stelselregister.<basisdomein>
   ```

3. **Databases** uit CloudNativePG:
   - `db` voor beide magazijnen en de simulator, elk in een eigen schema;
   - `ldv-uitvraag` voor het logboek van de uitvraag.

   `db` krijgt meer verbindingen dan de standaard 100. Opgeteld komen er 134 bij elkaar:
   - magazijn A en B, elk met een pool van 20 voor de berichten en 20 voor het logboek;
   - de simulator met 50 (minder laat een ophaalronde langs honderd magazijnen omvallen);
   - het paneel met 4.

   ```yaml
   apiVersion: postgresql.cnpg.io/v1
   kind: Cluster
   metadata:
     name: db
   spec:
     instances: 1
     imageCatalogRef: {apiGroup: postgresql.cnpg.io, kind: ClusterImageCatalog, name: fundament-postgresql, major: 18}
     postgresql:
       parameters:
         max_connections: "200"
     storage: {size: 2Gi}
   ```

   `ldv-uitvraag` op dezelfde manier, zonder de parameters. CloudNativePG maakt per Cluster de
   Secrets `<cluster>-app` en `<cluster>-ca`. De chart en de values onder `stelsel/` lezen die.

4. **Geheimen.** Zet ze in bestanden en niet op de opdrachtregel: een opdrachtregel is via `ps`
   zichtbaar voor andere gebruikers. Werk in een tijdelijke map, zodat er niets in de repository
   achterblijft. Het wachtwoord van het paneel staat daarna alleen nog in je wachtwoordkluis.

   ```bash
   D=$(mktemp -d) && umask 077
   # Zonder regelovergang: die kwam anders wel in de env van de uitvraag, maar niet in het
   # wachtwoord van Redis, en dan weigert Redis.
   openssl rand -hex 32 | tr -d '\n' >"$D/redis-wachtwoord"
   openssl rand -hex 32 | tr -d '\n' >"$D/beheer-token"
   kubectl -n $NS create secret generic fbs-demo-geheimen \
     --from-file=REDIS_PASSWORD="$D/redis-wachtwoord" --from-file=BEHEER_TOKEN="$D/beheer-token"

   # next-auth ondertekent er de cookies van het portaal mee. Eén keer aanmaken: een nieuw geheim
   # logt iedereen met een open Berichtenbox uit.
   openssl rand -base64 32 | tr -d '\n' >"$D/auth-geheim"
   kubectl -n $NS create secret generic fbs-demo-portaal --from-file=AUTH_SECRET="$D/auth-geheim"

   # Het bedieningspaneel staat op een publiek adres: een lang, willekeurig wachtwoord.
   openssl rand -base64 24 | tr -d '\n' >"$D/paneel-wachtwoord"
   printf 'demo:%s\n' "$(openssl passwd -6 -stdin <"$D/paneel-wachtwoord")" >"$D/htpasswd"
   kubectl -n $NS create secret generic fbs-demo-bediening --from-file=htpasswd="$D/htpasswd"
   cat "$D/paneel-wachtwoord"   # in de wachtwoordkluis van het team

   # Een eigen ondertekensleutel voor het stelselregister, alleen voor dit cluster.
   cp demo/environment/stelselregister/pki/maak-keten.sh "$D/"
   (cd "$D" && STELSELDOCUMENT_OMGEVING=demo ./maak-keten.sh)
   kubectl -n $NS create secret generic stelselregister-keystore --from-file=keystore.p12="$D/out/keystore.p12"
   kubectl -n $NS create secret generic stelselregister-geheimen \
     --from-file=STELSELDOCUMENT_KEYSTORE_WACHTWOORD="$D/out/wachtwoord"

   rm -r "$D"
   ```

## Installeren met het script

`charts/demo-op-fundament.sh` doet stap 3 en 4 hierboven en de installatie hieronder in één keer, en
controleert daarna de demo. Het certificaat uit stap 2 maakt het alleen als `ISSUER` gezet is. De
namespace en de Gateway met zijn https-listener maak je altijd zelf (stap 1 en 2).

```bash
KUBE_CONTEXT=<context van het fieldlab> NS=tnt-fbs--demo TAG=main-<sha7> charts/demo-op-fundament.sh op
KUBE_CONTEXT=<context van het fieldlab> NS=tnt-fbs--demo charts/demo-op-fundament.sh controleer
```

Zonder `KUBE_CONTEXT` neemt het script de huidige context van kubectl, noemt die, en gaat zonder
bevestiging door. Het zet de context bij de start vast: een wissel in een andere terminal
halverwege stuurt niets naar een ander cluster.

Het script vraagt bash 4.4 of nieuwer en weigert vooraf als die ontbreekt. De bash van macOS is
3.2; installeer dan eerst een nieuwere met `brew install bash`. Ook
`.github/scripts/portaal-image.sh` in de handmatige installatie hieronder struikelt over 3.2.

`op` doet:
- **de tag:** of alle acht images op `TAG` bestaan, met `docker manifest inspect` (Docker of
  podman, met toegang tot ghcr.io);
- **het basisdomein:** `fbs.<adres-met-streepjes>.sslip.io` uit het adres van de Gateway, of
  `BASISDOMEIN`;
- **het certificaat** met de negen namen, als `ISSUER` gezet is;
- **de databases** `db` en `ldv-uitvraag`. Een Cluster dat er al is, laat het staan. Van `db` zet
  alleen een lager aantal verbindingen op 200, en wacht tot PostgreSQL die waarde gebruikt;
- **de geheimen**, alleen als ze er nog niet zijn. Het wachtwoord van het paneel staat in het Secret
  `fbs-demo-bediening` (key `wachtwoord`);
- **het register en de set van de simulator** in een tijdelijke map, zodat `demo/generated/` van een
  lokale demo blijft staan;
- **de vijf releases**, met `--wait`, en een herstart van uitvraag en stelselregister voor een
  nieuw register.

`controleer` eist:
- **elke Deployment** van de demo aanwezig en gereed, bij naam;
- **via de Gateway:**
  - de Berichtenbox (zonder persona een 307 naar de persona-keuze), personalijst,
    OpenAPI-documenten en het stelseldocument bereikbaar;
  - paneel en gereedschap met wachtwoord, en het paneel mét het wachtwoord uit het Secret. Een
    Secret dat je met de hand maakte (stap 4) heeft dat wachtwoord niet; `controleer` meldt dat als
    fout;
  - een verzoek van een andere site of origin geweigerd;
  - de simulator bereikbaar;
  - aanleveren, de aanmeld-webhook, `/q` en het beheer van de simulator niet van buiten;
- **de keten, via het portaal zoals de Berichtenbox hem gebruikt:**
  - een sessie voor Garage Van Dijk B.V. (persona `KETEN_PERSONA`, standaard `proeftuin-garage`),
    met het sessie-cookie dat het portaal zet;
  - ophaalrondes tot magazijn A én B tijdens de ronde melden dat ze klaar zijn en berichten
    leverden;
  - het paneel vult de magazijnen kort na het starten, dus de controle probeert het tot vijf
    minuten (`KETEN_SECONDEN`);
  - daarna beëindigt hij de sessie: de uitvraag staat er vijf per persona toe. Lukt dat niet, dan
    is dat een fout;
  - een ongeldige sessie (401) of een weigering (403) stopt meteen; een lopende ronde (409) wacht.

## Een magazijn aanmelden

Een organisatie die op het fieldlab een eigen magazijn neerzet (de plug-in berichtenmagazijn), staat
daarmee nog niet in het stelsel. Het magazijnregister is configuratie van de uitvraag en het
stelselregister, en een ontvanger krijgt alleen berichten van een afzender waarvoor hij een opt-in
heeft. `aanmelden` regelt beide voor de demo:

```bash
# De twee regels van de plug-in, uit zijn ConfigMap (of uit zijn statusbericht, in een bestand)
kubectl --context <cluster van de organisatie> -n <namespace van de plug-in> \
  get configmap berichtenmagazijn-magazijnregister -o jsonpath='{.data.magazijnregister\.properties}' >magazijn.properties

KUBE_CONTEXT=<context van de demo> NS=tnt-fbs--demo \
  charts/demo-op-fundament.sh aanmelden magazijn.properties KVK:90000014
KUBE_CONTEXT=<context van de demo> NS=tnt-fbs--demo charts/demo-op-fundament.sh afmelden <OIN>
```

`aanmelden` doet:
- **de bereikbaarheid:** eerst moet het magazijn op de url uit de regels zijn OpenAPI-document geven
  (`<url>/api/v1/openapi.json`, 200 met een OpenAPI-document). Anders stopt het script, en verandert
  er niets. Een host onder het basisdomein gaat, net als `controleer`, naar `GATEWAY_ADRES` met
  `CA_BESTAND`; een andere host via DNS en de publieke CA's. Het script toetst vanaf de machine
  waarop het draait, niet vanuit het cluster;
- **het register:** de regels `magazijnen."<OIN>".url=` en `.naam=` komen in de value
  `aanmeldingen.register` van fbs-demo, achter het gegenereerde register in dezelfde ConfigMap.
  Opnieuw aanmelden met dezelfde OIN vervangt de regels. Andere regels weigert de chart, net als een
  OIN die al in het gegenereerde register staat;
- **de opt-ins:** voor elke ontvanger (`KVK:<nummer>` of `BSN:<nummer>`) het antwoord dat de
  profielstub nu geeft, met de OIN erbij in de berichtenbox-voorkeur. Dat komt als mapping met
  voorrang naast de stubs uit het image. Kies een ontvanger uit de demo, met een berichtenbox-voorkeur;
  zonder ontvanger komen er geen berichten aan;
- **de upgrade** van fbs-demo met de chart uit deze checkout en de values van de release
  (`--reset-then-reuse-values`, Helm 3.14 of nieuwer). Daarna starten uitvraag en stelselregister
  opnieuw, want ze lezen het register alleen bij het starten. De profielstub start Helm zelf opnieuw;
  de rest van de demo niet;
- **de controle:** het stelseldocument noemt de OIN met zijn url, en de profielstub geeft elke
  ontvanger de opt-in.

`afmelden` haalt de regels en de OIN uit elke opt-in weer weg; een ontvanger zonder aangemeld
magazijn krijgt dan weer het antwoord uit het image. Een volgende `op` neemt de aanmeldingen over uit
de release.

Wat het niet doet: het magazijn zelf bereikbaar maken. De uitvraag haalt berichten op bij de url uit
het register, dus die moet vanuit dit cluster te bereiken zijn, met een certificaat dat de JVM
vertrouwt (op het fieldlab Let's Encrypt). Het magazijn levert aan bij de aanmelding en notificatie
van deze demo (`AANMELD_URL` en `NOTIFICATIE_URL` van de plug-in).

## Installeren

Eerst de demo, dan het stelsel. De uitvraag en het stelselregister lezen het magazijnregister uit
een ConfigMap van `fbs-demo`. Installeer de demo onder de releasenaam `fbs-demo`: de values onder
`stelsel/` noemen de onderdelen bij die naam.

```bash
NS=tnt-fbs--demo                     # de namespace uit de console
BASIS=fbs.1-2-3-4.sslip.io           # het basisdomein uit stap 2
TAG=main-<sha7>                      # zie hieronder
PORTAAL=$(.github/scripts/portaal-image.sh)   # zie "De Berichtenbox" hieronder

# Het register en de set van de simulator. Het aantal (98) past bij de profiel-stubs in het image.
SIMULATOR_URL='${MAGAZIJN_SIMULATOR_URL}' python3 demo/genereer-magazijnen.py

helm upgrade --install fbs-demo charts/fbs-demo --namespace $NS \
  --set basisdomein=$BASIS --set cluster.gateway.name=web \
  --set images.tag=$TAG --set images.portaal=$PORTAAL \
  --set-file magazijnenregister=demo/generated/magazijnen-register.properties \
  --set-file simulatorSet=demo/generated/magazijn-simulator.properties

STELSEL=(--namespace $NS --set demo.basisdomein=$BASIS --set dienst.image.tag=$TAG
  --set dienst.tlsTermination=mesh --set cluster.gateway.name=web)

helm upgrade --install berichtenuitvraag charts/fbs-dienst "${STELSEL[@]}" \
  -f charts/fbs-dienst/diensten/berichtenuitvraag.yaml -f charts/fbs-demo/stelsel/berichtenuitvraag.yaml

for m in a b; do
  helm upgrade --install berichtenmagazijn-$m charts/fbs-dienst "${STELSEL[@]}" \
    -f charts/fbs-dienst/diensten/berichtenmagazijn.yaml -f charts/voorbeelden/berichtenmagazijn-cnpg.yaml \
    -f charts/fbs-demo/stelsel/berichtenmagazijn.yaml -f charts/fbs-demo/stelsel/berichtenmagazijn-$m.yaml \
    --set ingress.hostname=berichtenmagazijn-$m.$BASIS
done

helm upgrade --install stelselregister charts/fbs-dienst "${STELSEL[@]}" \
  -f charts/fbs-dienst/diensten/stelselregister.yaml -f charts/fbs-demo/stelsel/stelselregister.yaml \
  --set ingress.hostname=stelselregister.$BASIS
```

**Het register vervangt je lokale register.** `demo/genereer-magazijnen.py` schrijft altijd naar
`demo/generated/`. Wie daarna lokaal de compose-demo start, genereert eerst opnieuw (zonder
`SIMULATOR_URL`).

**Een nieuw register** lezen de uitvraag en het stelselregister alleen bij het starten. Na een
`helm upgrade` van `fbs-demo` met een ander register:
`kubectl -n $NS rollout restart deploy/berichtenuitvraag deploy/stelselregister`. De onderdelen
van `fbs-demo` zelf herstarten vanzelf.

**De tag.** Alle acht images hebben dezelfde tag: de drie stelseldiensten en `fbs-demo-console`,
`fbs-demo-personas`, `fbs-magazijn-simulator`, `fbs-demo-profiel` en `fbs-externe-stubs`. Niet elke
commit op main publiceert ze alle acht, want de keten bouwt alleen wat een wijziging raakt. Kies
een `main-<sha7>` waarvoor ze allemaal bestaan:

```bash
for i in berichtenuitvraag berichtenmagazijn stelselregister demo-console demo-personas \
    magazijn-simulator demo-profiel externe-stubs; do
  docker manifest inspect ghcr.io/minbzk/fbs-$i:$TAG >/dev/null && echo "ok   $i" || echo "MIST $i"
done
```

Op een arm64-node, zoals k3d op een Mac, vraagt de tag nog iets. Daar starten `fbs-demo-profiel` en
`fbs-externe-stubs` alleen als ze als los manifest gepubliceerd zijn. Oudere tags hebben een index
met alleen amd64, en dan blijven die twee in `ImagePullBackOff` hangen met
`no match for platform in manifest`. De controle hierboven ziet dat niet. Met
`docker buildx imagetools inspect --raw ghcr.io/minbzk/fbs-externe-stubs:$TAG` zie je de vorm:
een los manifest heeft `config`, een index heeft `manifests`.

**De Berichtenbox** draait de versie van het portaal die in `compose.yaml` is gepind (de regel van
de dienst `portaal`), dezelfde als de lokale demo en ZAD. `.github/scripts/portaal-image.sh` leest
die regel; `PORTAAL_IMAGE` overschrijft hem voor één aanroep, ook in `charts/demo-op-fundament.sh`.
De chart weigert een referentie zonder digest. Het portaal heeft daarnaast het Secret
`fbs-demo-portaal` uit stap 4 nodig.

Na de installatie:
- de Berichtenbox op `https://demo.<basisdomein>/berichtenbox`. Zonder persona-cookie stuurt het
  portaal eerst naar de persona-keuze;
- het paneel op `https://demo.<basisdomein>/bediening/`, met gebruiker `demo` en het wachtwoord uit
  stap 4.

Het paneel vult bij het opstarten elk leeg magazijn met de basisvulling, en de simulator vult
zichzelf. Een magazijn weigert aanleveringen zolang de profiel-stub niet bereikbaar is. Het paneel
probeert het daarom tot dertig minuten opnieuw.

## De scenario's op Fundament

Dezelfde scenario's als in [`docs/demo-runbook.md`](../../docs/demo-runbook.md#9-de-scenarios-spelen)
§9, met dezelfde beperkingen als de testomgeving op ZAD:

| # | Scenario | Op Fundament |
|---|---|---|
| 1 | Berichten succesvol opgehaald | werkt |
| 2 | Trager dan normaal | **niet** met de echte magazijnen. Hun storingsknoppen ontbreken: de uitvraag spreekt ze via hun eigen route aan, niet via Toxiproxy. Zo is het ook op ZAD. De gesimuleerde magazijnen hebben wel trage organisaties |
| 3 | Magazijnen onbereikbaar | met de gesimuleerde magazijnen (*Actief aantal*); de echte niet, zie 2 |
| 4 | Enkele magazijnen antwoorden laat | met de gesimuleerde magazijnen; de echte niet, zie 2 |
| 5 | Nieuwe berichten tijdens de sessie | werkt |
| 6 | Cache-tijd verloopt | werkt met de knop *Cache verlopen*. Wachten duurt zo lang als de standaardtermijn voor inactiviteit van de uitvraag (`berichtensessiecache.sessie.inactiviteit`), niet de twee minuten van de lokale demo |
| 7 | Bijlage wordt niet opgehaald | **niet**: vraagt *Magazijn A uit*, zie 2 |
| 8 | Foutieve aanlevering | werkt |
| 9 | Profielservice weg | werkt |
| 10 | Notificatieservice weg | werkt |
| 11 | Uitvraagsysteem eruit | werkt |
| 12 | Redis weg | zoals op ZAD: de uitvraag meldt zich niet gereed zolang Redis weg is |
| 13 | Ontdubbeling | werkt |
| 15 | Niet alles opgehaald | werkt |
| M1-M3 | Mappen | werken |

De Redis-knop kondigt zich niet aan in Mattermost: dat hoort bij de bewaakte testomgeving.

## Wat er publiek staat

De Gateway krijgt op het fieldlab een publiek adres. Daarachter staat:
- **zonder wachtwoord:**
  - het portaal met de Berichtenbox en zijn `/api/keten/`, de personalijst, de stubs en het
    stelseldocument;
  - bij de magazijnen en de simulator: berichten lezen, de status wijzigen en verwijderen.

  Zoals op ZAD: de API's authenticeren hun aanroepers niet. De uitvraag heeft hier, op de
  aanmelding na, geen route van buiten, maar het portaal kiest de ontvanger uit een persona-cookie
  dat niet ondertekend is. Wie de demo bereikt, kiest dus elke persona en kan met haar berichten
  alles wat de Berichtenbox kan. Zet er daarom alleen demo-gegevens achter. Aanleveren kan alleen
  binnen het cluster, via het paneel;
- **de aanmelding** (`aanmelding.<basisdomein>`): de webhook waarmee een magazijn een nieuw
  bericht meldt. Hij moet publiek bereikbaar zijn, want het magazijn eist een publiek adres. Wie
  hem kent, zet een bericht in de sessiecache van een persona die net heeft opgehaald, met een
  onderwerp naar keuze. Zo is het ook op ZAD. Een `SecurityPolicy` van Envoy Gateway die alleen
  het uitgaande adres van het cluster toelaat, sluit dat af; die hangt af van wat Fundament
  daarvoor biedt. De demo-proxy zet deze webhook niet open;
- **met wachtwoord:** het paneel en zijn gereedschap, ook `/q` van het paneel onder
  `/bediening/q/`. De knop *legen* wist de magazijnen. Een verzoek dat een andere site veroorzaakt
  (CSRF), weigert de proxy, ook met een opgeslagen wachtwoord. Hij kijkt daarvoor naar
  `Sec-Fetch-Site` en `Origin`. Een gewone link naar het paneel werkt wel. Het wachtwoord gaat niet
  door naar de diensten erachter;
- **alleen binnen het cluster:** `/q` van de andere diensten, het beheer van de simulator (met
  `BEHEER_TOKEN`) en de beheer-API van Toxiproxy. Die laatste heeft geen authenticatie, en alleen
  het paneel mag erbij.

Elk onderdeel draait als vaste non-root UID, met een read-only root-filesystem, zonder
capabilities en service-account-token. Een NetworkPolicy laat alleen het verkeer uit
`templates/_componenten.tpl` door.

## Controleren zonder cluster

`charts/controleer.sh` neemt de demo mee:
- lint, kubeconform en de beleidsregels van `../policy/` per release;
- de vijf releases samen, met de regels in `../policy/demo/`.

Die laatste vangen bedrading die per release klopt maar samen niet, bijvoorbeeld een adres zonder
route of een poort die de NetworkPolicy dichthoudt. Zulke fouten geven in het cluster een stille
timeout.
