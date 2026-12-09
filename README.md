# Kelkar's Tracker

An Android app and home-screen widget that keeps the family's insurance premiums in view.

- **Source of truth:** the "Insurance Details" Google Calendar. The app reads it from the phone's calendar storage and keeps no database of its own.
- **Widget:** the next unpaid premium, with plan, person and days left. The colour moves from blue to red as the date gets closer; it shows "PAY TODAY" on the day and "X days late" until marked paid.
- **Mark as paid:** adds `✅ Paid · ` to that year's occurrence in the calendar, so every phone updates.

## Calendar format

- Title: `Plan name - Person name`
- Description: one `Label: value` per line (HTML or plain text). The amount payable is the "plus applicable taxes" line when present, otherwise the first premium line.

## Building

Every push to `main` builds a signed APK on GitHub Actions and publishes it under **Releases**.
Signing uses the `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD` repository secrets (key alias `kelkars-tracker`).
