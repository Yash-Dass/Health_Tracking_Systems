# HealthTrack

This is the complete Java 25 Spring Boot project. Use **Git Bash** in the extracted `health_tracking_system` folder containing `pom.xml`, `mvnw`, and `start.sh`. You need a JDK and internet access for the first Maven download. The Maven wrapper is included.

## Run with your existing MySQL data

1. Keep your previous project folder and database backup. The application uses Hibernate schema updates at startup. Existing provider documents may refer to absolute paths in the previous folder.
2. Start your local MySQL service. The defaults are `localhost`, port `3306`, database `health_tracking_system`, and user `root`.
3. Run the following command and enter your MySQL password at the hidden prompt. Press Enter once you have typed it.

```bash
bash start.sh
```

4. Wait for **Started HealthTrackingSystemApplication**, then open [HealthTrack](http://localhost:8080/login). Log in with your HealthTrack account. The MySQL password is only for the server connection.
5. Keep Git Bash open while using the site. Press **Ctrl+C** to stop.

For a **brand-new MySQL installation only**, create the schema once in MySQL Workbench if it is missing. Use an account with access to that schema and permission to update its tables.

```sql
CREATE DATABASE IF NOT EXISTS health_tracking_system CHARACTER SET utf8mb4;
```

For a different local account or port, for example, run `DB_USERNAME=healthtrack DB_PORT=3307 bash start.sh`. If your shell already has a `DB_PASSWORD` variable, the launcher uses that value. Run `unset DB_PASSWORD` first to get a fresh prompt.

## Run without MySQL

```bash
bash start.sh demo
```

Open [Create an account](http://localhost:8080/register) and choose **Patient** to try the app. This mode starts with a separate H2 database and saves its accounts and records in `.healthtrack-demo/` under this project. MySQL accounts and records stay in MySQL. Both modes use port 8080 by default, so stop one before starting the other. Use fictional information for testing.

## Sign-up and inbox verification

**For local practice**, the Git Bash launcher binds the app to 127.0.0.1. If no mail settings are supplied, the registration page states that inbox verification is off. Use fictional data on a separate development database. A correctly formatted address can be registered in this mode without access to a mailbox. Do not publish the local launcher behind a proxy or expose this database.

**For real email verification**, use an SMTP account supporting authenticated STARTTLS. Run this block in Git Bash. Use your mail service's authorized sender address and SMTP credentials. Port 587 is the default in this example. The values only apply to this launch. Do not paste passwords into source files or commit them.

```bash
(
  read -rp "SMTP host: " SPRING_MAIL_HOST
  read -rp "SMTP port [587]: " SPRING_MAIL_PORT
  SPRING_MAIL_PORT="${SPRING_MAIL_PORT:-587}"
  read -rp "SMTP username: " SPRING_MAIL_USERNAME
  read -rsp "SMTP password: " SPRING_MAIL_PASSWORD
  printf '\n'
  read -rp "Sender email address: " MAIL_FROM
  export SPRING_MAIL_HOST SPRING_MAIL_PORT SPRING_MAIL_USERNAME SPRING_MAIL_PASSWORD MAIL_FROM
  export APP_REGISTRATION_LOCAL=false
  bash start.sh
)
```

Open [Create account](http://localhost:8080/register). The first step should ask for your email address. Enter the 8-digit code in the browser where you requested it. A code expires after 10 minutes or five failed attempts. Resending a code replaces the previous one in this browser. The verified address can be used once within 15 minutes. No user or licence is saved until you complete the account form. A provider still needs separate licence review and prescribing permission.

With a normal application launch outside the local script, verification defaults to required. With missing or unavailable SMTP settings, creation of new accounts stays blocked. Existing accounts can still sign in. There is no retroactive verification or change to stored password hashes. Before exposing an existing database, separately review accounts created before verification was enabled.

The server validates all sign-ups, including direct form submissions. Passwords must match and have at least 15 characters, with a maximum of 72 UTF-8 bytes for the existing BCrypt encoder. Use a unique passphrase. Spaces are allowed. A small local list of obvious passwords and repeated patterns is checked. It is not a full breached-password service.

Only providers can attach a licence. The server checks the file size, extension and signature for PDF, JPG, JPEG and PNG. The upload limit is 10 MB. A file signature cannot establish licence authenticity or detect all malicious files. Use synthetic files in development. For public operation, review document scanning, access and storage protections. The email code and send limits are held in memory on one server. Multi-instance deployments need shared session and rate-limit storage. Limits are one send per minute and five per hour per address, plus twenty per hour per connecting IP.

## First administrator on a new database

If you already have an administrator, use that account. To create one on a new database, paste the block below into Git Bash. Use a new passphrase with at least 15 characters and at most 72 UTF-8 bytes. For the demo, replace `bash start.sh` with `bash start.sh demo` in the block. Sign in with the new credentials, then restart normally without the bootstrap variables.

```bash
(
  read -rp "New admin email: " ADMIN_EMAIL
  read -rsp "New admin password: " ADMIN_PASSWORD
  printf '\n'
  export ADMIN_EMAIL ADMIN_PASSWORD
  bash start.sh
)
```

To try medication tracking with test accounts, register a patient and a provider. The administrator reviews the provider submission and grants prescribing permission separately. The provider requests access under **My patients** and the patient approves under **Provider access**. In **Medications**, the provider can then create a plan, review it, and choose **Issue plan and notify patient**. The patient opens **Medication → Record a dose**. A future scheduled time becomes available when it is due.

## Troubleshooting

| What you see | What to check |
| --- | --- |
| Connection refused or communications link failure | Check that MySQL is running and the local database port matches. |
| Access denied | Check your MySQL username and password. Use `unset DB_PASSWORD` to discard a stale shell value. |
| Unknown database | Confirm the database name in Workbench before creating a new one. |
| TLS connection fails | The local MySQL configuration requires TLS. Check the server's TLS setup, or use demo mode for a separate local trial. |
| Port 8080 in use | Stop the previous process or run `PORT=8081 bash start.sh` and open [port 8081](http://localhost:8081/login). |
| Only Maven reports success | Look for the Spring startup line and confirm that the login page opens. |

The launcher binds the website to the local computer. Its local defaults take precedence over common Spring datasource environment overrides. For custom deployments, review the configuration separately. Keep credentials, backups, local databases and uploaded documents out of Git.

## Run the tests

```bash
./mvnw clean verify
```

The application reads `src/main/resources/application.properties`. The tests use `src/test/resources/application.properties` with in-memory H2. Keep the two files separate. The test-only startup check rejects a persistent datasource URL before Hibernate starts. Generated files in `target/` can be rebuilt using Maven.
