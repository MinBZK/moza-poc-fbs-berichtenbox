---
name: pr-klaarmaken
description: Zet het werk op de huidige branch klaar als draft-PR — sync met main, verify per geraakte module, warnings triëren, PR openen en aan het issue koppelen. Gebruik wanneer de opdrachtgever om een PR vraagt, direct of via een opdracht als /pr-reeks
---

# PR klaarmaken

Deze workflow heeft zij-effecten (push, PR openen). Draai hem alleen als de opdrachtgever om een PR
vraagt, direct of via een opdracht die PR's oplevert zoals `/pr-reeks`; niet omdat het werk af lijkt.

Stap 1 vóór stap 3: zo verify je tegen de actuele `main` en zie je conflicten en semantische
botsingen (hernoemde of verwijderde symbolen) lokaal in plaats van in CI. Up-to-date zijn is voor
het mergen zelf niet nodig: `main` heeft een merge queue (`strict: false`) die de combinatie met
`main` opnieuw toetst.

## 1. Sync met main

```bash
git fetch origin
git rebase origin/main
```

Zijn er conflicten, los die dan eerst op.

## 2. Bepaal wat er geraakt is

```bash
git diff --name-only origin/main...HEAD
```

Bepaal daaruit welke Maven-modules geraakt zijn. Alleen documentatie of workflows? Dan is stap 3
niet nodig; zeg dat expliciet in plaats van het stil over te slaan.

## 3. Verify per geraakte module

```bash
./mvnw clean verify -pl <module> -am
```

`clean` hoort erbij: we wisselen vaak van branch op een gedeelde bind mount, en een achtergebleven
`target/` laat Surefire stale `.class`-bestanden draaien.

Dit draait de volle gate: JaCoCo 90% line coverage en detekt op `maxIssues: 0`. Bedenk bij een
coverage-tekort dat alleen `@QuarkusTest`-coverage meetelt — pure MockK-unittests tellen niet mee
voor de drempel.

Sla `*Integration*`- of `*E2E*`-tests hier niet over; precies die vangen wat lokaal groen lijkt en
in CI omvalt.

## 4. Triëer de warnings

Loop de build-output na op waarschuwingen. Nieuwe, onverklaarde warnings blokkeren de PR: los ze op
of accepteer ze bewust met reden. Al geaccepteerd (buiten eigen beheer, uit de Maven-wrapper en
transitieve libraries): jansi's `System::load`, guava's `sun.misc.Unsafe`, en de JBoss
`LogManager accessed before ...`-melding uit de test-bootstrap.

## 5. Controleer het commentaar en de taalgrens

Draai de subagent `taal-en-commentaar-reviewer` over de diff. Raakt de wijziging logging,
endpoints, DTO's, exception mappers of LDV-code, draai dan ook `pii-log-auditor`.

## 6. Open de PR

Loop vóór de push na wat GitHub in de commitberichten en de PR-body leest. Een kale `#<n>` wijst
hier naar een PR in déze repo, een `@<naam>` buiten backticks meldt dat account (Kotlin-annotaties
als `@Inject` en `@Mock` zijn echte accounts), en een sluitwoord (`closes`, `fixes`, `resolves`)
sluit het genoemde issue bij de merge. Geen van drieën draait een latere bewerking terug. Noem in
commitberichten geen issues: elke push en elke rebase zet de verwijzing opnieuw op het issue. De
issuekoppeling hoort in de PR-body (stap 7).

```bash
git log --format=%B origin/main..HEAD | .github/scripts/github-verwijzingen.sh --repo MinBZK/moza-poc-fbs-berichtenbox --commit
.github/scripts/github-verwijzingen.sh --repo MinBZK/moza-poc-fbs-berichtenbox <bestand>
```

`--commit` omdat een commitbericht platte tekst is: daar telt ook wat tussen backticks staat, en
de squash van de merge queue zet de commitberichten op `main`. Exit 1 betekent: lees de lijst.
Alleen de sluitregel uit stap 7 hoort erin te staan, en dan alleen in de PR-body.

```bash
git push -u origin <branch>
gh pr create --draft --base main --title "<type>: <beschrijving>" --body-file <bestand>
```

Vast in dit project:

- **Altijd `--draft`.** De opdrachtgever reviewt eerst zelf en zet de PR daarna met de hand ready
  for review. Haal een PR nooit op eigen initiatief uit draft.
- **Nooit een reviewer toevoegen.**
- **Nooit direct naar `main` pushen.** Branch-prefix `feature/`, `fix/` of `chore/`.

## 7. Koppel het issue

Issues staan in `MinBZK/MijnOverheidZakelijk`, niet in deze repo. De sluitregel in de PR-body moet
`owner/repo` bevatten, want een kaal `#<n>` wijst naar een PR in déze repo:

```
Closes MinBZK/MijnOverheidZakelijk#<n>
```

Bestaat er nog geen issue terwijl er wel één hoort te zijn, vraag dat dan na bij de opdrachtgever —
maak er zelf geen aan.

Werkt `gh pr edit` niet (dat faalt op projects-classic met exit 1 en een ongewijzigde body),
gebruik dan:

```bash
gh api -X PATCH repos/MinBZK/moza-poc-fbs-berichtenbox/pulls/<n> -F body=@<bestand>
```

en controleer achteraf of de body echt gewijzigd is. Draai ook vóór zo'n bewerking het script uit
stap 6 over het nieuwe bestand.

## 8. Volg CI

```bash
gh pr checks <n>
gh run watch <run-id> --exit-status
```

Bij falen: `gh run view <id> --log-failed`.
