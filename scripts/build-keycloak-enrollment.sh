#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
KC="${1:-$ROOT/.local/keycloak-26.8.2}"
EXT="$ROOT/infra/keycloak/enrollment"
mkdir -p "$EXT/target/classes" "$KC/providers"
javac --release 21 -cp "$KC/lib/lib/main/*" -d "$EXT/target/classes" "$EXT"/src/main/java/com/pms/keycloak/*.java
cp -R "$EXT/src/main/resources/." "$EXT/target/classes/"
jar --create --file "$EXT/target/authenticator-enrollment.jar" -C "$EXT/target/classes" .
cp "$EXT/target/authenticator-enrollment.jar" "$KC/providers/"
