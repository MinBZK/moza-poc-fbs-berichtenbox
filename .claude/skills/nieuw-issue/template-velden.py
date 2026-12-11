#!/usr/bin/env python3
"""Toont de velden van het issue-template "Story/Taak" van MijnOverheidZakelijk, zoals het nu op
main staat: per veld de kop die het ingevulde formulier krijgt, of het verplicht is, en de
beschrijving die zegt wat erin hoort.

`gh issue create --body-file` slaat het formulier over; de skill nieuw-issue bouwt de body daarom
zelf uit deze velden. Het template wordt elke keer opgehaald, zodat een wijziging direct geldt.

Gebruik: template-velden.py [template.yml]   (zonder bestand: ophalen met gh)
Exit: 0 velden getoond, 1 template niet op te halen of zonder velden, 2 verkeerd aangeroepen.
"""

import base64
import json
import subprocess
import sys

REPO = "MinBZK/MijnOverheidZakelijk"
PAD = ".github/ISSUE_TEMPLATE/story-task-template.yml"


class TemplateFout(Exception):
    pass


def ophalen() -> str:
    try:
        antwoord = subprocess.run(
            ["gh", "api", f"repos/{REPO}/contents/{PAD}"],
            capture_output=True,
            text=True,
            check=True,
        )
        return base64.b64decode(json.loads(antwoord.stdout)["content"]).decode()
    except FileNotFoundError as fout:
        raise TemplateFout("gh ontbreekt") from fout
    except subprocess.CalledProcessError as fout:
        # De melding van gh zegt of het template weg is (404) of het inloggen ontbreekt.
        raise TemplateFout(f"{PAD} niet op te halen: {fout.stderr.strip()}") from fout
    except (KeyError, ValueError) as fout:
        raise TemplateFout(f"onverwacht antwoord van gh voor {PAD}") from fout


def velden(template: object) -> list[dict]:
    if not isinstance(template, dict):
        raise TemplateFout("het template is geen issue-formulier")

    gevonden = [
        veld
        for veld in template.get("body") or []
        if isinstance(veld, dict) and veld.get("type") != "markdown"
    ]

    # Zonder velden zou de skill een issue zonder koppen aanmaken; dan liever stoppen.
    if not gevonden:
        raise TemplateFout("het template heeft geen invulvelden")

    return gevonden


def toon(template: dict) -> None:
    lijst = velden(template)
    print(f"Template: {template.get('name', PAD)}")
    print("Elk veld wordt een kop in deze volgorde; een optioneel veld zonder inhoud laat je weg.\n")

    for veld in lijst:
        attributen = veld.get("attributes") or {}
        verplicht = (veld.get("validations") or {}).get("required", False)
        print(f"### {attributen.get('label', veld.get('id', '?'))}")
        print(f"    {'verplicht' if verplicht else 'optioneel'}, {veld.get('type')}")

        for regel in str(attributen.get("description") or "").strip().splitlines():
            print(f"    {regel}")

        for optie in attributen.get("options") or []:
            print(f"    - {optie.get('label', optie) if isinstance(optie, dict) else optie}")

        print()


def main() -> int:
    if len(sys.argv) > 2:
        print("gebruik: template-velden.py [template.yml]", file=sys.stderr)
        return 2

    try:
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

        try:
            template = yaml.safe_load(tekst)
        except yaml.YAMLError as fout:
            raise TemplateFout(f"het template is geen geldige YAML: {fout}") from fout

        toon(template)
    except (OSError, TemplateFout) as fout:
        print(f"template-velden: {fout}", file=sys.stderr)
        return 1

    return 0


if __name__ == "__main__":
    sys.exit(main())
