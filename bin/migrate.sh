#!/usr/bin/env bash
# Runs the migration in a container, for a machine with Docker but no Java:
#   bin/migrate.sh propose
#   bin/migrate.sh try
# Build first: ./gradlew bootJar. Settings come from migrate.env next to this script (see migrate.env.example).
# DOCKER_NETWORK joins the container to that Docker network (default: bridge), to reach Keycloak and Nyuppsättning on
# the same host by their container names (staging, where Cloudflare Access is in front of every hostname; see README):
#   DOCKER_NETWORK=fgv-staging bin/migrate.sh try
set -euo pipefail

here="$(cd "$(dirname "$0")/.." && pwd)"

exec docker run --rm -i \
  --network "${DOCKER_NETWORK:-bridge}" \
  --user "$(id -u):$(id -g)" \
  --env-file "$here/bin/migrate.env" \
  -e WORK_ROOT=/repo/work \
  -e GUIDE_DOCX="/repo/${GUIDE_DOCX:-FGV_JK_Nyuppsättningsguide_v5.docx}" \
  -v "$here:/repo" \
  eclipse-temurin:25-jre \
  java -jar /repo/build/libs/fgv-revival-migration-1.0.0.jar "$@"
