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

## 7. Process
Use one feature branch per step and do not merge database changes into `main` until the cloud database is set up, because Render deploys `main` automatically. All data is dummy data and the project is a prototype.

## 8. Local setup
On Windows PowerShell, use `.\mvnw.cmd`, run the app with `-Duser.timezone=Asia/Kolkata`, and configure all secrets strictly as environment variables.
