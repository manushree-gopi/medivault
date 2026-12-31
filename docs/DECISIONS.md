# MediVault Architecture & Project Decisions

## 1. Identity
An account is a login (mobile + OTP), while a profile represents a person, and medical data belongs to a profile rather than a mobile number. A profile can be `UNCLAIMED` (hospital-created) or `ACTIVE`; claiming requires a matching mobile number plus date of birth, caps at 5 wrong tries, and returns the same 404 for every failure.

## 2. Aadhaar
The project uses DEMO numbers only and never stores the full Aadhaar number. Keep only the last 4 digits and an HMAC-SHA256 hash (keyed by an environment secret) for duplicate checks; real UIDAI verification is a future enhancement.

## 3. OTP
Demo mode returns the OTP in the API response; persisted OTPs are stored hashed and expire in 5 minutes. Requests are limited to 3 per mobile in 10 minutes, with a maximum of 5 wrong verification tries.

## 4. Tokens
Access JWTs last 15 minutes and hold only the account ID (`sub`). Refresh tokens last 7 days, are stored hashed, rotate on every use, and reusing an old one revokes all tokens for that account.

## 5. Access control
A caller without access to a profile receives 404 rather than 403 so profile existence is never leaked. Every protected profile endpoint must verify `profile_access`.

## 6. Privacy
Never log OTPs, tokens, full mobile numbers, or Aadhaar numbers.
DOCTOR and NURSE can list the hospital's patients (name and MV-ID only, no clinical data); creating patients stays FRONT_DESK and HOSPITAL_ADMIN only.

## 7. Process
Use one feature branch per step and do not merge database changes into `main` until the cloud database is set up, because Render deploys `main` automatically. All data is dummy data and the project is a prototype.

## 8. Local setup
On Windows PowerShell, use `.\mvnw.cmd`, run the app with `-Duser.timezone=Asia/Kolkata`, and configure all secrets strictly as environment variables.

## 9. Claim rules
A patient claims a hospital-created profile in the app using its MV-ID plus the details the hospital recorded: mobile (matching the login mobile), date of birth, and demo Aadhaar, skipping any detail not recorded. Wrong attempts are capped at 5, and every failure returns the same 404.

## 10. Hospital flow
Hospitals create `UNCLAIMED` profiles first (Module A), patients claim them (Module B), and hospitals then add visits and treatments (Module C). Hospital staff log in with mobile + OTP like everyone else and link to a hospital through a `hospital_staff` table.

## 11. Family access
The owner can share a profile with any mobile number (parents, guardian, or anyone); when sharing, the owner picks three separate checkboxes: View (ticked by default), Download (unticked), and Emergency QR (unticked), and can change them later. Without View, visits are not readable, while Emergency QR permission still allows creating an Emergency Summary QR. Only `OWNER` and `GUARDIAN` can grant access, and access is one direction only: the person whose records they are does the sharing. A new share gets role `FAMILY`; how `GUARDIAN` is assigned is not decided yet.

A share starts as `PENDING` and gives no access until the invited person logs in and accepts it. If the mobile has no account, one is created at share time, and the response must be the same whether or not the account existed. The owner can cancel a pending invite and revoke accepted access, revoking takes effect on the very next request, and every view, grant, and revoke is written to an audit log.

## 12. Emergency QR
Anyone with Emergency QR permission can create a QR for a doctor even when the owner cannot (such as after an accident), showing only an Emergency Summary. Each link expires in 20 minutes without extension, a profile allows at most 3 active links, owner and family are notified on every scan, and doctor and hospital names are self-declared rather than verified.

## 13. Mobile number change
Because medical data belongs to the profile, a new mobile gets a new account as `OWNER` and the old account loses access; normal changes require OTP on both numbers. If the old number is lost, it requires MV-ID, demo Aadhaar, date of birth, a new-number OTP, `OWNER` or `GUARDIAN` approval or an in-person hospital front-desk check, and a 24-hour cooling period; hospital staff can only request a change, never overwrite it.

## 14. Free-tools-only stack
The stack uses only free, no-credit-card services: Render free web service for the backend, Neon free Postgres (`pgvector`), GitHub Actions CI, and Gemini free tier for AI. Production uses database-backed rate limits (no Redis), a Postgres job table instead of SQS, a `StorageService` interface for files, and demo Aadhaar numbers starting with `0` so they cannot match real ones.

## 15. Honest limitations
The README must list key prototype limitations: simulated SMS (demo OTP), demo Aadhaar with no UIDAI verification, self-declared emergency accessor details, downloaded copies that cannot be recalled, and delays when the free Render instance sleeps.

## 16. Visits and prescriptions
Only `DOCTOR` staff of an active hospital can create visits, while `DOCTOR` and `NURSE` staff can read clinical visits of their own hospital; front desk and hospital admin staff cannot create or read visits and receive 404. Visits and prescriptions are immutable for now with no update or delete endpoints, patients with active profile access see visits from all linked hospitals, and recorded vitals have plausible-range checks.
