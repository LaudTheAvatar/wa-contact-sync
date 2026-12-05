# WA Contact Sync

WA Contact Sync is a lightweight Android application designed to automatically discover, save, and organize contacts from WhatsApp and WhatsApp Business notifications.

## Features

- **Automatic Capture:** Monitors incoming WhatsApp notifications and identifies unsaved phone numbers and display names.
- **Smart Naming:** Extracts real names from message content (e.g., "Hi, my name is John").
- **Google Account Sync:** Saves discovered contacts directly to a selected Google account for automatic cloud synchronization.
- **Accessibility Scanner:** Optional read-only scanner to recover contacts from visible WhatsApp chat lists and headers.
- **Export & Backup:** Export captured contacts to VCF (vCard) or CSV formats.
- **Duplicate Prevention:** Uses Android's native `PhoneLookup` and normalized E.164 formatting to prevent duplicate entries.
- **Activity Log:** Keeps a record of discovery events and save statuses.

## Technical Requirements

- **Language:** Kotlin 2.0.21
- **Target SDK:** 35 (Android 15)
- **Min SDK:** 26 (Android 8.0)
- **Architecture:** Clean Architecture with Room, Flow, and ViewModel.
- **Gradle:** 8.11.1
- **AGP:** 8.7.3

## How to Build

The project includes a Gradle wrapper. You do not need to have Gradle installed globally.

### Linux/macOS
```bash
./gradlew assembleDebug
```

### Windows
```powershell
.\gradlew.bat assembleDebug
```

The debug APK will be generated at: `app/build/outputs/apk/debug/app-debug.apk`

## Usage Instructions

1. **Permissions:** Upon first launch, the app will request Contact and Account permissions.
2. **Notification Access:** Enable the "WA Contact Capture Service" in Android's Notification Listener settings when prompted.
3. **Accessibility (Optional):** Enable the "WA Conversation Scanner" in Accessibility settings for historical/chat-list scanning.
4. **Dashboard:** Monitor "Discovered", "Saved", and "Pending" contacts from the main dashboard.
5. **Actions:** Tap on a contact in the list to manually Save, Ignore, or Delete it.

## Privacy & Security

- **Local Processing:** All contact identification and name extraction happens locally on the device.
- **No Internet Permission:** The application does not declare the `INTERNET` permission, ensuring no data is transmitted to external servers.
- **Read-Only Accessibility:** The accessibility service does not perform clicks or typing; it only reads visible text to identify phone numbers.

## License

Personal Productivity Tool - MIT License.
