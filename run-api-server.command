#!/bin/sh
set -eu

cd "$(dirname "$0")"

if [ ! -f .env.local ]; then
    printf '%s\n' "Не найден .env.local с параметрами подключения к PostgreSQL."
    exit 1
fi

while IFS='=' read -r name value || [ -n "${name:-}" ]; do
    case "$name" in
        ''|\#*) continue ;;
        PSYCHTEST_DB_URL|PSYCHTEST_DB_USER|PSYCHTEST_DB_PASSWORD|PSYCHTEST_API_PORT)
            export "$name=$value"
            ;;
        PSYCHTEST_API_BASE_URL)
            ;;
        *)
            printf 'Неизвестный параметр в .env.local: %s\n' "$name" >&2
            exit 1
            ;;
    esac
done < .env.local

if [ -z "${PSYCHTEST_DB_URL:-}" ] || [ -z "${PSYCHTEST_DB_USER:-}" ]; then
    printf '%s\n' "Для API необходимы PSYCHTEST_DB_URL и PSYCHTEST_DB_USER." >&2
    exit 1
fi

classpath_file=$(mktemp "${TMPDIR:-/tmp}/psychtest-api-classpath.XXXXXX")
trap 'rm -f "$classpath_file"' EXIT HUP INT TERM

mvn -q compile dependency:build-classpath "-Dmdep.outputFile=$classpath_file"
classpath=$(cat "$classpath_file")
java -cp "target/classes:$classpath" ru.psychtest.api.RemoteApiServerMain
