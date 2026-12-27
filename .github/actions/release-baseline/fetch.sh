#!/usr/bin/env bash
set -euo pipefail

[[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-(beta|rc)\.[0-9]+)?$ ]]
[[ "$EXPECTED_SHA256" =~ ^[0-9a-f]{64}$ ]]
name="OpenMetronome-$VERSION.apk"
apk="baseline/$name"

matches() {
    [[ -f "$1" && ! -L "$1" ]] && printf '%s  %s\n' "$EXPECTED_SHA256" "$1" | sha256sum --check
}

if matches "$apk"; then exit 0; fi

# Never leave a partial or unverified download at the path saved by actions/cache.
mkdir -p baseline
tmp=$(mktemp baseline/download.XXXXXXXX)
trap 'rm -f -- "$tmp"' EXIT
gh release download "v$VERSION" --repo Franek2009/OpenMetronome --pattern "$name" --output - > "$tmp"
matches "$tmp"
mv -fT -- "$tmp" "$apk"
