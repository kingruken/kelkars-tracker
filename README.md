# Kelkar's Tracker

An Android app and home-screen widget that keeps the family's insurance premiums in view.

- **Source of truth:** the "Insurance Details" Google Calendar. The app reads it from the phone's calendar storage and keeps no database of its own.
- **Widget:** the next unpaid premium, with plan, person and days left. Blue while there's time (deepening to navy), red from 7 days out, "PAY TODAY" on the day and "X days late" until marked paid. The day count auto-sizes to the widget.
- **Reminders:** pop-up notifications at 9 AM the day before and on the due day (high-importance channels, exact alarm, rescheduled after a restart). The due-day one stays until the premium is marked paid.
- **Mark as paid:** adds `✅ Paid · ` to that year's occurrence in the calendar, so every phone updates.

## Calendar format

- Title: `Plan name - Person name`
- Description: one `Label: value` per line (HTML or plain text). The amount payable is the "plus applicable taxes" line when present, otherwise the first premium line.

## Building

Every push to `main` builds a signed APK on GitHub Actions and publishes it under **Releases**.
Signing uses the `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD` repository secrets (key alias `kelkars-tracker`).
