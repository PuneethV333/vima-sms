# VimaSMS

VimaSMS sends same-day SMS to parents of absent students. The college's existing
nnpu backend triggers it from its 10:00 IST attendance check; a single Android
phone (the "sender phone") receives the list over FCM, sends the SMS on one SIM,
and reports every result back. The server enforces the 95-SMS daily limit,
idempotency, and the "never auto-retry" rule.

```
nnpu backend (NestJS)                 VimaSMS server (Express/TS)             Sender phone (Android)
─────────────────────                 ───────────────────────────             ──────────────────────
Cloud Scheduler 10:00 IST  ──POST──▶  /api/absentees  (NNPU key)  ──FCM──▶    high-priority data wake-up
  check attendance submitted            batches + usage (MongoDB)              auto-run first time today
  skip holidays / unsubmitted           TTL: 30 days                            claim group of 20 (device key)
Cloud Scheduler every 5 min ──GET───▶  /api/batches/today/summary            SmsManager + sent/delivery intents
  alert admins if unclaimed after 15m   (no PII)                              POST /api/results (idempotent)
                                                                              PATCH /api/students/:id (contacted)
```

## Repository layout

| Path | What it is |
| --- | --- |
| `server/` | Express + TypeScript + Mongoose API, Vitest integration tests (in-memory MongoDB) |
| `android/` | Kotlin + Jetpack Compose sender app (`com.vimasms.sender`, minSdk 26) |
| `../nnpu/backend` | Existing NestJS backend; VimaSMS trigger/alert added under `src/attendance/sms-dispatch.*` |
| `.env.example` | Server environment variables |
| `Dockerfile` | Multi-stage image for the server |
| `vimasms-logo-mark.png`, `vimasms-screens.png` | Design assets used for the app icon and UI |

## Server quick start

Prerequisites: Node 22+, MongoDB (local or Atlas).

```bash
cd server
npm ci
cp ../.env.example .env        # edit keys and MONGODB_URI
npm run typecheck
npm test                       # 16 integration tests, uses mongodb-memory-server
npm run dev                    # http://localhost:3000
```

Build and run production:

```bash
cd server
npm run build
NODE_ENV=production node dist/server.js
```

### Environment variables (server)

See `.env.example` for all variables. Important ones:

| Variable | Purpose |
| --- | --- |
| `MONGODB_URI` | MongoDB connection string. Collections `batches`, `usage`, `devices`; a TTL index deletes batches after 30 days. |
| `NNPU_API_KEY` | Secret for nnpu endpoints (`x-api-key`). Min 16 chars. |
| `DEVICE_API_KEY` | Separate secret for phone endpoints (`x-api-key`). Min 16 chars. Never reuse the nnpu key. |
| `SMS_DAILY_LIMIT` | Max SMS parts per IST day, hard-capped at **95**. Lower it for a pilot. |
| `SMS_GROUP_SIZE` | Students claimed per group (1–20, default 20). |
| `SMS_GROUP_GAP_SECONDS` | Gap between groups on the phone (default 90). |
| `SMS_MESSAGE_GAP_MS` | Gap between individual messages (default 3000). |
| `STALE_SENDING_MINUTES` | Claimed entries stuck in `sending` become `unknown` after this (default 10). |
| `SMS_TEMPLATE` | Single-part GSM-7 template with `{name}`, `{date}`, `{class}`, `{section}`. Startup rejects templates that are not GSM-7 or exceed 160 septets. |
| `FIREBASE_*` | Firebase Admin service account (combined JSON or project/client email/private key). |
| `FORCE_HTTPS` / `TRUST_PROXY` | HTTPS enforcement; defaults to on in production and honours `X-Forwarded-Proto` behind a reverse proxy. |

Generate strong keys with `openssl rand -hex 32`.

### API

All endpoints except health require `x-api-key`.

| Method & path | Key | Behaviour |
| --- | --- | --- |
| `GET /api/health` | none | Liveness. |
| `POST /api/absentees` | nnpu | Upserts today's (or given `date`) absentees by `studentId`. Re-posting never resets existing status/attempt counts. Sends high-priority FCM data `{type:"batch_ready", date, total}`. Returns 502 if FCM delivery fails so nnpu retries safely. |
| `POST /api/device` | device | Registers the phone's FCM token. |
| `GET /api/batches/today` | device | Today's counts and students (including rendered message text and parts). Stale `sending` entries first become `unknown`. |
| `POST /api/batches/today/claim` | device | `{limit?:20, studentIds?:[], auto?:true}`. Atomically moves up to a group to `sending`, reserves SMS parts against the daily cap, and returns rendered messages. Overflow beyond the cap becomes `to_call`. `auto:true` is accepted once per day (409 `auto_already_started` afterwards). Retry claims only `failed`/`unknown` entries and consumes the daily cap. |
| `POST /api/results` | device | `{date?, results:[{studentId,status:"sent"|"failed"|"unknown",attempt,error?,sentAt?}]}`. Idempotent; applies only when attempt matches and status is `sending`/`unknown`. `sent` is never downgraded and is set only when all parts report sent. |
| `PATCH /api/students/:studentId` | device | Marks a student `contacted` (not allowed while `sending` or after `sent`). |
| `GET /api/batches/today/summary` | nnpu | No-PII status for the 15-minute alert check (`exists`, `claimed`, `createdAt`, counts, usage). |

Batch document shape (collection `batches`):

```json
{
  "date": "2026-12-29",
  "autoStartedAt": null,
  "info": [{
    "studentId": "…", "contactNumber": "+91…", "name": "…",
    "class": "I PUC", "section": "Science A",
    "smsSent": false, "status": "queued", "attempts": 0,
    "error": null, "sentAt": null
  }]
}
```

Statuses: `queued | sending | sent | failed | unknown | to_call | contacted`.
`smsSent` is `true` only when `status === "sent"`. `usage.parts` counts reserved
SMS parts per IST date, including retries and stale `sending` attempts.

### Sending rules enforced

- **95 parts per IST day** hard ceiling (can be configured lower, never ≥100).
  Over-cap entries become `to_call`; manual retries also consume the cap.
- One SIM, one phone, one group of up to 20 at a time; 90 s gap between groups
  (configurable) and ~3 s between messages. Pause/resume works between messages.
- **Never auto-retry SMS.** Failed messages stay `failed` until a staff member
  taps Retry. A `sending` entry older than 10 minutes becomes `unknown` and the
  app warns "may already be sent" before the user chooses to retry.
- `SmsManager` is given both sent and delivery `PendingIntent`s; a message is
  reported `sent` only when every part returns `RESULT_OK` for the *sent*
  broadcast. Results are stored on the phone and uploaded when the network
  returns (WorkManager + local JSON queue); duplicate uploads are safe.

## Firebase setup (push wake-up)

1. Create a Firebase project and add an Android app with package
   `com.vimasms.sender` (no SHA certificate is required for FCM data messages).
2. Download `google-services.json` from the Firebase console and copy it to
   `android/app/google-services.json`. For a no-Firebase debug build first run
   `cp android/app/google-services.json.example android/app/google-services.json`;
   the real file is git-ignored.
3. In Firebase project settings → Service accounts, generate a private key JSON.
   On the server either set `FIREBASE_SERVICE_ACCOUNT_JSON` to the full JSON, or
   set `FIREBASE_PROJECT_ID`, `FIREBASE_CLIENT_EMAIL`, `FIREBASE_PRIVATE_KEY`
   (keep the `\n` escapes in the key or paste a single-line key).
4. Cloud Messaging is used as a **data-only, high-priority** message
   (`{type:"batch_ready", date, total}`). On first receipt of the day the app
   automatically starts sending. If auto-run already happened, or sending is
   paused, or Android blocks the background start, the app posts a notification
   asking staff to open VimaSMS and tap Resume/Send.

The server starts fine without Firebase (logs a warning, skips FCM wake-up);
in that case the phone only learns about new batches when the app polls.

## Android app build & install

Prerequisites: JDK 17, Android SDK with platform 35 and build-tools 35
(Android Studio or command-line tools), and a real `google-services.json`.

```bash
cd android
# optional for local command-line builds: sdk.dir=/path/to/Android/Sdk
# echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The APK is sideloaded, so on the phone allow "Install unknown apps" for the
file manager/adb. On first launch:

1. Enter the **HTTPS server URL** (`https://sms.example.in`) and the
   **device API key** (`DEVICE_API_KEY` from the server). Tap **Connect phone**.
   The key is verified against `GET /api/batches/today` and stored encrypted with
   an AES/GCM key in Android Keystore.
2. Grant **SMS**, **Notifications**, and (to pick the SIM) **Phone** permissions.
3. Choose the SIM to send from, then tap **Disable battery optimisation** in
   Settings and allow VimaSMS to run unrestricted. Sideloaded apps that are
   battery-optimised can miss the 10:00 wake-up.
4. Keep the phone charged and connected to the mobile network (the SIM must have
   an active SMS plan). Placeholder names/numbers shown on the screenshots are
   only mock-ups; the app shows real data from the server.

Screens: **Setup**, **Today** (progress, Sent/Queued/Failed/To call counts,
group + gap status, Pause/Resume, offline and permission-denied states),
**Needs action** (Failed / To call tabs, retry one or all failed), **Student
detail** (message preview, retry, call via `ACTION_DIAL`, mark contacted), and
**Settings** (server, key, SIM, pause, pending uploads, battery optimisation).
Colors follow the design: background `#0D0A18`, surface `#17122A`, accent
`#8B5CF6`, gradient `#4F46E5 → #A855F7`, text `#F4F2FB`, muted `#A9A3C2`.

## nnpu backend integration

The attendance model was clear: one `Attendance` row per student per section per
day with `NotMarked|Present|Absent|Late`, seeded for working days, and
`AcademicCalendarDay.type === 'Working'` defines working days. The one missing
piece was a parent contact number — **nnpu had no phone field anywhere**. We
added:

- `PersonalDetails.parentPhone String?` (`prisma/schema.prisma`) with migration
  `prisma/migrations/20261229120000_add_parent_phone_and_sms_alert`.
- Optional CSV import column `phone` (also accepts `parentPhone`/`parent_phone`)
  and optional `parentPhone` on `CreateStudentDto` / manual student creation.
- `NotificationType.SmsSenderAlert` for the unclaimed-batch alert.
- `SmsDispatchService` (`src/attendance/sms-dispatch.service.ts`):
  - `POST /v1/internal/attendance/sms-dispatch` (Cloud Scheduler, default
    `0 10 * * 1-6` Asia/Kolkata, override with `SMS_CRON_SCHEDULE`): skips
    non-working days/calendars; finds active sections; a section is "submitted"
    only when every active student has a non-`NotMarked` attendance row today;
    leaves out unsubmitted sections and logs their names; collects `Absent`
    students whose `parentPhone` is valid; **skips and logs students missing a
    phone**; POSTs `{date, students:[{studentId, contactNumber, name, class,
    section}]}` to `/api/absentees` with retries/backoff and the nnpu key.
  - `POST /v1/internal/attendance/sms-alert-check` (every 5 minutes): reads
    `/api/batches/today/summary`; if a batch exists and has not been claimed
    `SMS_ALERT_AFTER_MINUTES` (default 15) after creation, notifies active
    admins once per day via `NotificationService.notifyUsers` with type
    `SmsSenderAlert`.
  - Both are guarded by the existing `SchedulerAuthGuard` (Cloud Scheduler OIDC)
    like every other `/v1/internal/*` route.

nnpu backend env additions (already in `backend/.env.example` and `deploy.sh`):

```dotenv
SMS_SERVER_URL=https://sms.example.in
SMS_NNPU_API_KEY=<same value as server NNPU_API_KEY>
SMS_ALERT_AFTER_MINUTES=15
# Optional Cloud Scheduler cron override (Asia/Kolkata):
SMS_CRON_SCHEDULE=0 10 * * 1-6
```

Run the new Prisma migration during nnpu deploy (`prisma migrate deploy`) and
populate `parentPhone` for students (CSV import or admin). `deploy/deploy.sh`
now creates/updates three Cloud Scheduler jobs: attendance reminder (unchanged),
`<service>-attendance-sms-dispatch` at 10:00, and
`<service>-attendance-sms-alert` every 5 minutes. `deploy/README.md` documents
the new variables/jobs.

## Deploying the server

### Render (recommended)

1. Create a MongoDB Atlas cluster (or other managed MongoDB) and allow Render's
   outbound IPs. Copy the SRV connection string into `MONGODB_URI`.
2. Create a **Web Service** from this repo with **Docker** environment using the
   root `Dockerfile` (`docker build -t vimasms-server .` works locally too).
3. Set env vars from `.env.example` (`NODE_ENV=production`, keys, MongoDB URI,
   Firebase values, `SMS_*`). Keep `FORCE_HTTPS=true`, `TRUST_PROXY=1`.
4. Health check path `/api/health`; Render terminates TLS and forwards
   `X-Forwarded-Proto: https`, so HTTPS-only middleware accepts requests and
   rejects plain HTTP with 426.
5. Set `SMS_SERVER_URL=https://<service>.onrender.com` in nnpu and register the
   phone with the Render URL.

The server auto-creates indexes on startup (unique `date` on batches, TTL 30
days on `batches.createdAt`, unique `date` on usage, unique `token` on devices).

### Any Linux VM with Docker

```bash
docker build -t vimasms-server .
docker run -d --name vimasms --restart unless-stopped \
  --env-file .env -p 127.0.0.1:3000:3000 vimasms-server
```

Put Caddy/Nginx in front with a TLS certificate and forward
`X-Forwarded-Proto`. Example Caddyfile:

```
sms.example.in {
  reverse_proxy 127.0.0.1:3000
}
```

Do not expose port 3000 directly to the internet without TLS. On the VM keep
`FORCE_HTTPS=true`, `TRUST_PROXY=1` (one proxy hop), and MongoDB reachable only
from the VM/Atlas allow-list. Use `docker logs vimasms` to check startup; logs
contain method/path/status/duration and last-4-digit masked phones only.

### Data lifecycle & reliability

- Batches older than 30 days are deleted by MongoDB's TTL monitor. `usage` is
  keyed by IST date and small enough to keep for audit; delete old dates if
  desired. `devices` stores only FCM tokens and optional labels.
- `POST /api/absentees` is idempotent on `date+studentId`; nnpu can retry after a
  timeout or 502.
- Concurrent claims are serialised with a per-day lock and conditional updates;
  tests cover concurrent claims (never exceed cap or double-claim).
- Result uploads from the phone are retried by WorkManager and remain safe on
  duplicates. Failed SMS are never auto-retried by either server or phone.
- Alerting if the phone has not claimed a group within 15 minutes is done
  through nnpu's notification API to admin users, as described above.

## Testing

Server tests (`cd server && npm test`) cover: capped claims (lowered cap 10),
95-part cap with 142 students, 12 concurrent claims over 300 students (exactly
95 unique claimed), upsert idempotency never resetting status, no auto-retry of
failed messages, stale `sending → unknown` + retry consuming another part,
auto-start once per day, idempotent/no-downgrade results, key separation,
HTTPS enforcement, template GSM-7/160 validation, device registration, and
summary without phone PII. The test notifier is a fake (`noopNotifier`), so no
real SMS or FCM is sent.

nnpu tests (`cd ../nnpu/backend && npx jest src/attendance/sms-dispatch.service.spec.ts src/internal/internal.controller.spec.ts --runInBand`)
cover working-day skipping, unsubmitted-section exclusion/logging, missing-phone
skipping, HTTPS enforcement, retry on 5xx, and the 15-minute one-time admin
alert.

### Pilot procedure (fake sender, then 5–10 consenting numbers)

1. Run the server with a **lower cap** (`SMS_DAILY_LIMIT=5`) and tests pass.
2. **Fake sender:** exercise the flow without installing on the phone using curl
   against the server (or point the Android app at a staging server) with fake
   students and never tap Send; confirm `POST /api/absentees` returns totals,
   `GET /api/batches/today` shows `queued`, and `POST /claim` returns rendered
   messages. `server/test/api.test.ts` already drives the fake notifier and no
   real carrier.
3. **Real device dry run:** install the APK with `google-services.json`, connect
   it to staging, and POST 1–2 consenting staff numbers. Verify the first
   automatic group sends, delivery/sent result updates the dashboard, and a
   failed send lands in Needs action without retrying itself. Turn on airplane
   mode after sending to confirm results queue and upload later.
4. **Pilot:** raise `SMS_DAILY_LIMIT` to 5–10, import/enter `parentPhone` for
   5–10 consenting parents, run one real 10:00 batch from nnpu, and check the
   dashboard plus 15-minute alert by temporarily stopping the phone before the
   run. Only then raise the cap toward 95 and roll out to all parents.
5. Keep the sender phone's battery optimisation disabled and verify after a
   reboot (the boot receiver reschedules result-upload work; FCM wakes it for
   the batch).

## Notes and placeholders

- Student names/numbers in `vimasms-screens.png` are design placeholders; real
  data comes from nnpu.
- The logo mark is used for the launcher adaptive icon and headers; replace
  `android/app/src/main/res/drawable/logo_mark.png` and
  `vimasms-logo-mark.png` with final brand assets if needed.
- `android/app/google-services.json.example` is a placeholder; copy it (or the
  real Firebase file) to `android/app/google-services.json` before building.
  With the placeholder, push notifications will not work (the app still polls
  while open).
- Phone numbers are never written to server logs (only masked last four digits
  in `maskPhone`) and are never included in `/summary`. They are shown only on
  the authenticated sender phone.
