#!/usr/bin/env bash
# Run ./gradlew, retrying the whole command when it fails.
#
# Maven Central answers bursts of downloads with 429 Too Many Requests, and CI runners share its rate limits.
# Gradle retries a single download (see gradle.properties), but a resolution that keeps getting 429s still fails the
# build. Running the command again after a pause lets the limit reset.
#
# Usage: .github/scripts/gradlew-retry.sh <gradle arguments>
set -u

attempts=4
for attempt in $(seq 1 "$attempts"); do
	./gradlew "$@" && exit 0
	status=$?
	if [ "$attempt" -lt "$attempts" ]; then
		wait=$(( attempt * 60 ))
		echo "::warning::./gradlew $* failed (exit $status), attempt $attempt of $attempts. Retrying in ${wait}s."
		sleep "$wait"
	fi
done
echo "::error::./gradlew $* failed after $attempts attempts."
exit 1
