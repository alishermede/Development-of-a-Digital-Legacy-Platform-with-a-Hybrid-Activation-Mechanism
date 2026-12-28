#!/usr/bin/env bash
# Checks the TLA+ model of the activation process with TLC (README.md).
#
#   run.sh                 all checks; exit code 0 only if every result is the expected one
#   run.sh --save          also rewrites the committed counterexamples/
#   run.sh <text>          only the checks whose name contains the text
#
# Needs Java 11+ and curl. The tools are downloaded once into .tools/ and their hash is checked.
# TLA_WORKERS (default 4) and TLA_HEAP (default 700m) limit TLC.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"

VERSION=1.7.4
SHA256=936a262061c914694dfd669a543be24573c45d5aa0ff20a8b96b23d01e050e88
JAR=.tools/tla2tools-$VERSION.jar
WORKERS=${TLA_WORKERS:-4}
HEAP=${TLA_HEAP:-700m}

save=no only=
for argument in "$@"; do
    case $argument in
        --save) save=yes ;;
        *) only=$argument ;;
    esac
done

mkdir -p .tools .out
if [ ! -f "$JAR" ]; then
    curl -fsSL -o "$JAR.part" "https://github.com/tlaplus/tlaplus/releases/download/v$VERSION/tla2tools.jar"
    mv "$JAR.part" "$JAR"
fi
echo "$SHA256 *$JAR" | sha256sum --check --quiet - || { echo "$JAR has a wrong SHA-256" >&2; exit 2; }

failures=0 checks=0
printf '%-44s %-9s %9s %9s %5s %5s\n' CHECK RESULT STATES DISTINCT DEPTH TIME

# The variables that a printed counterexample shows, in this order.
SHOWN="state stage due left up picked conf person started reported paused endsIn oldKeys settled recipient full given waited stopped flaws"

# Turns TLC's counterexample into one line per step that shows only what changed.
readable() {
    awk -v shown="$SHOWN" '
        BEGIN { count = split(shown, order, " ") }
        /^State [0-9]+: / || /^[0-9]+: / {
            flush(); action = $0
            if (match(action, /<[A-Za-z]+/)) action = substr(action, RSTART + 1, RLENGTH - 1)
            else if (action ~ /Stuttering/) action = "(nothing happens any more)"
            step = $0; sub(/^State /, "", step); sub(/:.*/, "", step); pending = 1; next
        }
        /^Back to state/ {
            flush(); back = $0; sub(/^Back to state */, "", back); sub(/^: */, "", back)
            print "    then from step " substr(back, 1, index(back ":", ":") - 1) " again, for ever"; next
        }
        pending && /^\/\\ / {
            line = substr($0, 4); name = line; sub(/ = .*/, "", name)
            now[name] = line; next
        }
        /^[0-9]+ states generated/ { flush(); exit }
        function flush(  i, name, changed) {
            if (!pending) return
            for (i = 1; i <= count; i++) {
                name = order[i]
                if (now[name] != last[name]) changed = changed (changed == "" ? "" : ", ") now[name]
                last[name] = now[name]
            }
            printf "%3s  %-26s %s\n", step, action, changed
            pending = 0
        }
        END { flush() }' "$1"
}

# check NAME SIZE VARIANT LATE SPEC pass|fail "INVARIANTS" "PROPERTIES"
# "fail" means: TLC must find a counterexample, so give exactly one invariant or property.
check() {
    local name=$1 size=$2 variant=$3 late=$4 spec=$5 expected=$6 invariants=$7 properties=$8
    case $name in *"$only"*) ;; *) return 0 ;; esac
    checks=$((checks + 1))
    local cfg=.out/$name.cfg log=.out/$name.log workers=$WORKERS code=0 result=ERROR
    {
        cat "sizes/$size.cfg"
        printf '    LateServer = %s\n    Variant = "%s"\nSPECIFICATION %s\n' "$late" "$variant" "$spec"
        [ -z "$invariants" ] || printf 'INVARIANTS %s\n' "$invariants"
        [ -z "$properties" ] || printf 'PROPERTIES %s\n' "$properties"
    } > "$cfg"
    # One worker finds the same shortest counterexample every time.
    [ "$expected" = pass ] || workers=1
    java "-Xmx$HEAP" -XX:+UseParallelGC -cp "$JAR" tlc2.TLC -workers "$workers" -lncheck final \
        -metadir ".out/$name.states" -config "$cfg" Activation.tla > "$log" 2>&1 || code=$?
    rm -rf ".out/$name.states"
    # TLC: 0 = no error and the whole state space was searched; 12 = safety, 13 = liveness violated.
    if [ $code = 0 ] && grep -q "Model checking completed. No error" "$log" \
            && grep -q " 0 states left on queue" "$log"; then
        result=pass
    elif [ $code = 12 ] || [ $code = 13 ]; then
        result=fail
        { echo "$name: size $size, variant $variant, late server $late; violated: $invariants$properties"
          echo; readable "$log"; } > ".out/$name.trace.txt"
    fi
    local verdict=$result
    if [ "$result" != "$expected" ]; then
        verdict="$result!"
        failures=$((failures + 1))
        { echo "Unexpected result of $name (expected $expected):"; tail -n 60 "$log"; } >&2
    elif [ "$expected" = fail ] && [ $save = yes ] && [ -n "${SAVE_AS:-}" ]; then
        mkdir -p counterexamples
        cp ".out/$name.trace.txt" "counterexamples/$SAVE_AS.txt"
    fi
    awk -v name="$name" -v verdict="$verdict" '
        /^[0-9]+ states generated, / { states = $1; distinct = $4 }
        /depth of the complete state graph/ { depth = $NF; sub(/\.$/, "", depth) }
        /^Finished in/ { time = $3 }
        END { printf "%-44s %-9s %9s %9s %5s %5s\n", name, verdict, states, distinct, depth, time }' "$log"
}

SAFE="TypeOK S1 S2 S3 NoLateDecision TimeToCancel"
SAFE_EFFECTS="S3Effect Final FinalAtCheckInTime"

echo "-- The code. The server may stop and restart, but runs when an event is due"
for size in 2-of-3 1-of-2 2-of-2 week; do
    check "code-$size-safety" $size code FALSE Safety pass "$SAFE" "$SAFE_EFFECTS"
    check "code-$size-progress" $size code FALSE Spec pass "" S4
    check "code-$size-report-ends" $size code FALSE ServerSpec pass "" S5
done

echo "-- The code. The server may be down for any time"
for size in 2-of-3 1-of-2 2-of-2 week; do
    check "late-$size-safety" $size code TRUE Safety pass "$SAFE" "$SAFE_EFFECTS"
    check "late-$size-progress" $size code TRUE Spec pass "" S4
    check "late-$size-report-ends" $size code TRUE ServerSpec pass "" S5
done

echo "-- The code before the rules for late events (findings 1 to 3)"
check before-S1 2-of-3 before-fix TRUE Safety pass S1 ""
SAVE_AS=finding-1-missing-notice     check before-S2b 2-of-3 before-fix TRUE Safety fail S2b ""
SAVE_AS=finding-1-no-time-to-cancel  check before-TimeToCancel 2-of-3 before-fix TRUE Safety fail TimeToCancel ""
SAVE_AS=finding-2-short-window       check before-S2a 2-of-3 before-fix TRUE Safety fail S2a ""
SAVE_AS=finding-3-late-decision      check before-NoLateDecision 2-of-3 before-fix TRUE Safety fail NoLateDecision ""
check before-S2Core 2-of-3 before-fix TRUE Safety pass S2Core ""
check before-S3 2-of-3 before-fix TRUE Safety pass S3 "S3Effect Final"
check before-S4 2-of-3 before-fix TRUE Spec pass "" S4

echo "-- Each rule for late events is needed: without it one property fails"
check late-notice-S2 2-of-3 late-notice TRUE Safety fail S2 ""
check late-step-S2 2-of-3 late-step TRUE Safety fail S2 ""
check late-end-NoLateDecision 2-of-3 late-end TRUE Safety fail NoLateDecision ""
check late-final-NoLateDecision 2-of-3 late-final TRUE Safety fail NoLateDecision ""
check late-night-FinalAtCheckInTime 2-of-3 late-night TRUE Safety fail "" FinalAtCheckInTime
check late-night-safety 2-of-3 late-night TRUE Safety pass "$SAFE" "S3Effect Final"

echo "-- Limits of the code: a counterexample is expected"
SAVE_AS=limit-final-window-unheard     check limit-FinalWindowHeard 2-of-3 code TRUE Safety fail FinalWindowHeard ""
SAVE_AS=limit-last-day-unheard         check limit-LastDayHeard 2-of-3 code TRUE Safety fail LastDayHeard ""
check limit-same-rules 1-of-2 observed TRUE Safety pass "$SAFE" "$SAFE_EFFECTS"
SAVE_AS=limit-no-time-to-act           check limit-ChanceAtAll 1-of-2 observed TRUE Safety fail ChanceAtAll ""
SAVE_AS=limit-week-no-time-to-cancel   check limit-ChanceToCancel week observed TRUE Safety fail ChanceToCancel ""
SAVE_AS=limit-no-progress-without-keys check limit-S4WithoutNewKeys 2-of-3 code FALSE Spec fail "" S4WithoutNewKeys
SAVE_AS=limit-no-recipient-key         check limit-S4WithoutRecipient 2-of-3 code FALSE Spec fail "" S4WithoutRecipient
SAVE_AS=limit-report-every-day         check limit-S4LateConfirmations 2-of-3 code FALSE WeakSpec fail "" S4

echo "-- Reachability: these false statements must be refuted"
for statement in NeverReleased NeverPaused NeverReleasedAfterCancellation NeverUncounted \
        NeverReleasedAfterReport NeverReleasedAfterSilence; do
    check "reach-$statement" 2-of-3 code FALSE Safety fail $statement ""
done
for statement in NeverCancelledWaiting NeverReleasedAfterPause NeverStoppedForTooFew NeverSkipped \
        NeverReportEnded NeverReportStopped; do
    check "reach-$statement" 2-of-3 code FALSE Safety fail "" $statement
done

# broken NUMBER VARIANT S1 S2 S3 S4 S5: every property is checked on its own.
broken() {
    local number=$1 variant=$2 property expected
    shift 2
    for property in S1 S2 S3 S4 S5; do
        expected=$1
        shift
        if [ $property = S5 ]; then
            SAVE_AS="broken-$number-$variant-$property" \
                check "broken-$number-$variant-$property" 2-of-3 "$variant" FALSE ServerSpec "$expected" "" S5
        elif [ $property = S4 ]; then
            SAVE_AS="broken-$number-$variant-$property" \
                check "broken-$number-$variant-$property" 2-of-3 "$variant" FALSE Spec "$expected" "" S4
        else
            SAVE_AS="broken-$number-$variant-$property" \
                check "broken-$number-$variant-$property" 2-of-3 "$variant" FALSE Safety "$expected" $property ""
        fi
    done
}

echo "-- Broken variants: exactly the named properties must fail"
#      variant         S1   S2   S3   S4   S5
broken 1 quorum        fail pass pass pass pass
broken 2 kept          fail pass fail pass pass
broken 3 undelivered   pass fail pass pass pass
broken 4 nopause       pass fail pass pass pass
broken 5 stale-timer   fail fail fail pass pass
broken 6 lost-event    pass pass pass fail fail
broken 7 baseline      fail fail pass pass pass
broken 8 stale-id      fail pass fail pass pass
broken 9 early         pass pass fail pass pass
broken 10 no-cancel    pass pass fail pass pass
broken 11 report-counts fail pass fail pass pass
broken 12 report-stays pass pass pass pass fail
broken 13 report-rekey pass pass fail pass pass

echo
if [ $checks = 0 ]; then
    echo "No check has this name: $only" >&2
    exit 2
fi
if [ $failures != 0 ]; then
    echo "$failures of $checks checks did not give the expected result (marked with !); see $(pwd)/.out" >&2
    exit 1
fi
echo "All $checks checks gave the expected result."
