#!/usr/bin/env bash
# HealthTrack email verification for Git Bash and Gmail.
# Put this script next to start.sh and pom.xml. Run: bash start-email.sh
# "bash start-email.sh demo" uses the separate demo database with real email.
if [[ "${BASH_SOURCE[0]}" != "$0" ]]; then
    echo "Run this in its own process with: bash start-email.sh" >&2
    return 2
fi
set +x
set -euo pipefail
cd -- "$(dirname -- "$0")"

stop_launch() {
    printf '%s\n' "$1" >&2
    exit 1
}

case "${1:-mysql}" in
    mysql|demo) ;;
    *) stop_launch "Usage: bash start-email.sh [mysql|demo]" ;;
esac
(( $# <= 1 )) || stop_launch "Usage: bash start-email.sh [mysql|demo]"

mail_service=src/main/java/com/group15/health_tracking_system/user/service/RegistrationMail.java
if [[ ! -f start.sh || ! -f mvnw || ! -f pom.xml || ! -f "$mail_service" ]]; then
    stop_launch 'Put start-email.sh in the HealthTrack registration project folder beside start.sh, mvnw and pom.xml.'
fi
if ! grep -q 'spring-boot-starter-mail' pom.xml; then
    stop_launch 'This copy of the project is missing the Spring mail dependency. Install the registration update first.'
fi

# Use only the Gmail sender supplied in this run. The original start.sh handles MySQL.
unset SPRING_MAIL_HOST SPRING_MAIL_USERNAME SPRING_MAIL_PASSWORD SPRING_MAIL_PORT
unset SPRING_MAIL_PROTOCOL SPRING_MAIL_JNDI_NAME SPRING_MAIL_SSL_ENABLED
unset MAIL_FROM APP_REGISTRATION_FROM SPRING_MAIL_TEST_CONNECTION
printf '%s\n' 'HealthTrack | Gmail verification required' \
    'Create a Google App Password called HealthTrack at https://myaccount.google.com/apppasswords' \
    'Use the 16-character App Password here. Keep your normal Gmail password private.'
printf 'Sender Gmail address: ' >&2
IFS= read -r sender || stop_launch 'No sender address received.'
sender="${sender%$'\r'}"
sender="${sender,,}"
if [[ ! $sender =~ ^[a-z0-9]+(\.[a-z0-9]+)*@gmail\.com$ || ${#sender} -gt 74 ]]; then
    stop_launch 'Enter the full address of your Gmail sender account, ending in @gmail.com.'
fi

printf 'Google App Password (hidden): ' >&2
if ! IFS= read -rs app_password; then
    printf '\n' >&2
    stop_launch 'No App Password received. Run this script from Git Bash.'
fi
printf '\n' >&2
# Google may group the password in fours using normal or non-breaking spaces.
app_password="${app_password//[[:space:]]/}"
app_password="${app_password//$'\xc2\xa0'/}"
app_password="${app_password//$'\xe2\x80\xaf'/}"
if [[ ! $app_password =~ ^[A-Za-z0-9]{16}$ ]]; then
    stop_launch 'Expected a 16-character Google App Password. No settings were saved.'
fi

export SPRING_MAIL_HOST=smtp.gmail.com
export SPRING_MAIL_PORT=587
export SPRING_MAIL_PROTOCOL=smtp
export SPRING_MAIL_USERNAME="$sender"
export SPRING_MAIL_PASSWORD="$app_password"
export MAIL_FROM="$sender"
export APP_REGISTRATION_LOCAL=false
export SPRING_MAIL_TESTCONNECTION=true
unset app_password sender

printf '%s\n' 'Spring will test the mail connection during startup. A failed check stops startup.' \
    'If Gmail rejects the login, confirm the sender address and generate a fresh App Password.'
printf 'After startup, open http://localhost:%s/register and request a code at an inbox you control.\n' "${PORT:-8080}"
exec bash ./start.sh "$@"
