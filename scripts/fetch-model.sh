#!/usr/bin/env bash
# CP-P1-03 (ADR-006 section 5): download the pinned embedding model (multilingual-e5-small, fp32 ONNX) and its
# tokenizer.json into the cache and verify each file against core/buddyai-core-memory/embedding-model.sha256.
# Tests and the loader never download; run this once. A checksum mismatch discards the file and fails.
#
# Usage: scripts/fetch-model.sh [--tokenizer-only]   (the model is about 470 MB; tests need only the tokenizer)
# Env:   BUDDYAI_MODEL_CACHE     cache dir (default ~/.cache/buddyai-test/embedding-model/<revision>)
#        BUDDYAI_MODEL_BASE_URL  override of the origin URL (mirror / offline tests)
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
sums="$root/core/buddyai-core-memory/embedding-model.sha256"
revision="$(sed -n 's/^# revision: *//p' "$sums" | head -1)"
base="${BUDDYAI_MODEL_BASE_URL:-$(sed -n 's/^# origin: *//p' "$sums" | head -1)}"
base="${base%/}"
cache="${BUDDYAI_MODEL_CACHE:-$HOME/.cache/buddyai-test/embedding-model/$revision}"

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1
  else shasum -a 256 "$1" | cut -d' ' -f1; fi
}

status=0
while read -r expected name; do
  case "$expected" in ''|\#*) continue ;; esac
  if [ "${1:-}" = "--tokenizer-only" ] && [ "$name" != "tokenizer.json" ]; then continue; fi
  target="$cache/$name"
  mkdir -p "$(dirname "$target")"
  if [ -f "$target" ] && [ "$(sha256_of "$target")" = "$expected" ]; then
    echo "ok (cached): $name"
    continue
  fi
  tmp="$(mktemp "$cache/download.XXXXXX")"
  if ! curl --fail --silent --show-error --location --retry 3 --output "$tmp" "$base/$name"; then
    rm -f "$tmp"; echo "download failed: $base/$name" >&2; status=1; continue
  fi
  actual="$(sha256_of "$tmp")"
  if [ "$actual" != "$expected" ]; then
    rm -f "$tmp"
    echo "CHECKSUM MISMATCH for $name: expected $expected, got $actual (file rejected)" >&2
    status=1; continue
  fi
  mv "$tmp" "$target"
  echo "ok (fetched): $name"
done < "$sums"
exit $status
