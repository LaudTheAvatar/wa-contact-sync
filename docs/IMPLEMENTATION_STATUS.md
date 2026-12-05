# Implementation status

Last updated: 2026-12-05

## Build verification (local)

Performed on a clean Windows machine with:

- Microsoft OpenJDK 17.0.21
- Android SDK Platform 35, Build-Tools 35.0.0 (AGP also pulled 34.0.0)
- Gradle 8.11.1

Commands:

```text
gradle lintDebug testDebugUnitTest assembleDebug --no-daemon
```

Result: **BUILD SUCCESSFUL**

- Lint: 0 errors (remaining warnings are hardcoded UI copy, dependency update
  suggestions and an expected `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` policy warning).
- Unit tests: 37 tests, 0 failures, 0 errors.
- APK: `app/build/outputs/apk/debug/app-debug.apk` (~6.9 MB).

The repository still does not commit `gradle-wrapper.jar`; CI generates the wrapper
before building.

## Stage report

### Stage 1 — Foundations

Implemented:

- Kotlin/AGP/Gradle versions fixed at 2.0.21 / 8.7.3 / 8.11.1, JDK 17.
- min/compile/target SDK 26 / 35 / 35.
- XML layouts with ViewBinding; no Compose.
- Package structure: `data`, `domain`, `service`, `receiver`, `ui`.
- No `INTERNET` permission, no analytics or third-party network SDKs.
- Adaptive launcher icons, light/dark Material 3 theme, API 27 navigation-bar variant.

### Stage 2 — Domain logic

Implemented and unit tested:

- `PhoneNumberUtils`: E.164 normalization via libphonenumber, international pattern
  matching, date rejection, phone-only extraction (used by the scanner).
- `NotificationRules`: supported packages, group-summary filtering, push-name parsing.
- `NameExtractionUtils`: conservative one-to-three-word extraction with title-case
  confidence, common-word rejection and business-phrase blacklist.
- `ContactFilter`: text/status/source/tag/date filtering and distinct source/tag lists.

### Stage 3 — Data layer

Implemented:

- Room v2 with `captured_contacts`, `activity_logs`, `app_settings`.
- Unique index on `normalizedNumber`; migration 1→2 adds `pushName`,
  `nativeContactId`, `savedAt`, rebuilds `app_settings` for the renamed scanner flag,
  and removes duplicate numbers before creating the unique index.
- Counts for total/saved/pending/failed/existing, last saved timestamp, full backup
  queries, recent-50 log flow.
- `ContactsRepository`:
  - `PhoneLookup` duplicate detection,
  - raw-contact creation on the selected Google account with local fallback,
  - rename/delete of the app-created raw contact,
  - raw-contact/number verification for safe restore,
  - best-effort contacts sync request,
  - runtime contacts-permission check.

### Stage 4 — Capture services

Implemented:

- `WhatsAppNotificationParser` for both WhatsApp packages: MessagingStyle sender
  `Person` (API 28+), sender name, phone from title/sender/message text, push name,
  call category.
- `NotificationCaptureService`:
  - skips other packages, group conversations and group summaries,
  - 3-second dedupe key cache plus a processing mutex,
  - auto-capture setting, contacts-permission logging,
  - states `PENDING` / `SAVED` / `FAILED` / `EXISTING`, retry/revive logic,
  - tags, notes, account, activity log entries,
  - rebind on disconnect.
- `WhatsAppAccessibilityScanner`:
  - read-only, explicit opt-in, no clicks/typing/scroll,
  - copies visible node text synchronously and releases the tree,
  - phone-only extraction; numbers inside message bubbles are skipped unless a
    contact-info screen is detected or the node is in the top 35% header,
  - manual-scan request (`ScanRequest`) and 1.5-second throttle,
  - dedupe against the app database and the device address book.
- `BootReceiver` with `goAsync()` logging.

### Stage 5 — UI and workflow

Implemented:

- Dashboard: total, saved, pending, failed and existing counts, last capture time,
  notification/accessibility/account status, recent activity (last 3) with a “View all”
  link, search, multi-criteria filter dialog, manual scan, empty states.
- Contact detail dialog: edit name/tag/notes, save to contacts, ignore, delete (with
  optional device-contact removal), linked-contact rename.
- Save snackbar with **Undo**.
- Activity log screen with clear-history confirmation.
- Settings: permissions, notification access, accessibility scanner toggle and system
  link, battery exemption and Samsung battery shortcut, contacts permission, Google
  account picker, prefix/use-prefix, smart naming, auto-capture, review-before-saving,
  VCF/CSV export, JSON backup and restore, clear history.
- Settings are persisted on stop/exit after the initial load, so opening a system
  settings screen does not lose edits.

### Stage 6 — Export, backup and tests

Implemented:

- VCF 3.0 with escaping, `N`/`FN`/`TEL`/`CATEGORIES`/`NOTE`.
- CSV with quoting and newline flattening.
- JSON backup of contacts, settings and activity log; versioned format with rejection
  of foreign/newer files; restore merges by normalized number and only keeps device
  links that still match the number.
- Android SAF document pickers for all writes and restore reads.
- Tests:
  - `PhoneNumberUtilsTest` (8),
  - `NotificationFilteringTest` (9),
  - `NameExtractionUtilsTest` (9),
  - `ContactFilterTest` (5),
  - `ExportBackupUtilsTest` (6).

### Stage 7 — Documentation and CI

Implemented:

- `README.md` with setup, behaviour, limits, build/test and privacy sections.
- `docs/RESEARCH_AND_FEASIBILITY.md` (research, feasibility, risks).
- `.github/workflows/build.yml`: JDK 17, Gradle 8.11.1, wrapper generation, unit
  tests, debug APK, artifact upload.

## Known limitations / needs real-device verification

Not verifiable without a physical phone and a live WhatsApp account:

1. **Notification shapes.** WhatsApp changes extras between versions. The parser is
   deliberately conservative; verify on current WhatsApp and WhatsApp Business builds.
2. **Saved-contact notifications.** These normally hide the number, so they are skipped.
   Confirm no false captures occur.
3. **Group filtering.** Group summaries and `android.isGroupConversation` are filtered;
   verify community/group notification variants.
4. **Raw-contact creation.** Google account insert and local fallback should be tested
   on a device with two Google accounts, sync disabled, and no Google account.
5. **Samsung reliability.** Battery exemption and “Never sleeping apps” improve
   reliability but cannot guarantee it; test after reboot and after long idle periods.
6. **Accessibility scanner.** Screen structure differs by WhatsApp version and locale.
   Verify chat header, contact-info and business-info screens; confirm message bubbles
   are not captured.
7. **Call notifications.** Call category detection is best-effort.
8. **Restore safety.** Raw-contact link validation is implemented; test restoring a
   backup on a second device and after deleting the original device contact.
9. **Migration.** 1→2 migration is covered by code review only; install v1, add data,
   upgrade, and confirm settings and duplicate cleanup.
10. **RTL/localization.** UI copy is English-only; layouts use start/end where relevant.

## CI note

The workflow has not been executed in GitHub because the repository has no remote yet.
The same Gradle tasks pass locally with the versions listed above.
