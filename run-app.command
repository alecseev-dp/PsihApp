#!/bin/sh
set -eu

cd "$(dirname "$0")"

if [ ! -f .env.local ]; then
    printf '%s\n' "Не найден .env.local. Создайте его командой:"
    printf '%s\n' "  cp .env.local.example .env.local"
    printf '%s\n' "Затем укажите в .env.local параметры подключения к PostgreSQL."
    exit 1
fi

while IFS='=' read -r name value || [ -n "${name:-}" ]; do
    case "$name" in
        ''|\#*) continue ;;
        PSYCHTEST_DB_URL|PSYCHTEST_DB_USER|PSYCHTEST_DB_PASSWORD|PSYCHTEST_API_BASE_URL|PSYCHTEST_API_PORT)
            export "$name=$value"
            ;;
        *)
            printf 'Неизвестный параметр в .env.local: %s\n' "$name" >&2
            exit 1
            ;;
    esac
done < .env.local

if { [ -n "${PSYCHTEST_DB_URL:-}" ] && [ -z "${PSYCHTEST_DB_USER:-}" ]; } \
    || { [ -z "${PSYCHTEST_DB_URL:-}" ] && [ -n "${PSYCHTEST_DB_USER:-}" ]; }; then
    printf '%s\n' "Для входа сотрудника задайте одновременно PSYCHTEST_DB_URL и PSYCHTEST_DB_USER." >&2
    exit 1
fi

if [ -z "${PSYCHTEST_DB_URL:-}" ] && [ -z "${PSYCHTEST_API_BASE_URL:-}" ]; then
    printf '%s\n' "Задайте параметры PostgreSQL для сотрудника или PSYCHTEST_API_BASE_URL для клиента." >&2
    exit 1
fi

if ! command -v mvn >/dev/null 2>&1; then
    printf '%s\n' "Maven не найден. Установите Maven и повторите запуск." >&2
    exit 1
fi

exec mvn javafx:run
