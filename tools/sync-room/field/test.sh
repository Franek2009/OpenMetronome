#!/usr/bin/env bash
set -euo pipefail
out=$(mktemp -d)
javac -d "$out" app/src/syncDev/java/s1a/{LanSubnet,PendingDecision}.java tools/sync-room/field/{SubnetTest,DecisionTest}.java
java -cp "$out" s1a.SubnetTest
for op in disable forget; do
    for target in recover corrupt; do
        dir="$out/$op-$target"
        mkdir "$dir"
        probe() { java -cp "$out" s1a.DecisionTest "$dir" "$op" "$1"; }
        rc=0
        probe close || rc=$?
        [[ $rc == 41 ]]
        if [[ $target == recover ]]; then
            probe error
            rc=0
            probe partial || rc=$?
            [[ $rc == 42 ]]
        fi
        probe "$target"
        echo "PASS $op $target"
    done
done
