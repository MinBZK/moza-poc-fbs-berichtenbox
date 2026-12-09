# Een vastgelegde modus die niet bij de engine past: de melding wijst naar het bestand

**Status:** Uitgevoerd

## Context

`demo/up.sh` legt de netwerkmodus van een start vast in `demo/generated/.modus`, zodat een tweede
`up`, `down` of `ps` dezelfde compose-bestanden gebruikt. Wordt de stack niet met `down`
afgebroken, dan blijft dat bestand staan. Start iemand daarna op een andere engine (Docker eerst,
podman machine nu) of op een andere machine die dezelfde repo deelt, dan weigert de start terecht.
De melding gaf alleen het advies voor een opgegeven `MODUS`:

```
FOUT: MODUS=docker, maar compose landt op podman (unix:///…/podman-machine-default-api.sock).
      Zonder de podman-overlay (keep-id, SELinux-labels, image-namen) start de stack daar niet;
      kies bridge of hostnet.
```

Dat advies werkt hier niet. Een opgegeven `MODUS=bridge` weigert `modus_teruglezen` ("deze stack is
gestart in docker"), en `hostnet` bestaat buiten Linux niet. Het bestand dat de modus aanlevert,
noemde de melding niet.

## Wijziging

- `modus_past_op_engine` krijgt optioneel het bestand en het startcommando mee. `modus_teruglezen`
  geeft ze door wanneer de modus uit het bestand komt.
- Komt de modus uit het bestand, dan eindigt elke weigering met dezelfde uitweg: draait die stack
  nog, breek hem dan af op die machine en met `DOCKER_HOST` naar die engine (anders landt `down`
  weer op dezelfde weigering); draait hij niet meer, dan het bestand weghalen. Zonder bestand
  blijft het advies zoals het was.
- Tests in `demo/lib/test-podman-modus.sh` voor alle drie de weigeringen (docker op podman via
  `up`, een podman-modus op Docker en hostnet buiten Linux via `down`/`ps`), plus de opgegeven
  `MODUS` zonder bestand, die het oude advies houdt. Het minimum in `ci-scripts.yml` gaat mee omhoog.

## Buiten de scope

De race bij het herstarten van de proeftuin en de demo-proxy (de proxy start terwijl de proeftuin
even weg is en vindt zijn naam niet) speelt alleen op branches van vóór #492. Daarna herstart
`up.sh` alleen de demo-proxy.

## Verificatie

- `bash demo/lib/test-podman-modus.sh` slaagt, en vóór de wijziging falen de nieuwe gevallen.
- `shellcheck -x -S warning` op beide scripts.
