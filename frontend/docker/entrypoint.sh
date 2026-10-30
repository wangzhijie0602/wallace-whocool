#!/bin/sh
set -eu
umask 027

if [ "$(id -u)" = 0 ]; then
  mkdir -p /app/log
  chown -R app:app /app/log
  exec su-exec app node /app/server.mjs "$@"
fi

exec node /app/server.mjs "$@"
