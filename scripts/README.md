# Local Demo Seed Script

> **Local development only — fictional data:** All names, mobile numbers, hospital registration numbers, and demo Aadhaar values in `seed-demo.ps1` are completely fictional. All demo Aadhaar numbers start with `0` and are never real UIDAI numbers.

`seed-demo.ps1` populates a local MediVault backend through the public REST API so every authentication, role, validation, and duplicate-detection rule still applies. It refuses to run against any host other than `localhost` or `127.0.0.1`.

## Prerequisites

1. Start local Postgres and dev services from the repository root:

   ```powershell
   docker compose -f infra/docker-compose.dev.yml up -d
   ```

2. Start the backend using your dev environment script (configured with `DEMO_MODE=true` and `SUPER_ADMIN_MOBILES=9000000001`, along with the required database, HMAC, and JWT environment variables and `-Duser.timezone=Asia/Kolkata` via `.\mvnw.cmd spring-boot:run`).
   - `DEMO_MODE=true` is required because the script reads `demoOtp` from `/api/auth/otp/request`.
   - `SUPER_ADMIN_MOBILES=9000000001` is required so super-admin approval does not return `404`.

## Usage

From the repository root in PowerShell:

```powershell
.\scripts\seed-demo.ps1
```

To target a different local port or `127.0.0.1`:

```powershell
.\scripts\seed-demo.ps1 -BaseUrl http://127.0.0.1:8080
```

## What It Seeds

- **Super admin:** `9000000001`
- **Kaveri Care Hospital (`DEMO-KCH-001`, Salem):**
  - Admin: `Meenakshi Raghavan` (`9000000102`)
  - Staff: `Divya Lakshmi` (`9000000104`, `FRONT_DESK`), `Dr. Arvind Sekar` (`9000000105`, `DOCTOR`)
  - Patients (created by `Divya Lakshmi`): `Priya Venkatesan`, `Suresh Kumar`, `Lakshmi Narayanan`, `Rahul Prakash`
- **Annai Velan Multispeciality Hospital (`DEMO-AVM-002`, Coimbatore):**
  - Admin: `Karthik Subramanian` (`9000000103`)
  - Staff: `Dr. Nandhini Balaji` (`9000000106`, `DOCTOR`)
  - Patient (created by `Karthik Subramanian`): `Fatima Begum`

At the end, the script prints a summary table with each patient's name, generated `MV-ID`, status, login mobile, and hospital (without printing Aadhaar numbers, OTPs, or tokens).

## Re-running Notes

- Existing hospitals are detected via `GET /api/hospitals/mine`, and existing approvals, staff members, and patients return HTTP `409`, which the script logs and skips.
- The backend limits OTP requests to **3 per mobile every 10 minutes**, so running the script more than 3 times within 10 minutes will hit HTTP `429` until the window resets.
