#!/bin/bash
set -euo pipefail
R=$(cd "$(dirname "$0")" && pwd)
[[ $(ip -o link show | wc -l) = 1 && $(ip -o link show | awk '{print $2}') = lo: ]]
tooling=${S1_TOOLS_ROOT:?}
classes=$(mktemp -d)
trap 'rm -rf -- "$classes"' EXIT
"$tooling/jdk-21/bin/javac" --release 8 -d "$classes" \
 "$R"/src/s1a/{SessionFence,DurableFence,Deadline,AttemptBudget,CertificateProfile,RamInvitation}.java \
 "$R/test/s1a/AuditTest.java"
export S1_AUDIT_KEY_PASSWORD="$(python3 -c 'import secrets; print(secrets.token_hex(24))')"
"$tooling/jdk-21/bin/keytool" -genkeypair -storetype PKCS12 -keystore "$classes/ephemeral.p12" \
 -storepass:env S1_AUDIT_KEY_PASSWORD -alias fixture -keyalg EC -groupname secp256r1 \
 -validity 1 -dname CN=IsolatedSyntheticFixture
"$tooling/jdk-21/bin/java" -cp "$classes" s1a.AuditTest "$classes/ephemeral.p12"
