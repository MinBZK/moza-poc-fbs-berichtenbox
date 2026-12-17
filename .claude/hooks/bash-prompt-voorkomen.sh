#!/usr/bin/env bash
# PreToolUse-guard: houd een Bash-commando tegen waarvoor Claude Code om toestemming zou vragen,
# ook in bypassPermissions-modus.
#
# Zo'n prompt legt de flow stil tot iemand klikt. Een subagent op de achtergrond kan hem niet
# beantwoorden en blijft hangen, soms uren, ook bij een triviaal commando. Exitcode 2 stopt de
# aanroep vóór de permissiecontrole; de agent krijgt de reden te zien en schrijft het commando anders.
#
# Twee vormen:
#  - een subshell binnen een command substitution, zoals `D=$(mktemp -d X 2>/dev/null || (mkdir
#    -p Y && mktemp -d X))`. De parser van Claude Code kan die niet nagaan. Een losse subshell
#    `( cd x && make )` liep in honderden aanroepen zonder prompt door en blijft toegestaan.
#  - een rm- of rmdir-doel dat pas bij het uitvoeren vastligt: een `$(...)` in het doel, of een
#    variabele die niet in hetzelfde commando letterlijk is toegekend en niet met `${VAR:?}` is
#    bewaakt. Is zo'n variabele leeg, dan wordt `rm -rf "$DIR"/*` een removal vanaf de root; Claude
#    Code vraagt daarom in elke modus om toestemming.
#
# Bewust uit te zetten voor één sessie: FBS_HOOK_BASH_PROMPT=0
#
# Ontbreekt jq of perl, dan laat de guard alles door: hij voorkomt alleen een prompt, en die prompt
# beschermt dan zelf nog.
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
if [[ -z "$commando" || ( "$commando" != *'('* && "$commando" != *rm* ) ]]; then
    exit 0
fi

# Een kleine shell-lezer: quotes, escapes, heredocs, $(...), backticks, ${...} en $((...)). Hij
# volgt per context de lopende simple command, zodat een rm in een heredoc, een string of een
# sed-expressie niet meetelt. Uitvoer: één bevinding per regel, `soort<TAB>detail`.
# shellcheck disable=SC2016 # het Perl-programma staat bewust tussen enkele quotes
bevindingen=$(printf '%s' "$commando" | perl -e '
use strict;
use warnings;

local $/;
my $s = <STDIN>;
my $n = length $s;
my $i = 0;
my @bevindingen;
my %status;    # variabele => 0 letterlijk, 1 bewaakt, 2 onbewaakt, 3 dynamisch
my @heredocs;  # [eindmarkering, tabs strippen]
my %sleutelwoord = map { $_ => 1 } qw(if then else elif fi do done while until esac ! { } time);
my %omhulsel = map { $_ => 1 } qw(sudo command exec nice nohup time builtin env);

sub frame { return { type => $_[0], cmd => [], woord => undef, redir => 0, start => $_[1] // 0 }; }
my @stapel = (frame("top"));

sub woordframe {
    for my $f (reverse @stapel) {
        return $f unless $f->{type} eq "dq";
    }
}

sub woord {
    my $f = woordframe();
    $f->{woord} //= { raw => "", exps => [], subst => 0 };
    return $f->{woord};
}

sub sluit_woord {
    my $f = woordframe();
    my $w = $f->{woord};
    return unless $w;
    $f->{woord} = undef;

    if ($f->{redir}) {
        $f->{redir} = 0;
        return;
    }

    push @{ $f->{cmd} }, $w;

    if (@{ $f->{cmd} } == 1 && $sleutelwoord{ $w->{raw} } && !@{ $w->{exps} } && !$w->{subst}) {
        pop @{ $f->{cmd} };
    }
}

sub status_van {
    my ($e) = @_;
    return 3 if $e->{speciaal};
    return $status{ $e->{naam} } if exists $status{ $e->{naam} };
    return $e->{bewaakt} ? 1 : 2;
}

sub ken_toe {
    my ($naam, $w) = @_;
    my $st = $w->{subst} ? 3 : 0;

    for my $e (@{ $w->{exps} }) {
        my $x = status_van($e);
        $st = $x if $x > $st;
    }

    $status{$naam} = $st;
}

sub analyseer {
    my @w = @{ $_[0] };
    return unless @w;

    if ($w[0]{raw} =~ /^(for|select)$/ && @w > 1 && $w[1]{raw} =~ /^([A-Za-z_]\w*)$/) {
        $status{$1} = 3;
        return;
    }

    while (@w && $w[0]{raw} =~ /^([A-Za-z_]\w*)\+?=/) {
        ken_toe($1, $w[0]);
        shift @w;
    }

    while (@w && $omhulsel{ $w[0]{raw} }) {
        shift @w;
        shift @w while @w && ($w[0]{raw} =~ /^-/ || $w[0]{raw} =~ /^[A-Za-z_]\w*=/);
    }

    return unless @w;
    my $naam = $w[0]{raw};
    $naam =~ s{.*/}{};

    if ($naam =~ /^(export|local|declare|typeset|readonly)$/) {
        for my $a (@w[1 .. $#w]) {
            ken_toe($1, $a) if $a->{raw} =~ /^([A-Za-z_]\w*)=/;
        }

        return;
    }

    if ($naam =~ /^(read|mapfile|readarray)$/) {
        for my $a (@w[1 .. $#w]) {
            $status{ $a->{raw} } = 3 if $a->{raw} =~ /^[A-Za-z_]\w*$/;
        }

        return;
    }

    return unless $naam eq "rm" || $naam eq "rmdir";
    my $opties = 1;

    for my $a (@w[1 .. $#w]) {
        if ($opties && !@{ $a->{exps} } && !$a->{subst}) {
            if ($a->{raw} eq "--") {
                $opties = 0;
                next;
            }

            next if $a->{raw} =~ /^-/;
        }

        if ($a->{subst}) {
            push @bevindingen, "rm-subst\t$a->{raw}";
            next;
        }

        for my $e (@{ $a->{exps} }) {
            my $st = status_van($e);

            if ($st == 2) {
                push @bevindingen, "rm-onbewaakt\t$a->{raw}\t$e->{naam}";
            } elsif ($st == 3) {
                push @bevindingen, "rm-dynamisch\t$a->{raw}\t$e->{naam}";
            }
        }
    }
}

sub sluit_cmd {
    sluit_woord();
    my $f = woordframe();
    analyseer($f->{cmd});
    $f->{cmd} = [];
}

sub in_substitutie {
    for my $f (@stapel) {
        return $f if $f->{type} eq "subst" || $f->{type} eq "backtick";
    }

    return undef;
}

# Leest een gebalanceerd (...)-blok vanaf positie $i (op de "("), met quotes; geeft het einde.
sub gebalanceerd {
    my ($p) = @_;
    my $diepte = 0;

    while ($p < $n) {
        my $c = substr($s, $p, 1);

        if ($c eq "\\") {
            $p += 2;
            next;
        }

        if ($c eq "\x27") {
            my $j = index($s, "\x27", $p + 1);
            $p = $j < 0 ? $n : $j + 1;
            next;
        }

        if ($c eq "\"") {
            my $j = $p + 1;
            $j += substr($s, $j, 1) eq "\\" ? 2 : 1 while $j < $n && substr($s, $j, 1) ne "\"";
            $p = $j + 1;
            next;
        }

        $diepte++ if $c eq "(";
        $diepte-- if $c eq ")";
        $p++;
        return $p if $diepte == 0;
    }

    return $n;
}

sub expansie {
    my $nx = substr($s, $i + 1, 1);

    if ($nx eq "(") {
        if (substr($s, $i + 2, 1) eq "(") {
            push @{ woord()->{exps} }, { naam => "\$((...))", speciaal => 1 };
            woord()->{raw} .= "\$((...))";
            push @stapel, { %{ frame("arith") }, diepte => 0 };
            $i += 3;
            return;
        }

        my $w = woord();
        $w->{subst} = 1;
        $w->{raw} .= "\$(...)";
        push @stapel, frame("subst", $i);
        $i += 2;
        return;
    }

    if ($nx eq "{") {
        my $j = $i + 2;
        my $diepte = 1;

        while ($j < $n && $diepte > 0) {
            my $c = substr($s, $j, 1);
            $diepte++ if $c eq "{";
            $diepte-- if $c eq "}";
            $j++;
        }

        my $binnen = substr($s, $i + 2, $j - $i - 3);
        my $w = woord();
        $w->{raw} .= "\${$binnen}";
        $w->{subst} = 1 if $binnen =~ /\$\(|`/;

        if ($binnen =~ /^[#!]?([A-Za-z_]\w*)(.*)$/s) {
            my ($naam, $rest) = ($1, $2);
            my $bewaakt = $rest =~ /^:?\?/ || $rest =~ /^:?[-=]./s ? 1 : 0;
            push @{ $w->{exps} }, { naam => $naam, bewaakt => $bewaakt };
        } else {
            push @{ $w->{exps} }, { naam => "\${$binnen}", speciaal => 1 };
        }

        $i = $j;
        return;
    }

    if ($nx =~ /[A-Za-z_]/) {
        substr($s, $i + 1) =~ /^([A-Za-z_]\w*)/;
        my $naam = $1;
        push @{ woord()->{exps} }, { naam => $naam, bewaakt => 0 };
        woord()->{raw} .= "\$$naam";
        $i += 1 + length $naam;
        return;
    }

    if ($nx eq "\$") {
        # Het proces-id is nooit leeg en wijst geen map aan.
        woord()->{raw} .= "\$\$";
        $i += 2;
        return;
    }

    if ($nx =~ /[0-9@*#?!-]/) {
        push @{ woord()->{exps} }, { naam => "\$$nx", speciaal => 1 };
        woord()->{raw} .= "\$$nx";
        $i += 2;
        return;
    }

    if ($nx eq "\x27") {
        my $j = $i + 2;
        $j += substr($s, $j, 1) eq "\\" ? 2 : 1 while $j < $n && substr($s, $j, 1) ne "\x27";
        woord()->{raw} .= substr($s, $i + 2, $j - $i - 2);
        $i = $j + 1;
        return;
    }

    woord()->{raw} .= "\$";
    $i++;
}

sub lees_heredocs {
    while (my $h = shift @heredocs) {
        my ($eind, $tabs) = @$h;

        while ($i < $n) {
            my $j = index($s, "\n", $i);
            $j = $n if $j < 0;
            my $regel = substr($s, $i, $j - $i);
            $regel =~ s/^\t+// if $tabs;
            $i = $j + 1;
            last if $regel eq $eind;
        }
    }
}

while ($i < $n) {
    my $c = substr($s, $i, 1);
    my $f = $stapel[-1];
    my $t = $f->{type};

    if ($t eq "arith") {
        if ($c eq "(") {
            $f->{diepte}++;
        } elsif ($c eq ")") {
            if ($f->{diepte} > 0) {
                $f->{diepte}--;
            } elsif (substr($s, $i, 2) eq "))") {
                pop @stapel;
                $i += 2;
                next;
            }
        }

        $i++;
        next;
    }

    if ($t eq "dq") {
        if ($c eq "\"") {
            pop @stapel;
            $i++;
        } elsif ($c eq "\\") {
            my $nx = substr($s, $i + 1, 1);
            woord()->{raw} .= $nx =~ /[\$`"\\]/ ? $nx : ($nx eq "\n" ? "" : "\\$nx");
            $i += 2;
        } elsif ($c eq "\$") {
            expansie();
        } elsif ($c eq "`") {
            woord()->{subst} = 1;
            push @stapel, frame("backtick", $i);
            $i++;
        } else {
            woord()->{raw} .= $c;
            $i++;
        }

        next;
    }

    if ($c eq "\\") {
        my $nx = substr($s, $i + 1, 1);
        woord()->{raw} .= $nx unless $nx eq "\n";
        $i += 2;
    } elsif ($c eq "\x27") {
        my $j = index($s, "\x27", $i + 1);
        $j = $n if $j < 0;
        woord()->{raw} .= substr($s, $i + 1, $j - $i - 1);
        $i = $j + 1;
    } elsif ($c eq "\"") {
        woord();
        push @stapel, frame("dq");
        $i++;
    } elsif ($c eq "\$") {
        expansie();
    } elsif ($c eq "`") {
        if ($t eq "backtick") {
            sluit_cmd();
            pop @stapel;
        } else {
            woord()->{subst} = 1;
            woord()->{raw} .= "`...`";
            push @stapel, frame("backtick", $i);
        }

        $i++;
    } elsif ($c eq " " || $c eq "\t") {
        sluit_woord();
        $i++;
    } elsif ($c eq "\n") {
        sluit_cmd();
        $i++;
        lees_heredocs();
    } elsif ($c eq "#" && !defined woordframe()->{woord}) {
        my $j = index($s, "\n", $i);
        $i = $j < 0 ? $n : $j;
    } elsif ($c eq ";" || $c eq "|") {
        sluit_cmd();
        $i++;
    } elsif ($c eq "&") {
        if (substr($s, $i + 1, 1) eq ">") {
            sluit_woord();
            woordframe()->{redir} = 1;
            $i += substr($s, $i + 2, 1) eq ">" ? 3 : 2;
        } else {
            sluit_cmd();
            $i++;
        }
    } elsif ($c eq "<" || $c eq ">") {
        if (substr($s, $i + 1, 1) eq "(") {
            woord()->{subst} = 1;
            woord()->{raw} .= "$c(...)";
            push @stapel, frame("proc", $i);
            $i += 2;
            next;
        }

        my $w = woordframe()->{woord};
        woordframe()->{woord} = undef if $w && $w->{raw} =~ /^\d+$/ && !@{ $w->{exps} };
        sluit_woord();

        if (substr($s, $i, 3) =~ /^<<[^<]/) {
            $i += 2;
            my $tabs = substr($s, $i, 1) eq "-";
            $i++ if $tabs;
            $i++ while substr($s, $i, 1) =~ /[ \t]/;
            substr($s, $i) =~ /^((?:\x27[^\x27]*\x27|"[^"]*"|[^\s;&|<>()])+)/;
            my $eind = $1 // "";
            $i += length $eind;
            $eind =~ s/[\x27"\\]//g;
            push @heredocs, [$eind, $tabs];
            next;
        }

        $i++ while substr($s, $i, 1) =~ /[<>]/;

        if (substr($s, $i, 1) eq "&") {
            $i++;
            $i++ while substr($s, $i, 1) =~ /[0-9-]/;
        } else {
            woordframe()->{redir} = 1;
        }
    } elsif ($c eq "(") {
        my $wf = woordframe();

        my $naam = defined $wf->{woord} ? (@{ $wf->{cmd} } ? undef : $wf->{woord}{raw})
            : (@{ $wf->{cmd} } == 1 ? $wf->{cmd}[0]{raw} : undef);

        if (defined $naam && $naam =~ /^[A-Za-z_][\w-]*$/ && substr($s, $i) =~ /^(\(\s*\))/) {
            # Functiedefinitie: de body begint een nieuwe simple command.
            $i += length $1;
            $wf->{woord} = undef;
            $wf->{cmd} = [];
        } elsif (defined $wf->{woord} || @{ $wf->{cmd} }) {
            # Array-toekenning, extglob of case-patroon: geen subshell.
            my $einde = gebalanceerd($i);
            woord()->{raw} .= substr($s, $i, $einde - $i);
            $i = $einde;
        } elsif (substr($s, $i + 1, 1) eq "(") {
            push @stapel, { %{ frame("arith") }, diepte => 0 };
            $i += 2;
        } else {
            if (my $sub = in_substitutie()) {
                my $fragment = substr($s, $sub->{start}, 90);
                $fragment =~ s/\s+/ /g;
                push @bevindingen, "subshell\t$fragment";
            }

            push @stapel, frame("group", $i);
            $i++;
        }
    } elsif ($c eq ")") {
        sluit_cmd();
        pop @stapel if $t eq "subst" || $t eq "group" || $t eq "proc";
        $i++;
    } else {
        woord()->{raw} .= $c;
        $i++;
    }
}

while (@stapel) {
    sluit_cmd() unless $stapel[-1]{type} eq "dq" || $stapel[-1]{type} eq "arith";
    pop @stapel;
}

my %gezien;
print "$_\n" for grep { !$gezien{$_}++ } @bevindingen;
') || exit 0

if [[ -z "$bevindingen" ]]; then
    exit 0
fi

{
    echo "GEBLOKKEERD: voor dit commando vraagt Claude Code om toestemming, ook in bypass-modus. Een"
    echo "subagent op de achtergrond blijft dan hangen tot iemand klikt. Schrijf het commando anders:"
    echo

    while IFS=$'\t' read -r soort detail variabele; do
        case "$soort" in
            subshell)
                echo "- Een subshell binnen \$(...): $detail"
                echo "  Claude Code kan dat niet ontleden. Haal de subshell eruit, bijvoorbeeld"
                echo "  'mkdir -p X && D=\$(mktemp -d X/naam.XXXX)' in plaats van"
                echo "  'D=\$(mktemp -d X/naam.XXXX 2>/dev/null || (mkdir -p X && mktemp -d X/naam.XXXX))'."
                ;;
            rm-onbewaakt)
                echo "- rm-doel '$detail': \$$variabele is in dit commando niet toegekend en kan leeg zijn."
                echo "  Bewaak hem met \"\${$variabele:?}\", of geef het pad letterlijk."
                ;;
            rm-dynamisch)
                echo "- rm-doel '$detail': de waarde van $variabele ligt pas bij het uitvoeren vast."
                echo "  Geef het pad letterlijk, of ken het in hetzelfde commando letterlijk toe"
                echo "  (D=/tmp/.../werk; mkdir -p \"\$D\"; ...; rm -rf \"\$D\")."
                ;;
            rm-subst)
                echo "- rm-doel '$detail': een \$(...) in het doel ligt pas bij het uitvoeren vast."
                echo "  Geef het pad letterlijk."
                ;;
        esac
    done <<<"$bevindingen"

    echo
    echo "Is het commando zo bedoeld, dan zet FBS_HOOK_BASH_PROMPT=0 bij de start van de sessie deze"
    echo "guard uit."
} >&2

exit 2
