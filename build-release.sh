#!/bin/sh
# Builds the release: one self-contained jar to send to anyone with Java 21 or newer.
# Uses the Maven Wrapper, so Maven itself does not need to be installed.
set -e
cd "$(dirname "$0")"
./mvnw -q clean package
echo
echo "Release ready: $(pwd)/target/RankedScraper.jar"
