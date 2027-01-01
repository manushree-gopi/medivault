# MediVault
[![CI](https://github.com/manushree-gopi/medivault/actions/workflows/ci.yml/badge.svg)](https://github.com/manushree-gopi/medivault/actions/workflows/ci.yml)

MediVault is a consent-based family health-records prototype for India, built with dummy data only.

## Live Demo

- Web: https://medivault-web-svab.onrender.com
- API health: https://medivault-api-pdnr.onrender.com/actuator/health
- Runs on free tiers, so the first request after inactivity can take up to a minute while the services and the database wake up.
- Every page displays the demo footer: `Demo environment · Fictional data only · Not medical advice`.

## What Works Today

- Mobile + OTP login (demo OTP shown on screen)
- 15-minute JWT access tokens with 7-day rotating refresh tokens
- Family profiles (create, list, and switch active profile)
- Hospital registration with super admin approval
- Hospital staff roles (`HOSPITAL_ADMIN`, `FRONT_DESK`, `DOCTOR`, `NURSE`, `LAB_TECH`)
- Front desk creates an `UNCLAIMED` patient profile and receives an `MV-ID`
- Patient claims the profile with `MV-ID` + mobile + date of birth + demo Aadhaar (when recorded), with lockout protection after 5 wrong tries
- Immutable hospital visits and prescriptions with vitals validation and a patient timeline
- Family access sharing by mobile number with pending invites, permission controls, and immediate revoke
- Startup access-token refresh with a waking-server Retry prompt on temporary errors
- Append-only audit log

## Try It in 2 Minutes

1. **Register a hospital:** Open the web app, sign in with any 10-digit mobile number using the demo OTP shown on screen, click **Register your hospital** on the Profiles page, and submit the form.
2. **Approve the hospital:** Sign in as the super admin (the super admin mobile number is set privately on the server), open `/admin/hospitals`, and approve the hospital.
3. **Add a patient as front desk:** Sign back in as the hospital admin, open the approved hospital, and optionally add a `FRONT_DESK` staff member on the **Staff** tab (or create the patient as `HOSPITAL_ADMIN`). Open the **Add patient** tab, enter fictional patient details including a mandatory 12-digit demo Aadhaar starting with `0`, and copy the generated `MV-ID`.
4. **Claim the profile as the patient:** Log out, sign in with the patient's mobile number, open **Claim profile** (`/claim`), and enter the `MV-ID`, date of birth, and demo Aadhaar (if recorded).

## Visits and Prescriptions

- Only an active `DOCTOR` at an active hospital can create a visit for a linked patient.
- `DOCTOR` and `NURSE` staff at that linked hospital can read the hospital's visits for the patient.
- Visits and prescriptions are immutable (no update or delete endpoints).
- Optional vitals are validated against plausible ranges (BP systolic `50–260`, BP diastolic `30–160`, pulse `20–250`, temperature `30.0–45.0` °C, weight `1.0–400.0` kg, SpO2 `50–100`%).
- Each visit supports up to 20 medicines (`prescriptions`).
- The patient timeline displays visits from all linked hospitals with a `Hospital verified` badge.

## Hospital Role Rules

| Role | Create patients | List hospital patients (name & MV-ID only) | Read hospital visits | Create visits |
| --- | --- | --- | --- | --- |
| `HOSPITAL_ADMIN` | Yes | Yes (plus manage staff) | No (`404`) | No (`404`) |
| `FRONT_DESK` | Yes | Yes | No (`404`) | No (`404`) |
| `DOCTOR` | No (`404`) | Yes | Yes | Yes |
| `NURSE` | No (`404`) | Yes | Yes | No (`404`) |
| `LAB_TECH` | No (`404`) | No (`404`) | No (`404`) | No (`404`) |

Anyone without access (wrong role, inactive staff or hospital, unlinked patient, or non-member) receives `404` instead of `403` so profile and hospital existence is never leaked.

## Family Access

- Only an active `OWNER` or `GUARDIAN` can share a profile, view its access list, update permissions, cancel a pending invite, or revoke active access (other roles and strangers receive `404`; the `OWNER` grant cannot be modified or removed).
- Sharing sends an invite to a 10-digit mobile number with role `FAMILY` and status `PENDING` (creating an account behind the scenes if the mobile is not registered yet, without revealing whether one existed).
- A `PENDING` invite grants no profile or visit access until the invited account logs in and clicks **Accept**; **Decline** revokes the invite so it can be re-shared later.
- Each share has three permissions—**View** (checked by default), **Download** (unchecked), and **Emergency QR** (unchecked)—which can be changed later on non-`OWNER` grants.
- Shares accept an optional name (max 100 characters) and relation; labels are shown only to `OWNER` and `GUARDIAN` (not the invited person), never logged or audited, and cannot be edited (cancel or revoke, then share again).
- Managers can **Cancel** a `PENDING` invite or **Revoke** an `ACTIVE` grant; revocation takes effect on the very next request (`404`), and share, accept, decline, permission update, cancel, and revoke events are written to the append-only audit log.
- `FAMILY` (and `VIEWER`) members do not see masked Aadhaar (`aadhaarMasked` is `null` and the Masked Aadhaar row is hidden in the UI; only `OWNER` and `GUARDIAN` see it).
- Active non-`OWNER` members without **View** permission still see the profile card, but reading visits returns `404`.

## Session Handling

- When the app starts without an in-memory access token but with a stored refresh token, it refreshes the access token once using a single shared in-flight refresh request so concurrent calls never reuse rotated tokens.
- If the refresh token is rejected (`400`, `401`, or `403`), tokens are cleared and the user is signed out.
- On `429`, `5xx`, or network errors, the app keeps the session and shows `"Server is waking up. Please try again."` with a **Retry** button.

## Security Notes

- OTPs (HMAC-SHA256) and refresh tokens (SHA-256) are stored hashed, never in plain text.
- Reusing a rotated or revoked refresh token revokes all active sessions for that account.
- Demo Aadhaar numbers are never stored in full—only the last 4 digits (`XXXX XXXX 1234`) and an HMAC-SHA256 hash (for duplicate checks) are saved.
- Strangers without access (and non-super-admins on admin endpoints) receive `404` instead of `403` so profile and hospital existence is not leaked.
- All claim failures return the same `404` response and generic error message, whether a field did not match or the 5-attempt lockout was reached.
- A PostgreSQL trigger blocks `UPDATE` and `DELETE` on `audit_logs`, keeping the audit log append-only.

## Tech Stack

- **Current:** Java 21, Spring Boot 3, Spring Security, PostgreSQL, Flyway, React, Vite, Tailwind, Docker, GitHub Actions, Testcontainers, Vitest, Render, Neon
- **Planned:** emergency QR, document upload, AI summaries

## Testing and CI

- **Automated tests:** 95 backend tests (JUnit 5 + Testcontainers) and 80 frontend tests (Vitest + React Testing Library).
- **CI (`.github/workflows/ci.yml`):** Runs on pushes to `main` and on pull requests with two jobs:
  - `build`: builds and verifies the backend using `./mvnw -B verify` (Java 21).
  - `frontend`: runs `npm ci`, `npm test`, and `npm run build` in `frontend/` (Node 24).

## Run Locally

1. Copy `infra/.env.example` to `infra/.env` and configure values for `DB_NAME`, `DB_USER`, `DB_PASSWORD`, `DB_SSLMODE`, `OTP_HMAC_SECRET`, `AADHAAR_HMAC_SECRET`, `JWT_SECRET`, `DEMO_MODE`, and `SUPER_ADMIN_MOBILES` (and optional `DB_HOST`, `DB_PORT`, and `PORT` if overriding defaults).
2. Start PostgreSQL from the repository root:

```powershell
docker compose --env-file infra/.env -f infra/docker-compose.dev.yml up -d postgres
```

3. Load the variables from `infra/.env` into your PowerShell session, then start the backend from `backend`:

```powershell
cd backend
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.jvmArguments=-Duser.timezone=Asia/Kolkata"
```

4. In another terminal, start the frontend from `frontend`:

```powershell
cd frontend
npm install
npm run dev
```

5. Optionally, from the repository root, run `scripts/seed-demo.ps1` to seed fictional hospitals, staff, and patient profiles (see `scripts/README.md` for required `DEMO_MODE` and `SUPER_ADMIN_MOBILES` setup):

```powershell
.\scripts\seed-demo.ps1
```

## Limitations

- Dummy data only
- Demo OTP shown on screen instead of real SMS delivery
- No real Aadhaar or UIDAI verification (demo Aadhaar numbers start with `0`)
- Demo Aadhaar is required at the hospital desk, so a patient without Aadhaar (for example, a child) cannot be registered at the desk
- Hospital registration numbers are not verified
- Doctor specializations are self-declared and unverified
- Doctor specialization cannot be edited for an existing staff member; they must be removed and added again, and old visits keep the old value
- `Download` and `Emergency QR` permissions are saved on access grants, but those features are not enforced or built yet
- Sharing a profile has no rate limit
- The family access list shows masked mobile numbers, plus the optional name and relation typed by the person sharing (never looked up from the invited account; full mobile numbers are never shown)
- There is no way yet to make someone a `GUARDIAN` (all shares receive role `FAMILY`)
- A pending invite shows the profile's full name to the invited mobile number before acceptance, so a mistyped mobile number reveals that name
- Free-tier services and database sleep after inactivity and return `502` while waking up
- Neon runs PostgreSQL 18 while Flyway's tested version is older (logs a `WARN` at startup)
- Demo mode lets anyone log in with any 10-digit mobile number, so do not enter real personal or medical data
- Not medical advice
