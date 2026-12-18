#!/usr/bin/env perl
# Leest een Bash-commando op stdin en meldt de vormen waarvoor Claude Code ook in bypassPermissions
# om toestemming vraagt. Hulpprogramma van bash-prompt-voorkomen.sh; het waarom staat daar.
#
# Uitvoer: één bevinding per regel, velden gescheiden door een tab:
#   dubbel-haakje  <fragment>
#   dubbel-openen  <fragment>
#   rm-leeg        <doel> <doel als de variabelen leeg zijn> <variabelen>
#   rm-subst       <doel>
#   rm-blind       <doel>            (een rm waarvan Claude Code geen enkele waarde kent)
#   rm-glob        <doel>            (`*` of `./*`)
#   rm-tekst       <tekstfragment>
#
# Een kleine shell-lezer: quotes, escapes, heredocs, $(...), backticks, ${...}, $((...)), redirects
# en functiedefinities. Hij volgt per context de lopende simple command, en per subshell de
# toegekende waarden, zodat een rm in een string of heredoc niet als commando telt.

use strict;
use warnings;
use IPC::Open2;

local $/;
my $s = <STDIN> // "";
my $n = length $s;

# Wat Claude Code van een toekenning onthoudt, hangt af van wat er eerder in het commando staat
# (gemeten):
# - na een pipe, `||`, `&`, subshell, `{`, `case`, `((`, heredoc, `<(...)`, een array-toekenning
#   of een substitutie als argument vergeet hij alle waarden, en kent hij latere toekenningen niet;
# - na het begin van een lus, of na `&&`/`||` binnen een `$(...)`, kent hij de waarden van
#   daarvóór nog, latere niet meer;
# - staat er ergens een functie in het commando, dan leest hij het blind (zie onder) en kent hij
#   geen enkele waarde; een echte rm ziet hij dan alleen nog in een subshell of substitutie;
# - staat er ergens, ook na de rm, een variabele die hij niet kent, `${...}`, `$$` of een speciale
#   parameter, dan kent hij voor de rm geen enkele waarde en leest hij blind. Een expansie in het
#   rm-doel zelf telt daarvoor niet mee.
# Een deel van die vormen maakt de lezing "blind": hij leest het commando dan ook zonder op quotes
# te letten, met de waarden van dat moment en latere letterlijke toekenningen.
my ($i, @bevindingen, %waarde, @heredocs, @stapel, @overgeslagen);
my ($bevroren, $blind, $blind_vergeten, $vergeten, %waarde_blind);
my ($woorden, %trigger_woorden, %rm_doelen, @rm_kandidaten, @onderlezingen);
my ($functie_gezien, $functie_modus, %echte_doelen) = (0, 0);

sub begin {
    ($i, @bevindingen, %waarde, @heredocs, @overgeslagen) = (0);
    ($bevroren, $blind, $blind_vergeten, $vergeten, %waarde_blind) = (0, 0, 0, 0);
    ($woorden, %trigger_woorden, %rm_doelen, @rm_kandidaten, @onderlezingen) = (0);
    @stapel = (frame("top", 0));
}

sub vergeet {
    %waarde = ();
    $bevroren = 1;
    $vergeten++;

    if ($blind) {
        %waarde_blind = ();
        $blind_vergeten = 1;
    }
}

sub markeer_blind {
    %waarde_blind = %waarde unless $blind;
    $blind = 1;
}

sub vergeet_en_blind {
    vergeet();
    markeer_blind();
}

sub lus {
    $bevroren = 1;
    markeer_blind();
}

my %sleutelwoord = map { $_ => 1 } qw(if then else elif fi do done while until esac ! { } time);
my %omhulsel = map { $_ => 1 } qw(sudo command exec nice nohup builtin env timeout xargs);
my %met_argument = (
    xargs   => qr/^-[InPdLsEa]$/,
    sudo    => qr/^-[ugChprtUD]$/,
    nice    => qr/^-n$/,
    env     => qr/^-[uCS]$/,
    timeout => qr/^-[sk]$/,
);

sub frame {
    my ($type, $start) = @_;
    return { type => $type, cmd => [], woord => undef, redir => 0, start => $start // $i };
}


sub woordframe {
    for (my $k = $#stapel; $k >= 0; $k--) {
        return $stapel[$k] unless $stapel[$k]{type} eq "dq";
    }
}

sub woord {
    my $f = woordframe();
    $f->{woord} //= { raw => "", tekst => "", exps => [], subst => 0, id => ++$woorden };
    return $f->{woord};
}

# Een expansie staat in raw als merkteken; weergave() vult hem later in.
sub voeg_expansie_toe {
    my ($exp) = @_;
    my $w = woord();
    my $onbekend = defined $exp->{naam} && !exists $waarde{ $exp->{naam} } && $exp->{naam} ne "HOME";
    $trigger_woorden{ $w->{id} } = 1 if $onbekend || $exp->{accolade} || $exp->{speciaal};
    push @{ $w->{exps} }, $exp;
    $w->{raw} .= "\x01" . $#{ $w->{exps} } . "\x02";
    $w->{tekst} .= $exp->{tekst};
    return $exp;
}

sub letterlijk {
    my ($tekst) = @_;
    my $w = woord();
    $w->{raw} .= $tekst;
    $w->{tekst} .= $tekst;
}

sub weergave_exp {
    my ($e) = @_;
    return $e->{waarde} if exists $e->{waarde};
    return exists $waarde{ $e->{naam} } ? $waarde{ $e->{naam} } : "";
}

sub weergave {
    my ($w) = @_;
    (my $r = $w->{raw}) =~ s/\x01(\d+)\x02/weergave_exp($w->{exps}[$1])/ge;
    return $r;
}

# De weergave als Claude Code geen enkele waarde kent: alleen een bewaakte of vaste expansie is
# dan niet leeg.
sub weergave_zonder {
    my ($w) = @_;
    (my $r = $w->{raw}) =~ s/\x01(\d+)\x02/$w->{exps}[$1]{waarde} \/\/ ""/ge;
    return $r;
}

sub sluit_woord {
    my $f = woordframe();
    my $w = $f->{woord};
    return unless $w;
    $f->{woord} = undef;

    if ($f->{redir}) {
        $f->{redir} = 0;
        vergeet_en_blind() if $w->{subst};
        return;
    }

    if ($f->{functienaam}) {
        $f->{functienaam} = 0;
        return;
    }

    push @{ $f->{cmd} }, $w;
    $f->{test} = 0 if $w->{raw} eq "]]";
    return unless @{ $f->{cmd} } == 1 && !@{ $w->{exps} };
    $f->{test} = 1 if $w->{raw} eq "[[";

    if ($w->{raw} eq "function") {
        pop @{ $f->{cmd} };
        $f->{functienaam} = 1;
        $functie_gezien = 1;
        vergeet_en_blind();
    } elsif ($sleutelwoord{ $w->{raw} }) {
        $bevroren = 1 if $w->{raw} eq "while" || $w->{raw} eq "until";
        vergeet_en_blind() if $w->{raw} eq "{";
        pop @{ $f->{cmd} };
    }
}

# Een waarde is alleen bekend als elk deel ervan bekend is, zonder `${...}`, substitutie of een
# verwijzing naar de variabele zelf. Alleen het begin telt, en een waarde kan exponentieel groeien.
sub ken_toe {
    my ($w) = @_;
    my $r = weergave($w);
    $r =~ s/^([A-Za-z_]\w*)(\+?)=//s or return;
    my ($naam, $plus) = ($1, $2);
    $r = substr($r, 0, 4096);
    my $bekend = !$w->{subst} && !$w->{array}
        && !grep { !defined $_->{naam} || !exists $waarde{ $_->{naam} } || $_->{naam} eq $naam } @{ $w->{exps} };
    $bekend = 0 if $plus && !exists $waarde{$naam};

    if ($blind && !$blind_vergeten && $bekend) {
        $waarde_blind{$naam} = $plus ? ($waarde_blind{$naam} // "") . $r : $r;
    }

    if ($w->{array}) {
        vergeet();
    } elsif ($bevroren || !$bekend) {
        delete $waarde{$naam};
    } else {
        $waarde{$naam} = substr($plus ? $waarde{$naam} . $r : $r, 0, 4096);
    }
}

sub is_toekenning { return $_[0]{raw} =~ /^[A-Za-z_]\w*\+?=/; }

sub sla_omhulsels_over {
    my ($w) = @_;

    while (@$w && $omhulsel{ $w->[0]{raw} }) {
        my $naam = shift(@$w)->{raw};

        while (@$w && ($w->[0]{raw} =~ /^-/ || ($naam eq "env" && is_toekenning($w->[0])))) {
            my $optie = shift(@$w)->{raw};
            shift @$w if $met_argument{$naam} && $optie =~ $met_argument{$naam} && @$w;
        }

        shift @$w if $naam eq "timeout" && @$w;
    }
}

sub analyseer {
    my @w = @{ $_[0] };
    return unless @w;

    if ($w[0]{raw} =~ /^(for|select)$/) {
        lus();
        delete $waarde{ $w[1]{raw} } if @w > 1;
        return;
    }

    my @toekenningen;
    push @toekenningen, shift @w while @w && is_toekenning($w[0]);

    # `X=1 cmd` zet X alleen in de omgeving van cmd; de expansies van cmd zien de oude waarde.
    if (!@w) {
        ken_toe($_) for @toekenningen;
        return;
    }

    sla_omhulsels_over(\@w);
    return unless @w;
    (my $naam = $w[0]{raw}) =~ s{.*/}{};
    my @args = @w[1 .. $#w];

    if ($naam =~ /^(export|local|declare|typeset|readonly)$/) {
        is_toekenning($_) and ken_toe($_) for @args;
    } elsif ($naam eq "unset") {
        delete $waarde{ $_->{raw} } for @args;
    } elsif ($naam =~ /^(read|mapfile|readarray)$/) {
        delete $waarde{ $_->{raw} } for @args;
    } elsif ($naam eq "rm" || $naam eq "rmdir") {
        controleer_rm_doel($_) for @args;
    } elsif ($naam eq "trap" && @args) {
        # Claude Code leest de tekst van een trap en van `bash -c` als commando.
        push @onderlezingen, $args[0]{tekst};
    } elsif ($naam =~ /^(bash|sh|zsh|dash)$/) {
        for my $k (0 .. $#args - 1) {
            next unless $args[$k]{raw} eq "-c";
            push @onderlezingen, $args[$k + 1]{tekst};
            last;
        }
    }

    vergeet_en_blind() if $naam eq "case" || grep { $_->{subst} } @args;
}

# Gemeten: `/`, `//`, `/*`, `/*.json`, `/?`, `/[a]*`, `/{a,b}` en `/.*` prompten; `/x*`, `/.x`,
# `/.*rc`, `/.*/` en `/.*/*` niet.
sub kan_root_worden { return $_[0] =~ m!^/+(?:\z|[*?\[{]|\.\*\z)!; }

# Het oordeel volgt pas na het hele commando: een onbekende expansie verderop telt ook mee.
sub controleer_rm_doel {
    my ($a) = @_;

    if (!@{ $a->{exps} }) {
        # Bij `*` en `./*` gaat Claude Code na wat er in de huidige map staat.
        push @bevindingen, ["rm-glob", $a->{tekst}] if !$functie_modus && $a->{raw} =~ m{^(?:\./)?\*$};
        return;
    }

    if ($functie_modus) {
        my $t = woordframe()->{type};
        my $in_groep = $t eq "group" || $t eq "subst" || $t eq "backtick";
        $echte_doelen{ $a->{tekst} } = 1;
        push @bevindingen, ["rm-blind", $a->{tekst}] if $in_groep && !$a->{subst} && kan_root_worden(weergave_zonder($a));
        return;
    }

    if ($a->{subst}) {
        push @bevindingen, ["rm-subst", $a->{tekst}];
        return;
    }

    $rm_doelen{ $a->{id} } = 1;
    my @leeg = map { $_->{tekst} } grep { weergave_exp($_) eq "" } @{ $a->{exps} };
    push @rm_kandidaten, { id => $a->{id}, tekst => $a->{tekst}, met => weergave($a), zonder => weergave_zonder($a), leeg => "@leeg" };
}

sub sluit_cmd {
    sluit_woord();
    my $f = woordframe();
    analyseer($f->{cmd});
    $f->{cmd} = [];
}

# Een subshell of substitutie krijgt een eigen kopie van de waarden: wat erin wordt toegekend,
# geldt daarna niet meer.
sub open_scope {
    my ($type, $start, %extra) = @_;
    push @stapel, { %{ frame($type, $start) }, kopie => {%waarde}, vergeten => $vergeten, %extra };
}

# Wat Claude Code binnen een scope vergat, blijft vergeten; een samengesteld commando binnen
# `$(...)` (`;`, newline, `|`, `&`) laat hem daarna alles vergeten en blind lezen.
sub sluit_scope {
    my $f = pop @stapel;
    return $f unless $f->{kopie};
    %waarde = %{ $f->{kopie} };
    %waarde = () if $vergeten != $f->{vergeten};
    vergeet_en_blind() if $f->{samengesteld};
    return $f;
}

sub binnen_substitutie {
    my ($f) = grep { $_->{type} eq "subst" || $_->{type} eq "backtick" } reverse @stapel;
    return $f;
}

sub fragment {
    my ($start) = @_;
    (my $t = substr($s, $start, 90)) =~ s/\s+/ /g;
    return $t;
}

# Leest een gebalanceerd (...)-blok vanaf $p (op de "("), met quotes; geeft de positie erna.
sub gebalanceerd {
    my ($p) = @_;
    my $diepte = 0;

    while ($p < $n) {
        my $c = substr($s, $p, 1);

        if ($c eq "\\") {
            $p += 2;
        } elsif ($c eq "'") {
            my $j = index($s, "'", $p + 1);
            $p = $j < 0 ? $n : $j + 1;
        } elsif ($c eq '"') {
            my $j = $p + 1;
            $j += substr($s, $j, 1) eq "\\" ? 2 : 1 while $j < $n && substr($s, $j, 1) ne '"';
            $p = $j + 1;
        } else {
            $diepte++ if $c eq "(";
            $diepte-- if $c eq ")";
            $p++;
            return $p if $diepte == 0;
        }
    }

    return $n;
}

sub parameter {
    my ($binnen) = @_;
    my %e = (tekst => "\${$binnen}", accolade => 1);
    return { %e, waarde => "0" } if $binnen =~ /^#[A-Za-z_\d@*]/;
    return { %e, waarde => "" } if $binnen =~ /^!/ || $binnen !~ /^([A-Za-z_]\w*|\d+|[@*#?!\$-])(.*)$/s;
    my ($naam, $rest) = ($1, $2);
    my %basis = $naam =~ /^[A-Za-z_]/ ? (%e, naam => $naam) : (%e, waarde => "");
    return { %e, waarde => "x" } if $rest =~ /^:?\?/;

    if ($rest =~ /^:?[-=](.*)$/s) {
        my $standaard = $1;
        return { %e, waarde => "" } if $standaard =~ /[\$`]/;
        $standaard =~ s/["']//g;
        return length $standaard ? { %e, waarde => "x" } : \%basis;
    }

    return { %e, waarde => "" } if $rest =~ /^:?\+/ || $rest =~ /^:[\s\d-]/;
    return \%basis;
}

sub expansie {
    my ($in_dq) = @_;
    my $nx = substr($s, $i + 1, 1);

    if ($nx eq "(") {
        if (substr($s, $i + 2, 1) eq "(") {
            vergeet_en_blind() if $in_dq;
            my $exp = voeg_expansie_toe({ tekst => "\$((...))", waarde => "0" });
            push @stapel, { %{ frame("arith", $i) }, diepte => 0, dollar => 1, exp => $exp, woord => woord() };
            $i += 3;
            return;
        }

        vergeet_en_blind() if $in_dq;
        woord()->{subst} = 1;
        voeg_expansie_toe({ tekst => "\$(...)", waarde => "" });
        open_scope("subst", $i);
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
        if ($binnen =~ /\$\(|`/) {
            woord()->{subst} = 1;
            vergeet_en_blind() if $in_dq;
        }

        voeg_expansie_toe(parameter($binnen));
        $i = $j;
        return;
    }

    if (substr($s, $i + 1) =~ /^([A-Za-z_]\w*)/) {
        voeg_expansie_toe({ tekst => "\$$1", naam => $1 });
        $i += 1 + length $1;
        return;
    }

    if ($nx eq "\$") {
        # Het proces-id is nooit leeg, maar Claude Code kent hem niet.
        voeg_expansie_toe({ tekst => "\$\$", waarde => "1", speciaal => 1 });
        $i += 2;
        return;
    }

    if ($nx =~ /[0-9@*#?!-]/) {
        voeg_expansie_toe({ tekst => "\$$nx", waarde => "", speciaal => 1 });
        $i += 2;
        return;
    }

    if ($nx eq "'") {
        my $j = $i + 2;
        $j += substr($s, $j, 1) eq "\\" ? 2 : 1 while $j < $n && substr($s, $j, 1) ne "'";
        letterlijk(substr($s, $i + 2, $j - $i - 2));
        $i = $j + 1;
        return;
    }

    letterlijk("\$");
    $i++;
}

sub backtick_open {
    my ($in_dq) = @_;
    vergeet_en_blind() if $in_dq;
    woord()->{subst} = 1;
    voeg_expansie_toe({ tekst => "`...`", waarde => "" });
    open_scope("backtick", $i);
    $i++;
}

sub lees_heredocs {
    while (my $h = shift @heredocs) {
        my ($eind, $tabs) = @$h;

        my $begin = $i;

        while ($i < $n) {
            my $j = index($s, "\n", $i);
            $j = $n if $j < 0;
            my $regel = substr($s, $i, $j - $i);
            $regel =~ s/^\t+// if $tabs;
            $i = $j + 1;
            last if $regel eq $eind;
        }

        push @overgeslagen, [$begin, $i];
    }
}

# Een `)` op diepte 0 die niet bij `))` hoort: wat als $((...)) begon, was een subshell.
sub arith_teken {
    my ($f, $c) = @_;

    if ($c eq "(") {
        $f->{diepte}++;
    } elsif ($c eq ")" && $f->{diepte} > 0) {
        $f->{diepte}--;
    } elsif ($c eq ")" && substr($s, $i, 2) eq "))") {
        pop @stapel;
        $i += 2;
        return;
    } elsif ($c eq ")") {
        if ($f->{dollar}) {
            push @bevindingen, ["dubbel-openen", fragment($f->{start})];
            @{ $f->{exp} }{qw(tekst waarde)} = ("\$(...)", "");
            $f->{woord}{subst} = 1;
        }

        pop @stapel;
        open_scope($f->{dollar} ? "subst" : "group", $f->{start});
    }

    $i++;
}

sub dq_teken {
    my ($c) = @_;

    if ($c eq '"') {
        pop @stapel;
        $i++;
    } elsif ($c eq "\\") {
        my $nx = substr($s, $i + 1, 1);
        letterlijk($nx =~ /[\$`"\\]/ ? $nx : ($nx eq "\n" ? "" : "\\$nx"));
        $i += 2;
    } elsif ($c eq "\$") {
        expansie(1);
    } elsif ($c eq "`") {
        backtick_open(1);
    } else {
        letterlijk($c);
        $i++;
    }
}

sub omleiding {
    my ($c) = @_;

    if (substr($s, $i + 1, 1) eq "(") {
        vergeet_en_blind();
        woord()->{subst} = 1;
        voeg_expansie_toe({ tekst => "$c(...)", waarde => "/dev/fd/63" });
        open_scope("proc", $i);
        $i += 2;
        return;
    }

    my $w = woordframe()->{woord};
    woordframe()->{woord} = undef if $w && $w->{raw} =~ /^\d+$/;
    sluit_woord();

    if (substr($s, $i, 3) =~ /^<<[^<]/) {
        $i += 2;
        my $tabs = substr($s, $i, 1) eq "-";
        $i++ if $tabs;
        $i++ while substr($s, $i, 1) =~ /[ \t]/;
        substr($s, $i) =~ /^((?:'[^']*'|"[^"]*"|[^\s;&|<>()])*)/;
        my $eind = $1;
        $i += length $eind;
        $eind =~ s/['"\\]//g;
        push @heredocs, [$eind, $tabs];
        vergeet_en_blind();
        return;
    }

    $i++ while substr($s, $i, 1) =~ /[<>]/;
    $i++ if $c eq ">" && substr($s, $i, 1) eq "|";

    if (substr($s, $i, 1) eq "&") {
        $i++;
        $i++ while substr($s, $i, 1) =~ /[0-9-]/;
    } else {
        woordframe()->{redir} = 1;
    }
}

sub open_haakje {
    my $wf = woordframe();
    my $naam = defined $wf->{woord}
        ? (@{ $wf->{cmd} } ? undef : $wf->{woord}{raw})
        : (@{ $wf->{cmd} } == 1 ? $wf->{cmd}[0]{raw} : undef);

    if (defined $naam && $naam =~ /^[A-Za-z_][\w-]*$/ && substr($s, $i) =~ /^(\(\s*\))/) {
        # Functiedefinitie: de body begint een nieuwe simple command.
        $i += length $1;
        $wf->{woord} = undef;
        $wf->{cmd} = [];
        $wf->{functienaam} = 0;
        $functie_gezien = 1;
        vergeet_en_blind();
    } elsif (defined $wf->{woord} || @{ $wf->{cmd} }) {
        # Array-toekenning, extglob of case-patroon: geen subshell. Wat een array als kale
        # variabele oplevert, is onbekend.
        my $einde = gebalanceerd($i);
        woord()->{array} = 1 if defined $wf->{woord} && $wf->{woord}{raw} =~ /^[A-Za-z_]\w*\+?=$/;
        letterlijk(substr($s, $i, $einde - $i));
        $i = $einde;
    } elsif (substr($s, $i + 1, 1) eq "(") {
        vergeet_en_blind();
        push @stapel, { %{ frame("arith", $i) }, diepte => 0, dollar => 0 };
        $i += 2;
    } else {
        # Een subshell binnen `$(...)` laat Claude Code alleen latere toekenningen vergeten.
        if (binnen_substitutie()) {
            $bevroren = 1;
        } else {
            vergeet_en_blind();
        }

        open_scope("group", $i);
        $i++;
    }
}

sub sluit_haakje {
    my ($t) = @_;
    sluit_cmd();

    if ($t eq "group") {
        sluit_scope();
        my ($subst) = grep { $_->{type} eq "subst" } reverse @stapel;

        # `$( … ( … ))`: Claude Code leest de twee sluithaakjes als het einde van $((...)), ook
        # als er nog een subshell tussen zit.
        if (substr($s, $i + 1, 1) eq ")" && $subst) {
            push @bevindingen, ["dubbel-haakje", fragment($subst->{start})];
        }
    } elsif ($t eq "subst" || $t eq "proc") {
        sluit_scope();
    }

    $i++;
}

sub scheiding {
    sluit_cmd();
    my $f = binnen_substitutie();
    $f->{samengesteld} = 1 if $f;
}

sub lees {
while ($i < $n) {
    my $c = substr($s, $i, 1);
    my $f = $stapel[-1];
    my $t = $f->{type};

    if ($t eq "arith") {
        arith_teken($f, $c);
    } elsif ($t eq "dq") {
        dq_teken($c);
    } elsif ($c eq "\\") {
        my $nx = substr($s, $i + 1, 1);
        letterlijk($nx) unless $nx eq "\n";
        $i += 2;
    } elsif ($c eq "'") {
        my $j = index($s, "'", $i + 1);
        $j = $n if $j < 0;
        letterlijk(substr($s, $i + 1, $j - $i - 1));
        $i = $j + 1;
    } elsif ($c eq '"') {
        woord();
        push @stapel, frame("dq");
        $i++;
    } elsif ($c eq "\$") {
        expansie(0);
    } elsif ($c eq "`") {
        if ($t eq "backtick") {
            sluit_cmd();
            sluit_scope();
            $i++;
        } else {
            backtick_open(0);
        }
    } elsif ($c eq " " || $c eq "\t") {
        sluit_woord();
        $i++;
    } elsif ($c eq "\n") {
        scheiding();
        $i++;
        lees_heredocs();
    } elsif ($c eq "#" && !defined woordframe()->{woord}) {
        my $j = index($s, "\n", $i);
        $j = $n if $j < 0;
        push @overgeslagen, [$i, $j];
        $i = $j;
    } elsif ($c eq ";") {
        scheiding();
        $i++;
    } elsif (($c eq "|" || $c eq "&") && woordframe()->{test}) {
        # `||` en `&&` binnen [[ ... ]] zijn geen commandoscheiding.
        sluit_woord();
        $i++;
    } elsif ($c eq "&" && substr($s, $i + 1, 1) eq ">") {
        sluit_woord();
        woordframe()->{redir} = 1;
        $i += substr($s, $i + 2, 1) eq ">" ? 3 : 2;
    } elsif (substr($s, $i, 2) eq "&&" || substr($s, $i, 2) eq "||") {
        my $of = $c eq "|";
        sluit_cmd();

        if (binnen_substitutie()) {
            $bevroren = 1;
        } elsif ($of) {
            vergeet();
        }

        $i += 2;
    } elsif ($c eq "|" || $c eq "&") {
        # Na een pipe of een `&` kent Claude Code geen enkele toegekende waarde meer.
        if (binnen_substitutie()) {
            scheiding();
        } else {
            sluit_cmd();
            vergeet();
        }

        $i++;
    } elsif ($c eq "<" || $c eq ">") {
        omleiding($c);
    } elsif ($c eq "(") {
        open_haakje();
    } elsif ($c eq ")") {
        sluit_haakje($t);
    } else {
        letterlijk($c);
        $i++;
    }
}

while (@stapel) {
    sluit_cmd() unless $stapel[-1]{type} eq "dq" || $stapel[-1]{type} eq "arith";
    pop @stapel;
}
}

begin();
lees();

# Een onbekende expansie buiten het eigen doel: Claude Code kent voor die rm geen enkele waarde.
# Staat ze buiten elk rm-doel, dan leest hij het commando ook blind.
for my $k (@rm_kandidaten) {
    my $zonder = grep { $_ != $k->{id} } keys %trigger_woorden;
    my $r = $zonder ? $k->{zonder} : $k->{met};
    next unless kan_root_worden($r);
    push @bevindingen, $zonder ? ["rm-blind", $k->{tekst}] : ["rm-leeg", $k->{tekst}, $r, $k->{leeg}];
}

if (grep { !$rm_doelen{$_} } keys %trigger_woorden) {
    $blind = 1;
    %waarde_blind = ();
}

# Met een functie erin geldt alleen de blinde lezing, over het hele commando.
if ($functie_gezien) {
    begin();
    $functie_modus = 1;
    vergeet_en_blind();
    lees();
}

# Leest Claude Code het commando blind (zie boven), dan splitst hij het ook binnen quotes op `;`, `&`,
# `|` en newlines, en ziet hij `echo a; rm -rf "$X"/*` in een string als een rm. Een rm vooraan in
# de string, zonder scheidingsteken ervoor, ziet hij niet; heredoc-inhoud en commentaar slaat hij
# over. Sleutelwoorden en omhulsels voor de rm kijkt hij voorbij.
sub tekst_parameter {
    my ($binnen) = @_;
    return "x" if $binnen =~ /^\w+:?(\?|[-=][^\$])/;
    return $binnen =~ /^([A-Za-z_]\w*)$/ ? $waarde_blind{$1} // "" : "";
}

sub rm_in_segment {
    my @w = split /\s+/, $_[0];
    shift @w while @w && ($sleutelwoord{ $w[0] } || $w[0] =~ /^[A-Za-z_]\w*=/);

    while (@w && $omhulsel{ $w[0] }) {
        my $naam = shift @w;

        while (@w && $w[0] =~ /^-/) {
            my $optie = shift @w;
            shift @w if $met_argument{$naam} && $optie =~ $met_argument{$naam} && @w;
        }

        shift @w if $naam eq "timeout" && @w;
    }

    return () unless @w && $w[0] =~ m{^(?:\S*/)?(?:rm|rmdir)$};
    shift @w;
    return @w;
}

if ($blind) {
    my %al_gemeld = map { $_->[1] => 1 } grep { $_->[0] =~ /^rm-/ } @bevindingen;
    my $tekst = $s;
    substr($tekst, $_->[0], $_->[1] - $_->[0]) = "\n" x ($_->[1] - $_->[0]) for @overgeslagen;

    for my $segment (split /&&|\|\||[;|&\n]/, $tekst) {
        $segment =~ s/^\s+//;

        for my $token (rm_in_segment($segment)) {
            (my $doel = $token) =~ s/["']//g;
            next unless $doel =~ /\$/ && !$al_gemeld{$doel};
            (my $r = $doel) =~ s/\$\{([^}]*)\}/tekst_parameter($1)/ge;
            $r =~ s/\$([A-Za-z_]\w*)/$waarde_blind{$1} \/\/ ""/ge;
            $r =~ s/\$(\w+|[@*#?!-])//g;
            next unless kan_root_worden($r);
            (my $weergave = $segment) =~ s/\s+$//;

            # De sluitquote van de string waar de rm in staat, hoort niet bij de rm.
            for my $q ("'", '"') {
                my $aantal = () = $weergave =~ /\Q$q\E/g;
                $weergave =~ s/\Q$q\E$// if $aantal % 2;
            }

            push @bevindingen, $echte_doelen{$doel} ? ["rm-blind", $doel] : ["rm-tekst", $weergave];
        }
    }
}

# De tekst van een trap of `bash -c` krijgt een eigen lezing, tot drie niveaus diep.
my $diepte = $ENV{FBS_LEZER_DIEPTE} // 0;

if ($diepte < 3) {
    local $ENV{FBS_LEZER_DIEPTE} = $diepte + 1;

    for my $tekst (@onderlezingen) {
        my $pid = open2(my $uit, my $in, $^X, $0);
        print $in $tekst;
        close $in;
        push @bevindingen, map { chomp; [split /\t/] } <$uit>;
        waitpid $pid, 0;
    }
}

my %gezien;

for my $b (@bevindingen) {
    my $regel = join "\t", map { s/[\x00-\x1f\x7f]+/ /gr } @$b;
    print "$regel\n" unless $gezien{$regel}++;
}
