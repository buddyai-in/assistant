#!/usr/bin/env bash
# CP-P1-04: download the pinned Litestream release archive into the cache and verify it against
# tests/buddyai-storage-conformance/litestream.sha256 (ADR-008 section 3: Linux and macOS only).
# Tests never download; run this once. A checksum mismatch discards the file and fails.
#
# Usage: scripts/fetch-litestream.sh [--all]      (default: only this machine's platform)
# Env:   BUDDYAI_LITESTREAM_CACHE     cache dir (default ~/.cache/buddyai-test/litestream/<version>)
#        BUDDYAI_LITESTREAM_BASE_URL  override of the origin URL (mirror / offline tests)
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
sums="$root/tests/buddyai-storage-conformance/litestream.sha256"
tag="$(sed -n 's/^# release-tag: *//p' "$sums" | head -1)"
version="${tag#v}"
base="${BUDDYAI_LITESTREAM_BASE_URL:-$(sed -n 's/^# origin: *//p' "$sums" | head -1)}"
base="${base%/}"
cache="${BUDDYAI_LITESTREAM_CACHE:-$HOME/.cache/buddyai-test/litestream/$version}"

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1
  else shasum -a 256 "$1" | cut -d' ' -f1; fi
}

case "$(uname -s)" in
  Darwin) os=darwin ;;
  Linux) os=linux ;;
  *) echo "Litestream is not used on this OS (ADR-008 section 3); nothing to fetch" >&2; exit 1 ;;
esac
case "$(uname -m)" in
  arm64|aarch64) arch=arm64 ;;
  *) arch=x86_64 ;;
esac

if [ "${1:-}" = "--all" ]; then
  pattern='litestream-'
else
  pattern="-$os-$arch\\.tar\\.gz"
fi

mkdir -p "$cache"
status=0
found=0
while read -r expected name; do
  case "$expected" in ''|\#*) continue ;; esac
  echo "$name" | grep -Eq -- "$pattern" || continue
  found=1
  target="$cache/$name"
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
    echo "CHECKSUM MISMATCH for $name: expected $expected, got $actual (archive rejected)" >&2
    status=1; continue
  fi
  mv "$tmp" "$target"
  echo "ok (fetched): $name"
done < "$sums"

if [ "$found" = 0 ]; then echo "no pinned archive for $os-$arch in $sums" >&2; status=1; fi
exit $status
