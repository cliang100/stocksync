#!/bin/sh
# Netlify forwards /api/* to the backend, so the browser only ever talks to one origin.
set -eu

case "${BACKEND_URL:-}" in
  https://*) ;;
  *) echo "Set BACKEND_URL to the backend's https URL" >&2; exit 1 ;;
esac

cat > dist/_redirects <<REDIRECTS
/api/*  ${BACKEND_URL%/}/:splat  200
REDIRECTS
