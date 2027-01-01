# MediVault Architecture & Project Decisions

## 1. Identity
An account is a login (mobile + OTP), while a profile represents a person, and medical data belongs to a profile rather than a mobile number. A profile can be `UNCLAIMED` (hospital-created) or `ACTIVE`; claiming requires a matching mobile number plus date of birth, caps at 5 wrong tries, and returns the same 404 for every failure.

*Update (approved 2026-12-31, NOT built):* Decision 17 and Decision 22 (approved 2027-01-01, NOT built) limit `MV-ID` claiming to the first hospital record (one person = one `MV-ID` and one profile; the creating hospital needs no Hospital Patient ID and is confirmed automatically, unclaimed patients claim with `MV-ID` first, and later hospitals link via a Hospital Patient ID entered only by the profile `OWNER`). Decision 18 and Decision 22 prevent creating a duplicate `UNCLAIMED` person when the same demo Aadhaar matches DOB and gender (rejecting mismatches or same mobile + DOB + name with a different Aadhaar, and allowing a no-Aadhaar profile to link via `MV-ID` + DOB + gender).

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

*Update (approved 2027-01-01, NOT built):* Under Decision 22, until a later hospital's link is confirmed, the desk sees only the name it typed, the Hospital Patient ID, and "Not linked yet"; no `MV-ID` or earlier stored detail is returned.

## 7. Process
Use one feature branch per step and do not merge database changes into `main` until the cloud database is set up, because Render deploys `main` automatically. All data is dummy data and the project is a prototype.

## 8. Local setup
On Windows PowerShell, use `.\mvnw.cmd`, run the app with `-Duser.timezone=Asia/Kolkata`, and configure all secrets strictly as environment variables.

## 9. Claim rules
A patient claims a hospital-created profile in the app using its MV-ID plus the details the hospital recorded: mobile (matching the login mobile), date of birth, and demo Aadhaar, skipping any detail not recorded. Wrong attempts are capped at 5, and every failure returns the same 404.

*Replaced in part by Decision 17 (approved 2026-12-31, NOT built) and Decision 18 (approved 2026-12-31; mandatory Aadhaar at desk built):* Decision 17 replaces claiming subsequent hospital records via `MV-ID` (only the first record is claimed with `MV-ID`; later hospitals link once via Hospital Patient ID). Decision 18 makes demo Aadhaar mandatory at front-desk registration (existing profiles created earlier without Aadhaar still skip it on claim). Under Decision 22 (approved 2027-01-01, NOT built), unclaimed patients still claim with `MV-ID` first (the `MV-ID` claim lockout is unchanged), only the profile `OWNER` can enter a later hospital's Hospital Patient ID (wrong ID returns generic "not found", 5 wrong tries means wait 15 minutes), and linking an existing profile without Aadhaar at the desk via `MV-ID` + DOB + gender (5 wrong tries means wait 15 minutes) is an exception to Decision 18.

## 10. Hospital flow
Hospitals create `UNCLAIMED` profiles first (Module A), patients claim them (Module B), and hospitals then add visits and treatments (Module C). Hospital staff log in with mobile + OTP like everyone else and link to a hospital through a `hospital_staff` table.

*Replaced in part by Decisions 17, 18, and 19 (approved 2026-12-31, NOT built):* Decision 18 and Decision 22 (approved 2027-01-01, NOT built) replace always creating a new `UNCLAIMED` profile in Module A when the person already exists (matching demo Aadhaar + DOB + gender links to the existing profile, mismatches or same mobile + DOB + name with a different Aadhaar are rejected generically, profiles without Aadhaar link via `MV-ID` + DOB + gender as an exception to Decision 18, and the same hospital registering the same person again gets "Already registered"). Decision 17 and Decision 22 auto-confirm the creating hospital's link (no Hospital Patient ID needed), add one-time Hospital Patient ID linking by the profile `OWNER` for later hospitals (while allowing that hospital's doctor to add Module C visits before confirmation, visible to the patient only after entry), and Decision 19 adds front-desk demo OTP verification at registration.

## 11. Family access
The owner can share a profile with any mobile number (parents, guardian, or anyone); when sharing, the owner picks three separate checkboxes: View (ticked by default), Download (unticked), and Emergency QR (unticked), and can change them later. Without View, visits are not readable, while Emergency QR permission still allows creating an Emergency Summary QR. Only `OWNER` and `GUARDIAN` can grant access, and access is one direction only: the person whose records they are does the sharing. A new share gets role `FAMILY`; how `GUARDIAN` is assigned is not decided yet.

A share starts as `PENDING` and gives no access until the invited person logs in and accepts it. If the mobile has no account, one is created at share time, and the response must be the same whether or not the account existed. The owner can cancel a pending invite and revoke accepted access, revoking takes effect on the very next request, and every view, grant, and revoke is written to an audit log.

*Replaced in part by Decision 21 (approved 2026-12-31, NOT built); extended by Decision 11b (approved 2026-12-31, built):* Decision 11b adds optional name and relation labels on a share (never logged or audited). Decision 21 replaces "Emergency Summary QR" with one unified QR type (full history by default with an optional from-to date range).

## 11b. Name and relation labels on a share
*Status: approved 2026-12-31, built.*

Extending Decision 11, the sharer may type an optional name (max 100 characters) and pick an optional relation (`Father`, `Mother`, `Spouse`, `Son`, `Daughter`, `Brother`, `Sister`, `Other`). Shown only to `OWNER` and `GUARDIAN`; the invited person does not see it. Never looked up from the other account, never logged or audited. No edit in the first version. No extra permission.

## 12. Emergency QR
Anyone with Emergency QR permission can create a QR for a doctor even when the owner cannot (such as after an accident), showing only an Emergency Summary. Each link expires in 20 minutes without extension, a profile allows at most 3 active links, owner and family are notified on every scan, and doctor and hospital names are self-declared rather than verified.

*Replaced in part by Decision 21 (approved 2026-12-31, NOT built):* Decision 21 replaces "showing only an Emergency Summary" and "doctor and hospital names are self-declared rather than verified" with one QR type opened only by a logged-in, active `DOCTOR` of an approved MediVault hospital (view only, full history by default with an optional from-to date range, can be stopped early, every scan audited). Kept from Decision 12: created by the patient or a person with Emergency QR permission, 20-minute expiry with no extension, max 3 active links, and patient and family notified on every scan (plus 256-bit random token stored only as SHA-256 and rate limited).

## 13. Mobile number change
Because medical data belongs to the profile, a new mobile gets a new account as `OWNER` and the old account loses access; normal changes require OTP on both numbers. If the old number is lost, it requires MV-ID, demo Aadhaar, date of birth, a new-number OTP, `OWNER` or `GUARDIAN` approval or an in-person hospital front-desk check, and a 24-hour cooling period; hospital staff can only request a change, never overwrite it.

## 14. Free-tools-only stack
The stack uses only free, no-credit-card services: Render free web service for the backend, Neon free Postgres (`pgvector`), GitHub Actions CI, and Gemini free tier for AI. Production uses database-backed rate limits (no Redis), a Postgres job table instead of SQS, a `StorageService` interface for files, and demo Aadhaar numbers starting with `0` so they cannot match real ones.

## 15. Honest limitations
The README must list key prototype limitations: simulated SMS (demo OTP), demo Aadhaar with no UIDAI verification, self-declared emergency accessor details, downloaded copies that cannot be recalled, and delays when the free Render instance sleeps.

*Replaced in part by Decision 21 (approved 2026-12-31, NOT built):* Decision 21 replaces "self-declared emergency accessor details" with the limitation that a doctor opening a QR is only as verified as the hospital admin who added them.

*Update (approved 2027-01-01, NOT built):* Decision 22 adds prototype limitations for second-hospital linking: the demo Hospital Patient ID is shown on screen (no SMS); a hospital can infer that a person already exists; a wrongly typed Aadhaar can attach visits to another profile, hidden until the Hospital Patient ID is entered; a wrong DOB or gender from the first hospital cannot be fixed (no profile edit); and there is no recovery for an `MV-ID` lost before claiming.

## 16. Visits and prescriptions
Only `DOCTOR` staff of an active hospital can create visits, while `DOCTOR` and `NURSE` staff can read clinical visits of their own hospital; front desk and hospital admin staff cannot create or read visits and receive 404. Visits and prescriptions are immutable for now with no update or delete endpoints, patients with active profile access see visits from all linked hospitals, and recorded vitals have plausible-range checks.

*Update (approved 2026-12-31, NOT built):* Decision 17 and Decision 22 (approved 2027-01-01, NOT built) specify that the creating hospital's link is confirmed automatically (and existing links are backfilled as confirmed), while at a later hospital that hospital's doctor may add visits before the link is confirmed and the patient sees past and future visits from that hospital only after the profile `OWNER` enters the Hospital Patient ID. Decision 20 states explicitly that another hospital's history reaches a doctor only through the patient's QR (Decision 21).

## 17. Lifelong MV-ID and per-hospital Patient ID
*Status: approved 2026-12-31, NOT built.*

One person has one lifelong `MV-ID` and one profile. The first (creating) hospital needs no Hospital Patient ID—its link is confirmed automatically (and existing links are backfilled as confirmed), and the first record is claimed with the `MV-ID` (updating Decisions 1, 9, and 10). Each later hospital gives that person a Hospital Patient ID (format like `HP-7QK4M2XD`, random, unique across all hospitals, does not expire). Only the profile `OWNER` can enter that Hospital Patient ID once in the app (unclaimed patients claim with the `MV-ID` first); that hospital's doctor may add visits before the ID is entered, and the patient sees past and future visits from that hospital only after the ID is entered (connecting with Decision 16; full rules in Decision 22, approved 2027-01-01, NOT built).

## 18. Mandatory demo Aadhaar and deduplication at front desk
*Status: approved 2026-12-31; mandatory demo Aadhaar at the desk is built, linking an existing person is NOT built.*

Demo Aadhaar is mandatory at the front desk (replacing the optional-Aadhaar skipping rule in Decision 9 for front-desk registration; built). If the same Aadhaar already exists with matching DOB and gender, no new person is created (replacing the always-create-new-`UNCLAIMED`-profile assumption in Decisions 1 and 10); the hospital gets a link to the existing person with a Hospital Patient ID, and the desk is not shown that person's existing data—until confirmed, the desk sees only the name it typed, the Hospital Patient ID, and "Not linked yet", with no `MV-ID` or earlier stored detail returned (NOT built; duplicate Aadhaar currently returns 409). DOB or gender mismatch, or same mobile + DOB + name with a different Aadhaar (including an existing profile with no Aadhaar), is rejected with generic `"Details don't match, please check"` revealing no stored value. As an exception to mandatory Aadhaar at the desk, an existing profile without Aadhaar is linked using `MV-ID` + DOB + gender (5 wrong tries means wait 15 minutes). Same hospital registering the same person again gets `"Already registered"` with the Hospital Patient ID and link status and creates nothing new; a different mobile still links without overwriting profile name or mobile (full rules in Decision 22, approved 2027-01-01, NOT built).

## 19. Front-desk demo OTP verification
*Status: approved 2026-12-31, NOT built.*

Front desk registration needs a demo OTP from the mobile typed at the desk (extending Module A in Decision 10, using demo OTP per Decision 3). This does not prove the mobile is linked to Aadhaar; no UIDAI.

## 20. Cross-hospital staff visibility
*Status: approved 2026-12-31, NOT built.*

A hospital's staff normally see only their own hospital's visits (reinforcing Decision 16). Another hospital's history is visible only through the patient's QR (Decision 21).

## 21. Unified QR access
*Status: approved 2026-12-31, NOT built.*

One QR type, replacing Decision 12 where they differ (and updating the "Emergency Summary QR" wording in Decision 11 and the self-declared emergency accessor limitation in Decision 15). Created by the patient or a person with Emergency QR permission. Opened only by a logged-in, active `DOCTOR` of an approved MediVault hospital. View only, full history by default with an optional from-to date range, 20 minutes, can be stopped early, every scan audited, patient and family notified. Keep from Decision 12: 256-bit random token stored only as SHA-256, max 3 active, rate limited, no extension. A doctor is only as verified as the hospital admin who added them.

## 22. Linking a patient to a second hospital
*Status: approved 2027-01-01, NOT built.*

Approved rules for linking an existing patient profile to a second (or later) hospital (extending Decisions 1, 6, 9, 10, 15, 16, 17, 18, and 20):

1. **One profile and Hospital Patient ID:** One person = one `MV-ID` and one profile. Each later hospital gets a Hospital Patient ID (format like `HP-7QK4M2XD`, random, unique across all hospitals, does not expire). The first hospital needs none. The desk screen shows the Hospital Patient ID; no SMS is sent, and the desk can see it again.
2. **Matching demo Aadhaar:** Same demo Aadhaar with matching DOB and gender creates no new profile and links the existing one. A DOB or gender mismatch is rejected with generic `"Details don't match, please check"`, revealing no stored value.
3. **Conflicting Aadhaar on matching identity details:** Same mobile + DOB + name with a different Aadhaar (including an existing profile with no Aadhaar) gets the same generic `"Details don't match, please check"` rejection.
4. **Existing profile without Aadhaar (exception to Decision 18):** The desk links a profile without Aadhaar using `MV-ID` + DOB + gender; 5 wrong tries means wait 15 minutes.
5. **Claiming and confirmation:** Only the profile `OWNER` can enter the Hospital Patient ID. That hospital's doctor may add visits before the ID is entered; the patient sees past and future visits from that hospital only after the ID is entered. Unclaimed patients claim with the `MV-ID` first.
6. **Desk visibility before confirmation:** Until the link is confirmed, the desk sees only the name it typed, the Hospital Patient ID, and `"Not linked yet"`. No `MV-ID` or earlier stored detail is returned.
7. **Wrong Hospital Patient ID and lockouts:** Entering a wrong Hospital Patient ID returns the same generic `"not found"`; 5 wrong tries means wait 15 minutes. The `MV-ID` claim lockout (Decisions 1 and 9) is unchanged.
8. **Duplicate registration at the same hospital:** The same hospital registering the same person again sees `"Already registered"` with the Hospital Patient ID and link status; nothing new is created.
9. **Auto-confirmation, backfill, and profile fields:** The creating hospital's link is confirmed automatically, and existing links are backfilled as confirmed. A different mobile at a later hospital still links; the profile name and mobile are never overwritten.
10. **Cross-hospital doctor access:** Another hospital's history reaches a doctor only through the patient's QR (Decisions 20 and 21).

*Later (not part of this step):* child without Aadhaar, check-in, QR.

*Limitations to record:* the demo Hospital Patient ID is shown on screen; a hospital can infer that a person already exists; a wrongly typed Aadhaar can attach visits to another profile, hidden until the Hospital Patient ID is entered; a wrong DOB or gender from the first hospital cannot be fixed (no profile edit); and there is no recovery for an `MV-ID` lost before claiming.

## Open questions
*Status: open, NOT decided.*

- Child without Aadhaar (registering a child without Aadhaar is later; linking an existing profile without Aadhaar at the desk is decided in Decision 22).
- Hospital owner details and lab or clinic types at registration.
- Self-registration through "Add profile" can still create a profile without demo Aadhaar, and so a possible duplicate person.
