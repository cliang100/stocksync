#!/bin/sh
# The browser calls the backend directly (CORS), so the backend sees each visitor's IP for its rate limits.
set -eu

case "${BACKEND_URL:-}" in
  https://*) ;;
  *) echo "Set BACKEND_URL to the backend's https URL" >&2; exit 1 ;;
esac
api=${BACKEND_URL%/}

VITE_API_URL=$api npm run build

# Headers live here rather than in netlify.toml because the CSP has to name the backend.
cat > dist/_headers <<HEADERS
/*
  Content-Security-Policy: default-src 'self'; connect-src 'self' $api; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'
  X-Content-Type-Options: nosniff
  Referrer-Policy: strict-origin-when-cross-origin
HEADERS
