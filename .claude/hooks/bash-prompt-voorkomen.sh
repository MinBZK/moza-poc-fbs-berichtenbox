#!/usr/bin/env bash
# PreToolUse-guard: houd een Bash-commando tegen waarvoor Claude Code om toestemming zou vragen,
# ook in bypassPermissions-modus.
#
# Zo'n prompt legt de flow stil tot iemand klikt. Een subagent op de achtergrond kan hem niet
# beantwoorden en blijft hangen, soms uren, ook bij een triviaal commando. Exitcode 2 stopt de
# aanroep vóór de permissiecontrole; de agent krijgt de reden te zien en schrijft het commando anders.
#
# Welke vormen dat zijn, is gemeten met `claude -p` in bypass-modus, niet afgeleid uit de
# documentatie. De lezer (bash-prompt-voorkomen.pl) meldt alleen die vormen:
#  - `))` als einde van een subshell binnen `$(...)`, of `$((` als begin van een subshell: Claude
#    Code kan dat niet onderscheiden van rekenkunde. Met een spatie ertussen loopt het door.
#  - een rm- of rmdir-doel dat met `/` gevolgd door niets, een `/` of een glob begint (`/*.json`,
#    `/?`, `/[a]*`) als een variabele erin leeg is, zoals `D=$(...); rm -rf "$D"/*.json`; een
#    `$(...)` in het doel; en de doelen `*` en `./*`. Een met `${VAR:?}` bewaakte variabele is niet
#    leeg; `rm -rf "$T"` met een lege T verwijdert niets. Een letterlijk toegekende variabele kent
#    Claude Code alleen in een eenvoudig commando: na een pipe, `||`, `&` of subshell vergeet hij
#    hem, en met een functie of een variabele die hij niet kent ergens in het commando kent hij
#    niets.
#  - zo'n rm als tekst in een string, in een commando met een functie, for-lus, subshell, heredoc
#    of substitutie als argument: dan leest Claude Code het commando ook zonder op quotes te letten.
#    De tekst van `trap` en `bash -c` leest hij altijd als commando.
#  Bekende grenzen: een letterlijk doel als `rm -f /etc` (daar is een prompt terecht), en een rm in
#  een heredoc die naar een shell gaat (`bash -s <<EOF`), die de lezer als tekst overslaat.
#
# Bewust uit te zetten voor één sessie: FBS_HOOK_BASH_PROMPT=0
#
# Ontbreekt jq of perl, faalt de lezer of is het commando groter dan 256 KiB, dan laat de guard
# alles door: hij voorkomt alleen een prompt, en die prompt beschermt dan zelf nog.
#
# Contract: hook-input is JSON op stdin, de boodschap gaat naar stderr en exitcode 2 blokkeert de
# tool-call. Een andere exitcode blokkeert NIET.

set -uo pipefail

# Eerst de invoer lezen: wie eerder stopt, laat de schrijver op een gesloten pipe staan.
invoer=$(cat)

if [[ "${FBS_HOOK_BASH_PROMPT:-1}" == "0" ]]; then
    exit 0
fi

if ! command -v jq >/dev/null || ! command -v perl >/dev/null; then
    exit 0
fi

commando=$(jq -r '.tool_input.command // empty' <<<"$invoer" 2>/dev/null) || exit 0

# Snelle uitweg: zonder `(` en zonder rm is er niets te bekijken.
if [[ -z "$commando" || ${#commando} -gt 262144 || ( "$commando" != *'('* && "$commando" != *rm* ) ]]; then
    exit 0
fi

lezer="$(dirname "${BASH_SOURCE[0]}")/bash-prompt-voorkomen.pl"
bevindingen=$(printf '%s' "$commando" | perl "$lezer" 2>/dev/null) || exit 0

if [[ -z "$bevindingen" ]]; then
    exit 0
fi

{
    echo "GEBLOKKEERD: voor dit commando vraagt Claude Code om toestemming, ook in bypass-modus. Een"
    echo "subagent op de achtergrond blijft dan hangen tot iemand klikt. Schrijf het commando anders:"
    echo

    while IFS=$'\t' read -r soort een twee drie; do
        case "$soort" in
            dubbel-haakje)
                echo "- Twee sluithaakjes direct na elkaar in: $een"
                echo "  Claude Code leest '))' als het einde van een rekenkundige \$((...)). Zet er een spatie"
                echo "  tussen ('... ) )'), of haal de subshell eruit: 'mkdir -p X && D=\$(mktemp -d X/naam.XXXX)'."
                ;;
            dubbel-openen)
                echo "- '\$((' opent hier een subshell: $een"
                echo "  Claude Code leest dat als rekenkunde. Zet er een spatie tussen: '\$( ('."
                ;;
            rm-leeg)
                echo "- rm-doel '$een': als $drie leeg is, wordt het doel '$twee'."
                echo "  Bewaak de variabele met \"\${NAAM:?}\", of geef het pad letterlijk."
                ;;
            rm-subst)
                echo "- rm-doel '$een': Claude Code kan een doel met \$(...) of backticks niet nagaan."
                echo "  Ken de waarde eerst toe (D=\$(...)) en gebruik \"\${D:?}\" als doel, of geef het pad letterlijk."
                ;;
            rm-blind)
                echo "- rm-doel '$een': door een functie of een variabele die Claude Code niet kent, ergens in"
                echo "  dit commando, kent hij hier geen enkele toegekende waarde. Bewaak de variabele met"
                echo "  \"\${NAAM:?}\", of geef het pad letterlijk."
                ;;
            rm-glob)
                echo "- rm-doel '$een': Claude Code gaat dan na wat er in de huidige map staat. Noem de map:"
                echo "  'rm -rf \"\${D:?}\"/*'."
                ;;
            rm-tekst)
                echo "- Tekst die op een rm lijkt: '$een'"
                echo "  Door de functie, lus, subshell of substitutie in dit commando leest Claude Code die tekst"
                echo "  als een echte rm. Draait die rm ergens echt (bash -c, eval, ssh), bewaak dan de"
                echo "  variabele met \"\${NAAM:?}\" of geef het pad letterlijk. Is het alleen tekst (testgeval,"
                echo "  commitbericht), schrijf hem dan in een aparte aanroep naar een bestand en geef dat als data"
                echo "  door (git commit -F, jq --rawfile). Voer zo'n bestand nooit uit: geen bash, sh, source,"
                echo "  '.', './bestand' of 'ssh ... <'."
                ;;
        esac
    done <<<"$bevindingen"

    echo
    echo "Is het commando zo bedoeld, dan zet FBS_HOOK_BASH_PROMPT=0 bij de start van de sessie deze"
    echo "guard uit."
} >&2

exit 2
