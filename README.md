# MediVault
[![CI](https://github.com/manushree-gopi/medivault/actions/workflows/ci.yml/badge.svg)](https://github.com/manushree-gopi/medivault/actions/workflows/ci.yml)

MediVault is a consent-based family health-records prototype for India, built with dummy data only.

## Live Demo

- Web: https://medivault-web-svab.onrender.com
- API health: https://medivault-api-pdnr.onrender.com/actuator/health
- Runs on free tiers, so the first request after inactivity can take up to a minute while the services and the database wake up.

## What Works Today

- Mobile + OTP login (demo OTP shown on screen)
- 15-minute JWT access tokens with 7-day rotating refresh tokens
- Family profiles (create, list, and switch active profile)
- Hospital registration with super admin approval
- Hospital staff roles (`HOSPITAL_ADMIN`, `FRONT_DESK`, `DOCTOR`, `NURSE`, `LAB_TECH`)
- Front desk creates an `UNCLAIMED` patient profile and receives an `MV-ID`
- Patient claims the profile with `MV-ID` + mobile + date of birth + demo Aadhaar (when recorded), with lockout protection after 5 wrong tries
- Append-only audit log

## Try It in 2 Minutes

1. **Register a hospital:** Open the web app, sign in with any 10-digit mobile number using the demo OTP shown on screen, go to **Hospital**, and register a hospital.
2. **Approve the hospital:** Sign in as the super admin (the super admin mobile number is set privately on the server), open `/admin/hospitals`, and approve the hospital.
3. **Add a patient as front desk:** Sign back in as the hospital admin, open the approved hospital, and optionally add a `FRONT_DESK` staff member on the **Staff** tab (or create the patient as `HOSPITAL_ADMIN`). Open the **Add patient** tab, enter fictional patient details (and an optional 12-digit demo Aadhaar starting with `0`), and copy the generated `MV-ID`.
4. **Claim the profile as the patient:** Log out, sign in with the patient's mobile number, open **Claim profile** (`/claim`), and enter the `MV-ID`, date of birth, and demo Aadhaar (if recorded).

## Security Notes

- OTPs (HMAC-SHA256) and refresh tokens (SHA-256) are stored hashed, never in plain text.
- Reusing a rotated or revoked refresh token revokes all active sessions for that account.
- Demo Aadhaar numbers are never stored in full—only the last 4 digits (`XXXX XXXX 1234`) and an HMAC-SHA256 hash (for duplicate checks) are saved.
- Strangers without access (and non-super-admins on admin endpoints) receive `404` instead of `403` so profile and hospital existence is not leaked.
- All claim failures return the same `404` response and generic error message, whether a field did not match or the 5-attempt lockout was reached.
- A PostgreSQL trigger blocks `UPDATE` and `DELETE` on `audit_logs`, keeping the audit log append-only.

## Tech Stack

- **Current:** Java 21, Spring Boot 3, Spring Security, PostgreSQL, Flyway, React, Vite, Tailwind, Docker, GitHub Actions, Testcontainers, Vitest, Render, Neon
- **Planned:** family access sharing, emergency QR, visits and prescriptions, document upload, AI summaries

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
- Hospital registration numbers are not verified
- Free-tier services and database sleep after inactivity
- Demo mode lets anyone log in with any 10-digit mobile number, so do not enter real personal or medical data
- Not medical advice
