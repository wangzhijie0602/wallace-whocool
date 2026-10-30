#!/bin/sh
set -eu
umask 027

# Docker 新建的宿主机绑定目录通常属于 root，先初始化，再降权运行 JVM。
if [ "$(id -u)" = 0 ]; then
  mkdir -p /app/log /app/data
  chown -R app:app /app/log /app/data
  exec gosu app java -jar /app/app.jar "$@"
fi

exec java -jar /app/app.jar "$@"
