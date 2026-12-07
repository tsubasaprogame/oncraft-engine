#!/usr/bin/env bash
# Regenerates committed Kotlin/Java and Rust sources from the v2 proto.
# Requires a checksum-verified protoc 25.5 (or compatible 3.25.x).
set -euo pipefail

SCHEMA_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROTO_ROOT="$SCHEMA_ROOT/proto"
PROTO_FILE="$PROTO_ROOT/oncraft/render/v2/render_contract.proto"
GEN_KOTLIN="$SCHEMA_ROOT/generated/kotlin"
GEN_RUST="$SCHEMA_ROOT/generated/rust"

if [[ -z "${PROTOC:-}" ]]; then
  echo "PROTOC is not set. Point it at a verified protoc 25.5 binary." >&2
  exit 1
fi

"$PROTOC" --version

mkdir -p "$GEN_KOTLIN" "$GEN_RUST"
# Remove only generated Kotlin/Java so deleted messages do not leave stale files.
rm -rf "$GEN_KOTLIN/org/oncraft/render/schema/v2"

"$PROTOC" \
  --kotlin_out="$GEN_KOTLIN" \
  --java_out="$GEN_KOTLIN" \
  -I "$PROTO_ROOT" \
  "$PROTO_FILE"

PROTOC="$PROTOC" cargo run --manifest-path "$SCHEMA_ROOT/codegen/Cargo.toml"

echo "Regenerated Kotlin/Java in $GEN_KOTLIN"
echo "Regenerated Rust in $GEN_RUST"
