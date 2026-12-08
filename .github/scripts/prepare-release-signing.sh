#!/usr/bin/env bash
# CI only: restore the existing release certificate supplied by protected secrets.
set -euo pipefail

: "${RELEASE_KEYSTORE_BASE64:?Missing protected RELEASE_KEYSTORE_BASE64 secret}"
: "${ORG_GRADLE_PROJECT_RELEASE_KEY_ALIAS:?Missing protected RELEASE_KEY_ALIAS secret}"
: "${ORG_GRADLE_PROJECT_RELEASE_STORE_PASSWORD:?Missing protected RELEASE_STORE_PASSWORD secret}"
: "${ORG_GRADLE_PROJECT_RELEASE_KEY_PASSWORD:?Missing protected RELEASE_KEY_PASSWORD secret}"
: "${RUNNER_TEMP:?RUNNER_TEMP is required}"
: "${GITHUB_ENV:?GITHUB_ENV is required}"

# GITHUB_ENV 只传单行路径；别名和口令由 Gradle step 直接绑定 secrets，避免换行注入。
case "$RUNNER_TEMP" in
    *$'\n'*|*$'\r'*)
        echo '::error::RUNNER_TEMP must be a single line' >&2
        exit 1
        ;;
esac

umask 077
store_file="$RUNNER_TEMP/release-signing.jks"
if ! printf '%s' "$RELEASE_KEYSTORE_BASE64" | base64 --decode > "$store_file"; then
    rm -f "$store_file"
    echo '::error::RELEASE_KEYSTORE_BASE64 is not valid base64' >&2
    exit 1
fi
if [ ! -s "$store_file" ]; then
    rm -f "$store_file"
    echo '::error::Release keystore is empty' >&2
    exit 1
fi
printf 'ORG_GRADLE_PROJECT_RELEASE_STORE_FILE=%s\n' "$store_file" >> "$GITHUB_ENV"
