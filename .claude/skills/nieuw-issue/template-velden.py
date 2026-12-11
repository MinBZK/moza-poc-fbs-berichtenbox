#!/usr/bin/env python3
"""Toont de velden van het issue-template "Story/Taak" van MijnOverheidZakelijk, zoals het nu op
main staat: per veld de kop die het ingevulde formulier krijgt, of het verplicht is, en de
beschrijving die zegt wat erin hoort.

`gh issue create --body-file` slaat het formulier over; de skill nieuw-issue bouwt de body daarom
zelf uit deze velden. Het template wordt elke keer opgehaald, zodat een wijziging direct geldt.

Gebruik: template-velden.py [template.yml]   (zonder bestand: ophalen met gh)
"""

import base64
import json
import subprocess
import sys

REPO = "MinBZK/MijnOverheidZakelijk"
PAD = ".github/ISSUE_TEMPLATE/story-task-template.yml"


def ophalen() -> str:
    antwoord = subprocess.run(
        ["gh", "api", f"repos/{REPO}/contents/{PAD}"],
        capture_output=True,
        text=True,
        check=True,
    )
    return base64.b64decode(json.loads(antwoord.stdout)["content"]).decode()


def main() -> int:
    if len(sys.argv) > 2:
        print("gebruik: template-velden.py [template.yml]", file=sys.stderr)
        return 2

    if len(sys.argv) == 2:
        with open(sys.argv[1], encoding="utf-8") as bestand:
            tekst = bestand.read()
    else:
        tekst = ophalen()

    try:
        import yaml
    except ImportError:
        # Zonder PyYAML blijft het template leesbaar; de velden haal je dan zelf uit `body`.
        print("PyYAML ontbreekt; het template zelf:\n")
        print(tekst)
        return 0

    template = yaml.safe_load(tekst)
    print(f"Template: {template.get('name', PAD)}")
    print("Elk veld wordt een kop in deze volgorde; een optioneel veld zonder inhoud laat je weg.\n")

    for veld in template.get("body", []):
        if veld.get("type") == "markdown":
            continue

        attributen = veld.get("attributes", {})
        verplicht = veld.get("validations", {}).get("required", False)
        print(f"### {attributen.get('label', veld.get('id', '?'))}")
        print(f"    {'verplicht' if verplicht else 'optioneel'}, {veld.get('type')}")

        for regel in str(attributen.get("description", "")).strip().splitlines():
            print(f"    {regel}")

        for optie in attributen.get("options", []):
            print(f"    - {optie.get('label', optie) if isinstance(optie, dict) else optie}")

        print()

    return 0


if __name__ == "__main__":
    sys.exit(main())
