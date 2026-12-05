# WA Contact Sync

A local-only Android app that turns WhatsApp and WhatsApp Business notifications into
real device contacts — without guessing numbers, without groups, and without sending
anything off the phone.

## What it does

- **Captures unsaved senders from notifications.** A notification listener reads only
  notifications posted by `com.whatsapp` and `com.whatsapp.w4b`.
- **Never invents a number.** A contact is captured only when a phone number is actually
  present in the notification (title, messaging-style sender, or message text). Saved
  contacts normally hide the number, so they are simply skipped.
- **Skips groups.** Group conversations and group-summary notifications are filtered out
  before any parsing happens.
- **Deduplicates twice.** First against captures stored by the app (unique normalized
  number), then against the device address book through `ContactsContract.PhoneLookup`.
  Numbers are normalized to E.164 with libphonenumber.
- **Names conservatively.** Naming order is:
  1. a confident real name extracted from message text ("my name is …"),
  2. the WhatsApp push name from the notification title,
  3. the normalized phone number.

  The push name is always preserved as metadata even when a better name is used.
- **Optional read-only screen scanner.** An accessibility service can read phone numbers
  that are fully visible on WhatsApp screens (chat list, chat header, contact info). It
  never clicks, types, scrolls, or opens chats. It is off unless you enable it in both
  Android settings and the app.
- **Configurable naming.** Contact prefix defaults to `WA - `, can be changed or turned
  off. Tags and notes are stored per contact (default tags: Unknown, Lead, Customer,
  Friend, Business, Follow up).
- **Review workflow.** Choose automatic saving or review-before-saving. From the
  dashboard you can save, ignore, retry, edit, delete, rename the linked device contact,
  or undo a save.
- **Honest account handling.** New contacts are written as raw contacts to a Google
  account selected with `AccountManager`, with a local-account fallback if the Google
  insert fails. Sync still depends on Android's Contacts sync being enabled.
- **Export and backup.** Export VCF or CSV, and create/restore a JSON backup of captured
  records, settings, and the activity log. Restores only keep a device-contact link when
  the raw contact still matches the normalized number.
- **Activity log.** The last 50 events are shown in the app and on the dashboard; history
  can be cleared without deleting contacts.

## What it cannot do (by design)

- It cannot read WhatsApp messages that never produce a notification, and it cannot
  recover the number of a sender saved in the address book.
- Notification text varies by WhatsApp version and Android OEM. If a notification does
  not contain a number, nothing is captured — that is intentional.
- The accessibility scanner only sees what is rendered on screen. Long lists require
  scrolling yourself; it does not scroll for you.
- Manufacturer battery management (especially Samsung) can pause any background
  listener. Exempting the app improves reliability but cannot guarantee it.
- Google Contacts sync is controlled by Android; the app requests a sync but cannot force
  a successful upload.
- There is no cloud service, no analytics, and no `INTERNET` permission.

## Requirements

| Component | Version |
| --- | --- |
| Kotlin | 2.0.21 |
| AGP | 8.7.3 |
| Gradle | 8.11.1 |
| JDK | 17 |
| minSdk / compileSdk / targetSdk | 26 / 35 / 35 |
| UI | XML layouts + ViewBinding (no Compose) |

## Build and test

The repository **does not commit `gradle/wrapper/gradle-wrapper.jar`**. CI generates it,
so a fresh clone stays free of binary blobs.

### GitHub Actions

`.github/workflows/build.yml` runs on every push and pull request to `main`:

1. Temurin JDK 17 + Gradle 8.11.1
2. `gradle wrapper --gradle-version 8.11.1`
3. `./gradlew testDebugUnitTest`
4. `./gradlew assembleDebug`
5. uploads `app-debug.apk`

### Local build

With Gradle 8.11.1 installed:

```bash
gradle wrapper --gradle-version 8.11.1
./gradlew testDebugUnitTest assembleDebug
```

On Windows:

```powershell
gradle wrapper --gradle-version 8.11.1
.\gradlew.bat testDebugUnitTest assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`

> If `gradle-wrapper.jar` is present from a previous run, the wrapper commands are not
> needed; `./gradlew` works directly.

## First-run setup

1. Launch the app and grant **Contacts** (read/write) and **Accounts** permissions.
2. Open **Settings → Notification access** and enable *WA Contact Capture Service*.
3. Optionally enable *WA Conversation Scanner* in Android accessibility settings, then
   turn on **Read-only screen scanner** in the app.
4. Select a Google account (or keep the local account fallback).
5. On Samsung, open **Settings → Battery → Background usage limits** and add
   *WA Contact Sync* to **Never sleeping apps**. The app links to the Samsung battery
   screen when it detects a Samsung device.

## Capture statuses

| Status | Meaning |
| --- | --- |
| `PENDING` | Captured, waiting for review (review-before-saving is on). |
| `SAVED` | Written to device contacts and linked to a raw contact. |
| `EXISTING` | Number is already in the device address book; no contact created. |
| `IGNORED` | You dismissed the record; it stays in history. |
| `FAILED` | Contact creation failed (permissions/account); retry from the detail sheet. |

## Privacy

- All parsing, normalization, naming and storage happen on the device.
- No `INTERNET` permission is declared.
- No analytics, ads, trackers, or third-party SDKs.
- The accessibility service is read-only and limited to WhatsApp packages.
- Backups and exports are written only where you choose through the Android document
  picker.

## Project layout

```
app/src/main/kotlin/com/wa/contactsync/
  data/          Room entities, DAOs, database, ContactsRepository
  domain/        Phone normalization, name extraction, rules, filters, export/backup
  service/       Notification listener, notification parser, accessibility scanner
  receiver/      Boot receiver
  ui/            Activities, ViewModel, adapters, dialogs
app/src/test/kotlin/com/wa/contactsync/   JVM unit tests
docs/            Research/feasibility and implementation status
```

## Tests

JVM unit tests cover:

- phone extraction and E.164 normalization,
- notification eligibility (packages, groups, group summaries),
- push-name extraction,
- conservative name extraction and blacklist behaviour,
- VCF/CSV escaping and JSON backup round-trip,
- contact filtering by text, status, source, tag and date.

Run with `./gradlew testDebugUnitTest`.

## License

Personal productivity tool — MIT License.
