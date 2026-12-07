#!/usr/bin/env bash
# Copyright 2024-2026 Wingify Software Pvt. Ltd.
#
# Publish both brand artifacts to Maven Central.
# Create the release tag on master before running CI release.
#
# Usage (CI — called by GitHub Actions):
#   SIGNING_SECRET_KEY=<armored private key> SIGNING_PASSWORD=<passphrase> ./scripts/release.sh
#   CI signs in memory with those env vars. No gpg keyring.
#
# Usage (local dry-run, no deploy):
#   DRY_RUN=1 ./scripts/release.sh
#
# Usage (local deploy): leave SIGNING_SECRET_KEY unset. Maven uses the local gpg signer.

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

POM_BACKUP="${ROOT}/pom.xml.release.bak"
CONSTANTS_FILE="src/main/java/com/wingify/constants/Constants.java"
DRY_RUN="${DRY_RUN:-0}"
GPG_ARGS=()

# CI: armored key + passphrase in env, signed in memory by the bc signer.
# Maven 3.9+ exposes those env vars to the plugin. Local runs keep the gpg signer.
if [ -n "${SIGNING_SECRET_KEY:-}" ] || [ "${GITHUB_ACTIONS:-}" = "true" ]; then
  missing=""
  [ -z "${SIGNING_SECRET_KEY:-}" ] && missing="SIGNING_SECRET_KEY"
  [ -z "${SIGNING_PASSWORD:-}" ] && missing="${missing:+$missing }SIGNING_PASSWORD"
  if [ -n "${missing}" ]; then
    echo "ERROR: Missing required secrets: ${missing}"
    exit 1
  fi
  MVN_VER="$(mvn -version | awk '/Apache Maven/{print $3; exit}')"
  MVN_MAJOR="${MVN_VER%%.*}"
  MVN_MINOR="${MVN_VER#*.}"
  MVN_MINOR="${MVN_MINOR%%.*}"
  if [ "${MVN_MAJOR}" -lt 3 ] || { [ "${MVN_MAJOR}" -eq 3 ] && [ "${MVN_MINOR}" -lt 9 ]; }; then
    echo "ERROR: In-memory GPG signing needs Maven 3.9 or newer (found ${MVN_VER})."
    exit 1
  fi
  GPG_ARGS=(-Dgpg.signer=bc -Dgpg.keyEnvName=SIGNING_SECRET_KEY -Dgpg.passphraseEnvName=SIGNING_PASSWORD)
fi

restore_pom() {
  if [ -f "${POM_BACKUP}" ]; then
    mv -f "${POM_BACKUP}" "${ROOT}/pom.xml"
    echo "=== Restored pom.xml ==="
  fi
}
trap restore_pom EXIT

VERSION=$(mvn help:evaluate -Dexpression=project.version -q -DforceStdout)

echo "=== Version: ${VERSION} (expected tag: v${VERSION}) ==="

if [[ "${VERSION}" == *-SNAPSHOT ]]; then
  echo "ERROR: Refusing to release SNAPSHOT version ${VERSION}"
  exit 1
fi

CODE_VERSION=$(sed -n 's/.*SDK_VERSION = "\([^"]*\)".*/\1/p' "${CONSTANTS_FILE}")
if [ "${CODE_VERSION}" != "${VERSION}" ]; then
  echo "ERROR: Version mismatch: pom.xml=${VERSION} ${CONSTANTS_FILE}=${CODE_VERSION}"
  exit 1
fi

apply_vwo_coordinates() {
  python3 - <<'PY'
from pathlib import Path

path = Path("pom.xml")
text = path.read_text()
replacements = [
    ("<groupId>com.wingify.sdk</groupId>", "<groupId>com.vwo.sdk</groupId>"),
    ("<artifactId>wingify-fme-java-sdk</artifactId>", "<artifactId>vwo-fme-java-sdk</artifactId>"),
    ("<name>Wingify FME Java SDK</name>", "<name>VWO FME Java SDK</name>"),
    (
        "<description>Wingify Feature Management and Experimentation SDK for Java</description>",
        "<description>VWO Feature Management and Experimentation SDK for Java</description>",
    ),
    ("wingify/wingify-fme-java-sdk", "wingify/vwo-fme-java-sdk"),
]
for old, new in replacements:
    if old not in text:
        raise SystemExit(f"ERROR: expected POM text not found: {old}")
    text = text.replace(old, new)
path.write_text(text)
PY

  grep -q "<groupId>com.vwo.sdk</groupId>" pom.xml \
    && grep -q "<artifactId>vwo-fme-java-sdk</artifactId>" pom.xml \
    || {
      echo "ERROR: Failed to apply VWO Maven coordinates"
      exit 1
    }
}

deploy_brand() {
  local brand="$1"
  echo "=== Deploying ${brand} to Maven Central ==="

  if [ "${brand}" = "vwo" ]; then
    cp pom.xml "${POM_BACKUP}"
    apply_vwo_coordinates
  fi

  if [ "${DRY_RUN}" = "1" ]; then
    echo "=== DRY_RUN: skipping mvn deploy for ${brand} ==="
    echo "Would run: mvn clean deploy -P release -DskipTests${GPG_ARGS:+ ${GPG_ARGS[*]}}"
    mvn help:evaluate -Dexpression=project.groupId -q -DforceStdout
    mvn help:evaluate -Dexpression=project.artifactId -q -DforceStdout
  else
    if [ "${#GPG_ARGS[@]}" -eq 0 ]; then
      mvn clean deploy -P release -DskipTests
    else
      mvn clean deploy -P release -DskipTests "${GPG_ARGS[@]}"
    fi
  fi

  if [ "${brand}" = "vwo" ]; then
    restore_pom
    trap restore_pom EXIT
  fi
}

# Wingify first, then VWO.
# If VWO deploy fails, Wingify may already be on Central — retry VWO only; do not bump version.
deploy_brand "wingify"
deploy_brand "vwo"

echo "=== Release ${VERSION} done ==="