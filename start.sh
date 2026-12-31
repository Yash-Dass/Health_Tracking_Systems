#!/usr/bin/env bash
# Run from Git Bash with "bash start.sh" (MySQL) or "bash start.sh demo" (local H2).
set -euo pipefail
cd -- "$(dirname -- "$0")"

if (( $# > 1 )); then
    echo "Usage: bash start.sh [mysql|demo]" >&2
    exit 2
fi

# Use the local settings below, even if a previous terminal session set Spring overrides.
unset SPRING_DATASOURCE_URL SPRING_DATASOURCE_USERNAME SPRING_DATASOURCE_PASSWORD
unset SPRING_DATASOURCE_DRIVER_CLASS_NAME SPRING_PROFILES_ACTIVE
unset SPRING_JPA_HIBERNATE_DDL_AUTO SPRING_APPLICATION_JSON
export SERVER_ADDRESS=127.0.0.1
export SERVER_PORT="${PORT:-8080}"

# Keep offline development explicit. Supplying mail settings switches on verification.
if [[ -z "${SPRING_MAIL_HOST:-}${MAIL_FROM:-}${SPRING_MAIL_USERNAME:-}${SPRING_MAIL_PASSWORD:-}" ]]; then
    export APP_REGISTRATION_LOCAL="${APP_REGISTRATION_LOCAL:-true}"
    if [[ "$APP_REGISTRATION_LOCAL" == true ]]; then
        echo "Local testing only. Email addresses are not verified. Use fictional data."
    fi
else
    export APP_REGISTRATION_LOCAL=false
fi

case "${1:-mysql}" in
    mysql)
        printf 'HealthTrack | MySQL at localhost:%s/health_tracking_system\n' "${DB_PORT:-3306}"
        if [[ ! -v DB_PASSWORD ]]; then
            printf 'MySQL password for %s (input hidden): ' "${DB_USERNAME:-root}" >&2
            if ! IFS= read -rs DB_PASSWORD; then
                printf '\nNo password input received. Run this command in Git Bash.\n' >&2
                exit 1
            fi
            printf '\n' >&2
        fi
        export DB_PASSWORD
        ;;
    demo)
        export SPRING_PROFILES_ACTIVE=demo
        unset DB_PASSWORD
        echo "HealthTrack | Local demo in .healthtrack-demo/ (separate accounts and records)"
        ;;
    *)
        echo "Usage: bash start.sh [mysql|demo]" >&2
        exit 2
        ;;
esac
printf 'After Tomcat starts, open http://localhost:%s/login\n' "$SERVER_PORT"
exec sh ./mvnw -Dspring-boot.run.jvmArguments=-Dspring.devtools.restart.enabled=false spring-boot:run
