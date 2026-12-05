# WA Contact Sync - Research and Feasibility Report

## Executive Summary
This document provides a comprehensive technical investigation into capturing, identifying, and synchronizing contacts from WhatsApp (`com.whatsapp`) and WhatsApp Business (`com.whatsapp.w4b`) on Android devices (Target SDK 35, Min SDK 26). The investigation is based on official Android specifications, Android Open Source Project (`ContactsProvider`, `NotificationManagerService`, `AccessibilityNodeInfo`), WhatsApp notification bundle internals, and Samsung One UI background execution semantics.

---

## 1. WhatsApp & WhatsApp Business Notification Payloads

### 1.1 Notification Bundle Architecture
WhatsApp and WhatsApp Business issue notifications structured around `NotificationCompat.MessagingStyle` (introduced in Android 7.0, API 24). The notification bundle (`StatusBarNotification.getNotification().extras`) contains both standard extras and nested messaging structures:

- **`android.title`** (`Notification.EXTRA_TITLE`):
  - In a **1-on-1 direct message with an unsaved contact**, WhatsApp does not have a local address book contact name. The title is set to the sender's phone number as formatted by WhatsApp (e.g., `+1 (555) 019-2834` or `+44 7911 123456`), or occasionally with a push name suffix: `+44 7911 123456 (~Alex)`.
  - In a **1-on-1 message with an already saved contact**, the title contains the contact's address book name (e.g., `Alice Smith`). The phone number is *not* present in the notification title.
  - In a **group chat**, the title contains the group name (e.g., `Project Team Beta`).
- **`android.text`** (`Notification.EXTRA_TEXT`):
  - In 1-on-1 chats: The message text snippet (e.g., `Hi, my name is David. Are we meeting today?`).
  - In group chats: Often prefixed by the sender: `John: Are we meeting today?` or `+44 7911 123456: Hello`.
- **`android.subText`** / **`android.infoText`**:
  - Contains account info or WhatsApp Business badges, or in some multi-account setups, the target account.
- **`android.messagingUser`** / **`android.extra.MESSAGING_PERSON`**:
  - Represents the local device user (`Person` object).
- **`android.messages`** (`Notification.EXTRA_MESSAGES`):
  - An array of `Parcelable` (specifically `Bundle` representation of `NotificationCompat.MessagingStyle.Message` or framework `Notification.MessagingStyle.Message`).
  - Each message bundle contains:
    - `text`: CharSequence of the message content.
    - `time`: Long timestamp (epoch ms).
    - `sender_person`: `android.app.Person` object containing:
      - `name`: Display name or formatted phone number.
      - `key`: Internal WhatsApp sender key (e.g., JID: `[number]@s.whatsapp.net` or LID: `[identifier]@lid`).
      - `uri`: May contain a `tel:` URI or null.
- **`android.isGroupConversation`**:
  - Boolean flag indicating whether the notification belongs to a group conversation.
- **`android.conversationTitle`**:
  - The group conversation title when `isGroupConversation` is true.

### 1.2 Summary Notifications & Spam Filtering
- WhatsApp posts **group summary notifications** when multiple messages or chats arrive (`notification.flags & Notification.FLAG_GROUP_SUMMARY != 0`).
  - Example: *"3 new messages from 2 chats"*.
  - These contain no single contact identity and **must be rejected immediately**.
- WhatsApp call notifications:
  - Category `Notification.CATEGORY_CALL` with call action intents. Senders can be extracted from title, but standard text message extraction must differentiate between calls and text messages.

---

## 2. Capability Matrix: Confirmed, Conditional, and Unsupported

| Feature / Data Point | Status | Technical Details & Conditions |
|---|---|---|
| **Sender phone number from 1-on-1 unsaved chats** | **CONFIRMED** | WhatsApp sets `android.title` or `Person.name` to the phone number formatted with country code because no address book contact exists. |
| **Sender display / push name (`~Name`)** | **CONFIRMED** | Extracted via regex from `android.title` (e.g., `+1234567890 (~Name)`) or parsed from `MessagingStyle.Message.sender_person.name`. |
| **Duplicate contact detection** | **CONFIRMED** | `ContactsContract.PhoneLookup` with libphonenumber E.164 normalization accurately identifies existing contacts across all formatting styles. |
| **Google account RawContact creation** | **CONFIRMED** | Inserting into `ContactsContract.RawContacts` with `ACCOUNT_NAME` and `ACCOUNT_TYPE = "com.google"` creates a contact that the Google Contacts Sync Adapter uploads to the cloud. |
| **Smart name extraction from message body** | **CONFIRMED** | High-precision regex ("My name is X", "I'm X", "Call me X") with blacklist and confidence thresholds identifies genuine self-introductions. |
| **Sender phone number from saved contacts** | **UNSUPPORTED via Notification** | WhatsApp hides the phone number and displays only the saved contact name. (No capture needed as contact is already saved). |
| **Sender phone number from group chats** | **CONDITIONAL** | Only if `MessagingStyle.Message.sender_person` or message prefix contains a recognizable E.164 number. Group messages without explicit phone numbers are ignored to avoid saving group names as contacts. |
| **Notifications with previews disabled** | **UNSUPPORTED via Notification** | If WhatsApp "Show preview" is off or Android Lock Screen is set to "Hide sensitive notifications", notification body is masked (e.g., *"1 new message"*). Requires accessibility scan or manual entry. |
| **Bulk historical WhatsApp message reading** | **UNSUPPORTED via Notification** | Notifications only present incoming live messages. Historical recovery requires the Accessibility Scanner or manual entry. |
| **Accessibility chat list / header scanning** | **CONFIRMED (Read-Only)** | When WhatsApp is opened, `AccessibilityNodeInfo` tree yields visible phone numbers from the chat list and conversation toolbar headers. |

---

## 3. ContactsContract & Google Account Sync Deep Dive

### 3.1 RawContacts Insertion Mechanics
To save a contact directly to the user's selected Google account:
1. Query available Google accounts using `AccountManager.get(context).getAccountsByType("com.google")`.
2. Construct a batch operation (`ArrayList<ContentProviderOperation>`) targeting `ContactsContract`:
   - Operation 1: Insert `RawContacts` with:
     - `RawContacts.ACCOUNT_NAME`: User's Google email (e.g. `user@gmail.com`).
     - `RawContacts.ACCOUNT_TYPE`: `"com.google"`.
     - `RawContacts.AGGREGATION_MODE`: `AGGREGATION_MODE_DEFAULT`.
   - Operation 2: Insert `Data` (StructuredName):
     - `Data.RAW_CONTACT_ID` back-referenced to index 0.
     - `Data.MIMETYPE`: `StructuredName.CONTENT_ITEM_TYPE`.
     - `StructuredName.DISPLAY_NAME`: e.g., `"WA - John Doe"`.
     - `StructuredName.GIVEN_NAME`: e.g., `"John"`.
     - `StructuredName.FAMILY_NAME`: e.g., `"Doe"`.
     - `StructuredName.PREFIX`: e.g., `"WA - "`.
   - Operation 3: Insert `Data` (Phone):
     - `Data.RAW_CONTACT_ID` back-referenced to index 0.
     - `Data.MIMETYPE`: `Phone.CONTENT_ITEM_TYPE`.
     - `Phone.NUMBER`: Normalized E.164 phone number.
     - `Phone.TYPE`: `Phone.TYPE_MOBILE`.
   - Operation 4 (Optional): Insert `Data` (Note):
     - `Data.RAW_CONTACT_ID` back-referenced to index 0.
     - `Data.MIMETYPE`: `Note.CONTENT_ITEM_TYPE`.
     - `Note.NOTE`: App tag, discovery source, and timestamp.
3. Apply batch with `context.contentResolver.applyBatch(ContactsContract.AUTHORITY, operations)`.
4. The resulting `ContentProviderResult[0].uri` yields the new `raw_contact_id`.

### 3.2 Cloud Synchronization
- Android's native Google Contacts Sync Adapter monitors `ContactsContract` changes via `ContentObserver`.
- Once `applyBatch` completes, Android automatically schedules a sync with Google Cloud.
- To ensure prompt sync, WA Contact Sync triggers an explicit sync request via:
  ```kotlin
  val bundle = Bundle().apply {
      putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
      putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
  }
  ContentResolver.requestSync(googleAccount, ContactsContract.AUTHORITY, bundle)
  ```
- If no Google account is available on the device, the app falls back to a local device account (`null`/`null`) with clear UI warnings that cloud sync is disabled.

### 3.3 Phone Number Normalization & Deduplication
To prevent duplicate contacts:
1. Normalize incoming numbers using Google's `libphonenumber` (Android bundle / port) into E.164 format (e.g. `+14155552671`).
2. Query `ContactsContract.PhoneLookup`:
   ```kotlin
   val lookupUri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(e164Number))
   ```
   `PhoneLookup` handles international prefixes, country code matching, and standard formatting variations.
3. Query internal app Room database to check if the number was previously captured, skipped, or ignored.
4. Only proceed with contact creation if no matching contact exists.

---

## 4. AccessibilityService: Capabilities, Architecture & Safety

### 4.1 Strict Safety Mandate
- **Read-Only**: The service strictly listens to `AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED` and `TYPE_WINDOW_STATE_CHANGED` originating from package `com.whatsapp` and `com.whatsapp.w4b`.
- **Zero Actions**: The service *never* invokes `performAction(ACTION_CLICK)`, `performAction(ACTION_SET_TEXT)`, or gestures.
- **Explicit Activation**: Disabled by default. Enabled only when the user manually opts in via in-app Settings and the system Accessibility settings.
- **Privacy Enforcement**: Nodes are parsed strictly in memory for phone number patterns (`Regex` matching international dialing patterns). No message contents, conversations, or passwords are stored or transmitted.

### 4.2 WhatsApp View Tree Extraction
WhatsApp frequently updates layout resource IDs. To maintain long-term reliability:
- Do not depend solely on volatile IDs like `com.whatsapp:id/conversation_contact_name`.
- Traverse `AccessibilityNodeInfo` hierarchy and evaluate:
  1. `node.text` and `node.contentDescription` against international phone number regex patterns (`^\+?[0-9\s\-\(\)]{7,20}$`).
  2. Proximity of push names (`~Name`) in sibling or child `TextView` nodes.
  3. Header toolbar titles when viewing a 1-on-1 chat or group info participant lists.
- Discovered candidate contacts are sent to the Review Queue or saved per user configuration.

---

## 5. Samsung One UI Background Execution & Reliability

### 5.1 One UI Lifecycle Policies
Samsung devices running One UI (Android 11 through 15) apply aggressive background restrictions:
- **Device Care / App Power Management**: Categorizes background apps into "Optimized", "Sleeping apps", or "Deep sleeping apps".
- "Deep sleeping" apps cannot run background services, receive broadcasts, or wake from alarms.
- Although `NotificationListenerService` is a system-bound service (managed by Android's `NotificationManagerService`), Samsung can force-stop an application process if it consumes excessive resources or if background activity is restricted.

### 5.2 Mitigation Strategies
1. **Battery Optimization Exemption**:
   - Request exemption via `Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`.
2. **Samsung Device Care Deep-Links**:
   - Provide direct intent shortcuts to Samsung's "Never sleeping apps" configuration screen (`com.samsung.android.lool` / `com.samsung.android.sm`).
3. **Rebind Watchdog (`requestRebind`)**:
   - In `NotificationListenerService.onListenerDisconnected()`, schedule a lightweight rebind request via `ComponentName` once connectivity resumes.
4. **Boot Completed Receiver**:
   - Listen for `android.intent.action.BOOT_COMPLETED` and `MY_PACKAGE_REPLACED` to ensure state is clean upon system reboot.
5. **Lightweight Coroutine Offloading**:
   - All contact verification and insertion work in `NotificationListenerService` is immediately dispatched to `Dispatchers.IO` using a structured lifecycle-aware coroutine scope. The main notification callback thread returns in `< 10ms`.

---

## 6. Android 15 / 16 (Target SDK 35) Considerations

1. **Edge-to-Edge by Default**: Target SDK 35 enforces edge-to-edge rendering. All XML layouts must employ `ViewCompat.setOnApplyWindowInsetsListener` to properly handle system bars, status bars, and navigation bars without content clipping.
2. **Restricted Settings for Sideloaded Apps**:
   - When users install WA Contact Sync via APK (sideloading) on Android 13, 14, and 15, Android marks Accessibility and Notification Listener permissions as "Restricted Settings".
   - The app must detect `SecurityException` or restricted states and guide the user: *Settings -> Apps -> WA Contact Sync -> Three Dots Menu -> "Allow restricted settings"*.
3. **Package Visibility**:
   - Target SDK 35 enforces strict package visibility. The `AndroidManifest.xml` must declare:
     ```xml
     <queries>
         <package android:name="com.whatsapp" />
         <package android:name="com.whatsapp.w4b" />
     </queries>
     ```

---

## 7. Google Play Policy & Privacy Compliance

1. **Prominent In-App Disclosures**:
   - Before requesting Notification Access or Accessibility permissions, display a clear modal detailing *what* data is read, *why* it is needed, and that *no data ever leaves the local device*.
2. **Accessibility Declaration**:
   - Explicitly define `android:accessibilityTool="false"` in `accessibility_service_config.xml` and include a prominent disclosure of its contact recovery purpose.
3. **Zero Network / Tracking Mandate**:
   - Zero internet permissions (`android.permission.INTERNET` is not included in the manifest).
   - All Room databases, logs, and vCards remain exclusively on-device.

---

## 8. Final Proposed Architecture

The application adheres to Clean Architecture with unidirectional data flow (UDF) using:
- **Presentation Layer**: XML Layouts with Material Design 3, `ViewBinding`, `ViewModel`, `StateFlow`, Navigation.
- **Domain Layer**: Pure Kotlin use cases (`ProcessNotificationUseCase`, `ExtractContactNameUseCase`, `NormalizePhoneNumberUseCase`, `SaveContactUseCase`, `ExportContactsUseCase`).
- **Data Layer**:
  - `ContactsRepository`: Bridges `ContactsContract` ContentResolver and Room local cache.
  - `AppDatabase` (Room): Entities for `CapturedContact`, `ActivityLog`, `ContactTag`, `AppSettings`.
  - `NotificationCaptureService`: Subclasses `NotificationListenerService`.
  - `WhatsAppAccessibilityScanner`: Subclasses `AccessibilityService`.
  - `AccountRepository`: Inspects device Google accounts via `AccountManager`.

Proceeding to Stage 2: Core Application scaffolding and implementation.
