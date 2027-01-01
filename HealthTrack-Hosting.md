# Host a HealthTrack portfolio demo

This setup runs Spring Boot on Render Free, stores demo data in a separate TiDB Cloud Starter database and sends registration codes using Brevo over HTTPS. Your laptop can be off. Use a test mailbox you control, fictional records and sample files. Keep private medical records and real licence documents out of this demo.

## 1. Put the patch on a separate GitHub branch

If you are already reading this file on the `free-hosting` branch on GitHub, skip to step 2.

Save `HealthTrack-Free.patch` in your Windows Downloads folder. Open Git Bash inside the project folder containing `pom.xml`. Check your location and working copy.

```bash
git remote get-url origin
git status --short
```

The remote should point to `Yash-Dass/Health_Tracking_Systems`. If the status lists changes, save your work separately first. Leave any local secrets out of Git. With a clean working tree, run the following block.

```bash
git fetch origin &&
git switch --no-track -c free-hosting origin/main &&
git apply --check --index "$HOME/Downloads/HealthTrack-Free.patch" &&
git apply --index "$HOME/Downloads/HealthTrack-Free.patch" &&
git diff --cached --stat
```

The patch targets `main` at `38788f6`. If a command fails, stop and read the error before proceeding. Do not force an apply. Confirm that the staged files are the hosting changes. Run the tests and push only this branch.

```bash
sh mvnw clean verify &&
git commit -m "Add Render demo with Brevo email verification and TiDB storage" &&
git push -u origin free-hosting
```

Your default branch stays unchanged. The tests run on an isolated test database. You need Java 25 locally to run them.

## 2. Enable email in Brevo

1. Create a [Brevo Free account](https://www.brevo.com/) and complete account activation. Check that transactional sending is available.
2. Open **Settings → Senders, Domains, IPs → Senders**. Add HealthTrack and a sender address you control, or select an existing verified sender. Complete the email confirmation. Save that address for `MAIL_FROM`.
3. Choose **Settings → SMTP & API → API Keys & MCP → Generate API key**. Name it HealthTrack. Choose **Restricted**, give **Transactional email** the **All** permission and leave other resources at **None**. Keep the standard API key. Save it in a password manager for `BREVO_API_KEY`.
4. Keep your Gmail app password on your laptop. Brevo may replace a Gmail sender address with its own sending domain. You can verify delivery with a separate test mailbox that you control.

[Verify a sender](https://help.brevo.com/hc/en-us/articles/208836149) · [API keys](https://help.brevo.com/hc/en-us/articles/40159485019794) · [Permissions](https://help.brevo.com/hc/en-us/articles/40158277171474) · [Gmail sender handling](https://help.brevo.com/hc/en-us/articles/14925263522578)

## 3. Create the hosted database

1. In [TiDB Cloud](https://tidbcloud.com/), create a **MySQL-compatible Starter** instance on the free quota. Choose Singapore if available. Leave paid capacity disabled.
2. Select **Connect → Public endpoint**. Note the hostname and the username prefix before `.root`. Keep the port at 4000. Use the database administrator only to create an app user.
3. In the TiDB SQL Editor, replace both occurrences of `YOUR_PREFIX` with your exact prefix. Replace `YOUR_RANDOM_PASSWORD` with a new password from a password manager, for example 32 random letters and digits. Run the following once. Keep this filled-in SQL private.

```sql
CREATE DATABASE IF NOT EXISTS healthtrack;
CREATE USER 'YOUR_PREFIX.healthapp'@'%' IDENTIFIED BY 'YOUR_RANDOM_PASSWORD';
GRANT ALL PRIVILEGES ON healthtrack.* TO 'YOUR_PREFIX.healthapp'@'%';
```

The application uses this dedicated account to create and update tables in `healthtrack`. Leave your laptop's existing MySQL database and uploads in place. Nothing is imported from them.

[Starter connection instructions](https://docs.pingcap.com/tidbcloud/connect-via-standard-connection-serverless/) · [Username prefixes](https://docs.pingcap.com/tidbcloud/select-cluster-tier/#user-name-prefix)

## 4. Create the web service

After pushing the branch, [open the HealthTrack deployment on Render](https://render.com/deploy?repo=https://github.com/Yash-Dass/Health_Tracking_Systems/tree/free-hosting). Alternatively, in the [Render dashboard](https://dashboard.render.com/) choose **New → Blueprint**, select this repository, branch `free-hosting` and file `render.yaml`. Review the preview. It should create one **Free** Docker web service in Singapore. Do not approve a paid service.

Render asks for seven values during setup. Enter the values directly in Render. Keep them out of GitHub, chat, screenshots and the Dockerfile.

| Render variable | Value to enter |
| --- | --- |
| `TIDB_HOST` | The hostname alone from TiDB Connect. Omit the protocol, port, path and quotation marks. |
| `DB_USERNAME` | The complete prefixed username ending in `.healthapp`. |
| `DB_PASSWORD` | The password you generated for the TiDB app user. |
| `MAIL_FROM` | The email address you verified in Brevo. |
| `BREVO_API_KEY` | Your restricted Brevo API key. |
| `ADMIN_EMAIL` | A separate address you control for the first HealthTrack administrator. |
| `ADMIN_PASSWORD` | A new, unique admin password. Use 24 or more random ASCII characters, up to 72. Save it privately. |

1. Start the deployment. Once the service exists, open its **Connect → Outbound** tab and copy every listed IP range.
2. In TiDB **Settings → Networking → Authorized Networks**, allow those ranges for the public endpoint. If the form asks for start and end IPs, enter each range's first and last addresses. Remove the default allow-all rule after adding the required ranges. These ranges are shared with other Render customers. Keep the separate database password and TLS verification enabled.
3. If the build finished before the firewall was ready and startup failed, use **Manual Deploy → Deploy latest commit**. The Dockerfile activates the `render` profile automatically. The app listens on Render's port and uses `/login` for the health check.

[Render deployment buttons](https://render.com/docs/deploy-to-render) · [Outbound ranges](https://render.com/docs/outbound-ip-addresses) · [TiDB firewall](https://docs.pingcap.com/tidbcloud/configure-serverless-firewall-rules-for-public-endpoints/)

## 5. Check the live site before sharing it

- Open the HTTPS address shown by Render and visit `/login`. Sign in as the administrator. Once this works, remove **both** `ADMIN_EMAIL` and `ADMIN_PASSWORD` in Render's Environment tab and redeploy. Verify you can still sign in. The account persists in TiDB.
- Visit `/register` in a private window. Use a different mailbox you control, request a code and enter the eight digits in the same browser within ten minutes. Confirm a wrong code fails, then complete registration as a patient. Verify sign-in.
- Optionally register a provider with another test address and a fictional PDF. Open the sample using the admin account. Check it again after a restart. A restart ends active sessions and pending codes.
- If a code never arrives, check spam and Brevo's transactional logs. Check the key's permissions, verified sender, sending quota and any blocked outbound IPs. An accepted API request does not prove inbox delivery. If Render shows a database error, check the username prefix, host, firewall and database name. Never disable TLS to work around it.
- Render auto-deploy is off for this demo. Use **Manual Deploy** for later code changes. A fresh build can take several minutes.

## Costs and local development

- [Render Free](https://render.com/docs/free) sleeps after 15 idle minutes. The first visitor may wait about a minute. Files on the instance disappear on restart. Hosted sample licence files are stored in TiDB.
- [TiDB Starter](https://docs.pingcap.com/tidbcloud/serverless-limitations/) includes 5 GiB of row storage and 50 million request units per month within its free quota. Monitor your usage.
- [Brevo Free](https://help.brevo.com/hc/en-us/articles/208580669) includes 300 email sends per day. Over-quota messages can be delayed beyond the code lifetime. Replace inactive or expired keys in Render.
- The local command remains `./mvnw spring-boot:run`. It continues to use your local MySQL, disk uploads and private Gmail settings in `~/.healthtrack/local.properties`. Back up your local data before running a new build. Hibernate can add the `provider_licence_parts` table locally. Existing local files stay on disk.
- For a temporary demo, delete the Render service when finished, revoke its Brevo key and remove the disposable database when you no longer need the sample records.
