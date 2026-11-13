#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")/.."
mkdir -p backend/build/classes backend/build/test-classes
find backend/src/main/java -name '*.java' > backend/build/sources.txt
javac --release 17 -encoding UTF-8 -d backend/build/classes @backend/build/sources.txt
jar --create --file backend/build/adis-backend.jar --main-class de.adis.ai.Main -C backend/build/classes .
if [ "${1:-}" = "test" ]; then
  find backend/src/test/java -name '*.java' > backend/build/test-sources.txt
  javac --release 17 -encoding UTF-8 -cp backend/build/classes -d backend/build/test-classes @backend/build/test-sources.txt
  java -cp backend/build/classes:backend/build/test-classes de.adis.ai.CoreTests
fi
