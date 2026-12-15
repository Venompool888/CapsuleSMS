#!/bin/zsh
set -euo pipefail

KEYCHAIN_SERVICE="CapsuleSMS Release Signing"
KEYCHAIN_ACCOUNT="release"
DEFAULT_KEYSTORE_PATH="$HOME/Library/Application Support/CapsuleSMS/signing/release.jks"

export CAPSULE_SMS_KEYSTORE_PATH="${CAPSULE_SMS_KEYSTORE_PATH:-$DEFAULT_KEYSTORE_PATH}"
export CAPSULE_SMS_KEY_ALIAS="${CAPSULE_SMS_KEY_ALIAS:-capsulesms}"

if [[ ! -f "$CAPSULE_SMS_KEYSTORE_PATH" ]]; then
  print -u2 "Release keystore not found: $CAPSULE_SMS_KEYSTORE_PATH"
  exit 2
fi

cleanup_secrets() {
  unset signing_password CAPSULE_SMS_KEYSTORE_PASSWORD CAPSULE_SMS_KEY_PASSWORD
}
trap cleanup_secrets EXIT

signing_password="$(security find-generic-password \
  -s "$KEYCHAIN_SERVICE" \
  -a "$KEYCHAIN_ACCOUNT" \
  -w)"
export CAPSULE_SMS_KEYSTORE_PASSWORD="$signing_password"
export CAPSULE_SMS_KEY_PASSWORD="$signing_password"

if [[ -z "${ANDROID_HOME:-}" && -d "$HOME/Library/Android/sdk" ]]; then
  export ANDROID_HOME="$HOME/Library/Android/sdk"
fi

if [[ -z "${JAVA_HOME:-}" ]]; then
  if [[ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]]; then
    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  elif command -v /usr/libexec/java_home >/dev/null 2>&1; then
    export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
  fi
fi

./gradlew --no-daemon testDebugUnitTest lintDebug assembleRelease

cleanup_secrets
