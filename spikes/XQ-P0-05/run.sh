#!/usr/bin/env bash
# Usage: ./run.sh test | ./run.sh bench [frames] [sttMs] [ttsMs]
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 25)}"
rm -rf target && mkdir -p target/classes
"$JAVA_HOME/bin/javac" -d target/classes $(find src -name '*.java')
case "${1:-test}" in
  test) "$JAVA_HOME/bin/java" -cp target/classes spike.Tests ;;
  bench) shift; "$JAVA_HOME/bin/java" -cp target/classes spike.Harness "$@" ;;
esac
