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

VERSION=1.8.0
SHA256=b6cd3c359d6b9f5ee8af6699fb8e0e87606cbbff644954fbe79fd8f4b68da6f7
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

# Turns TLC's counterexample into one line per step that shows only what changed.
readable() {
    awk '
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
            if (!(name in last) || last[name] != line) changed = changed (changed == "" ? "" : ", ") line
            last[name] = line; next
        }
        /^[0-9]+ states generated/ { flush(); exit }
        function flush() {
            if (pending) printf "%3s  %-26s %s\n", step, action, changed
            pending = 0; changed = ""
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
        echo "ALIAS Short"
    } > "$cfg"
    # One worker finds the same shortest counterexample every time.
    [ "$expected" = pass ] || workers=1
    java "-Xmx$HEAP" -XX:+UseParallelGC -cp "$JAR" tlc2.TLC -workers "$workers" -lncheck final \
        -noGenerateSpecTE -metadir ".out/$name.states" -config "$cfg" Activation.tla > "$log" 2>&1 || code=$?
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

SAFE_EFFECTS="S3Effect Final"

echo "-- The code. The server may stop and restart, but is never late"
for size in 2-of-3 1-of-2 2-of-2 week; do
    check "code-$size-safety" $size code FALSE Safety pass "TypeOK S1 S2 S3 TimeToCancel" "$SAFE_EFFECTS"
    check "code-$size-progress" $size code FALSE Spec pass "" S4
done

echo "-- The code. The server may also be down for any time (S2Core instead of S2)"
for size in 2-of-3 1-of-2 2-of-2 week; do
    check "late-$size-safety" $size code TRUE Safety pass "TypeOK S1 S2Core S3" "$SAFE_EFFECTS"
    check "late-$size-progress" $size code TRUE Spec pass "" S4
done

echo "-- Findings: what the code does NOT guarantee (a counterexample is expected)"
SAVE_AS=finding-1-missing-notice            check finding-late-S2b 2-of-3 code TRUE Safety fail S2b ""
SAVE_AS=finding-1-no-time-to-cancel         check finding-late-TimeToCancel 2-of-3 code TRUE Safety fail TimeToCancel ""
SAVE_AS=finding-2-short-window              check finding-late-S2a 2-of-3 code TRUE Safety fail S2a ""
SAVE_AS=finding-3-final-window-unheard      check finding-late-FinalWindowHeard 2-of-3 code TRUE Safety fail FinalWindowHeard ""
SAVE_AS=finding-4-no-progress-without-keys  check finding-S4WithoutNewKeys 2-of-3 code FALSE Spec fail "" S4WithoutNewKeys

echo "-- A proposed change that closes findings 1 and 2"
check fixed-2-of-3-safety 2-of-3 fixed TRUE Safety pass "TypeOK S1 S2 S3 TimeToCancel" "$SAFE_EFFECTS"
check fixed-2-of-3-progress 2-of-3 fixed TRUE Spec pass "" S4

echo "-- Reachability: these false statements must be refuted"
for statement in NeverReleased NeverPaused NeverReleasedAfterCancellation NeverUncounted; do
    check "reach-$statement" 2-of-3 code FALSE Safety fail $statement ""
done
for statement in NeverCancelledWaiting NeverReleasedAfterPause NeverStoppedForTooFew NeverSkipped; do
    check "reach-$statement" 2-of-3 code FALSE Safety fail "" $statement
done

# broken NUMBER VARIANT S1 S2 S3 S4: every property is checked on its own.
broken() {
    local number=$1 variant=$2 property expected
    shift 2
    for property in S1 S2 S3 S4; do
        expected=$1
        shift
        if [ $property = S4 ]; then
            SAVE_AS="broken-$number-$variant-$property" \
                check "broken-$number-$variant-$property" 2-of-3 "$variant" FALSE Spec "$expected" "" S4
        else
            SAVE_AS="broken-$number-$variant-$property" \
                check "broken-$number-$variant-$property" 2-of-3 "$variant" FALSE Safety "$expected" $property ""
        fi
    done
}

echo "-- Broken variants: exactly the named properties must fail"
#      variant       S1   S2   S3   S4
broken 1 quorum      fail pass pass pass
broken 2 kept        fail pass fail pass
broken 3 undelivered pass fail pass pass
broken 4 nopause     pass fail pass pass
broken 5 stale-timer pass pass fail pass
broken 6 lost-event  pass pass pass fail
broken 7 baseline    fail fail pass pass
broken 8 stale-id    fail pass fail pass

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
