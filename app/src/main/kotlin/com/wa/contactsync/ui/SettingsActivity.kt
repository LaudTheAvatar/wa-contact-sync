package com.wa.contactsync.ui

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.wa.contactsync.R
import com.wa.contactsync.data.AppDatabase
import com.wa.contactsync.data.ContactsRepository
import com.wa.contactsync.data.entity.ActivityLogEntity
import com.wa.contactsync.data.entity.AppSettingsEntity
import com.wa.contactsync.databinding.ActivitySettingsBinding
import com.wa.contactsync.domain.ExportBackupUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var database: AppDatabase
    private lateinit var contactsRepository: ContactsRepository

    private var currentSettings = AppSettingsEntity()
    private var pendingBackupJson: String? = null
    private var finishing = false
    private var settingsLoaded = false

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshStatuses()
    }

    private val createVcfLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/vcard")
    ) { uri -> uri?.let(::writeVcf) }

    private val createCsvLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri -> uri?.let(::writeCsv) }

    private val createBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let(::writeBackup) }

    private val openBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(::readBackup) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        database = AppDatabase.getDatabase(this)
        contactsRepository = ContactsRepository(this)

        setupToolbar()
        setupListeners()
        loadSettings()
        refreshStatuses()

        onBackPressedDispatcher.addCallback(this) { saveAndExit() }
    }

    override fun onResume() {
        super.onResume()
        refreshStatuses()
    }

    override fun onStop() {
        super.onStop()
        // Persist edits when the user leaves for a system settings screen or the home screen.
        if (settingsLoaded && !finishing) {
            persistSettings()
        }
    }

    private fun setupToolbar() {
        setSupportActionBar(binding.toolbar)
        binding.toolbar.setNavigationOnClickListener { saveAndExit() }
    }

    private fun loadSettings() {
        lifecycleScope.launch {
            val settings = withContext(Dispatchers.IO) {
                database.appSettingsDao().getSettings()
            } ?: AppSettingsEntity()
            currentSettings = settings
            bindSettings(settings)
            settingsLoaded = true
        }
    }

    private fun bindSettings(settings: AppSettingsEntity) {
        binding.etPrefix.setText(settings.contactPrefix)
        binding.switchUsePrefix.isChecked = settings.usePrefix
        binding.switchSmartNaming.isChecked = settings.smartNamingEnabled
        binding.switchAccessibilityScanner.isChecked = settings.accessibilityScanEnabled
        binding.switchAutoCapture.isChecked = settings.autoCaptureEnabled
        binding.switchReviewBeforeSaving.isChecked = settings.reviewBeforeSaving
        binding.tvSelectedAccount.text =
            settings.selectedGoogleAccount ?: getString(R.string.account_none)
    }

    private fun setupListeners() {
        binding.btnNotificationSettings.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        binding.btnAccessibilitySettings.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        binding.btnBatterySettings.setOnClickListener { openBatterySettings() }
        binding.btnSamsungBattery.setOnClickListener { openSamsungBatterySettings() }
        binding.btnContactsPermission.setOnClickListener {
            requestPermissionsLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_CONTACTS,
                    Manifest.permission.WRITE_CONTACTS,
                    Manifest.permission.GET_ACCOUNTS
                )
            )
        }
        binding.btnSelectAccount.setOnClickListener { showAccountPicker() }
        binding.btnExportVcf.setOnClickListener { exportContacts(ExportKind.VCF) }
        binding.btnExportCsv.setOnClickListener { exportContacts(ExportKind.CSV) }
        binding.btnBackup.setOnClickListener { createBackup() }
        binding.btnRestore.setOnClickListener {
            openBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }
        binding.btnClearHistory.setOnClickListener { confirmClearHistory() }
    }

    private fun refreshStatuses() {
        val notificationEnabled = NotificationManagerCompat.getEnabledListenerPackages(this)
            .contains(packageName)
        binding.tvNotificationStatus.setText(
            if (notificationEnabled) R.string.setting_notification_on else R.string.setting_notification_off
        )
        binding.btnNotificationSettings.setText(
            if (notificationEnabled) R.string.action_notification_settings else R.string.action_enable_notification
        )
        tintDot(
            binding.viewNotificationDot,
            if (notificationEnabled) R.color.status_saved else R.color.status_pending
        )

        val accessibilityEnabled = isAccessibilityServiceEnabled()
        binding.tvAccessibilityStatus.setText(
            if (accessibilityEnabled) R.string.setting_scanner_on else R.string.setting_scanner_off
        )
        binding.btnAccessibilitySettings.setText(
            if (accessibilityEnabled) R.string.action_accessibility_settings else R.string.action_enable_scanner
        )
        tintDot(
            binding.viewAccessibilityDot,
            if (accessibilityEnabled) R.color.status_saved else R.color.status_ignored
        )

        val powerManager = getSystemService(PowerManager::class.java)
        val batteryExempt = powerManager?.isIgnoringBatteryOptimizations(packageName) == true
        binding.tvBatteryStatus.setText(
            if (batteryExempt) R.string.setting_battery_on else R.string.setting_battery_off
        )
        binding.btnBatterySettings.setText(
            if (batteryExempt) R.string.action_battery_settings else R.string.action_request_exemption
        )
        tintDot(
            binding.viewBatteryDot,
            if (batteryExempt) R.color.status_saved else R.color.status_pending
        )

        val contactsGranted =
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_CONTACTS) ==
                    PackageManager.PERMISSION_GRANTED
        binding.tvContactsPermissionStatus.setText(
            if (contactsGranted) R.string.setting_contacts_on else R.string.setting_contacts_off
        )
        binding.btnContactsPermission.setText(
            if (contactsGranted) R.string.action_review_permission else R.string.action_grant_permission
        )
        tintDot(
            binding.viewContactsDot,
            if (contactsGranted) R.color.status_saved else R.color.status_pending
        )

        binding.tvSelectedAccount.text =
            currentSettings.selectedGoogleAccount ?: getString(R.string.account_none)

        val isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
        binding.btnSamsungBattery.visibility = if (isSamsung) {
            android.view.View.VISIBLE
        } else {
            android.view.View.GONE
        }
        binding.dividerSamsung.visibility = if (isSamsung) {
            android.view.View.VISIBLE
        } else {
            android.view.View.GONE
        }
    }

    private fun tintDot(view: android.view.View, colorRes: Int) {
        view.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, colorRes))
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val manager = getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            ?: return false
        return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo?.serviceInfo?.packageName == packageName }
    }

    private fun openBatterySettings() {
        val powerManager = getSystemService(PowerManager::class.java)
        val exempt = powerManager?.isIgnoringBatteryOptimizations(packageName) == true
        try {
            if (exempt) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } else {
                startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (ignored: Exception) {
                Toast.makeText(this, "Battery settings are not available on this device", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openSamsungBatterySettings() {
        val intent = Intent().apply {
            setClassName(
                "com.samsung.android.lool",
                "com.samsung.android.sm.ui.battery.BatteryActivity"
            )
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "Open Samsung Settings > Battery > Background usage limits, then add WA Contact Sync to Never sleeping apps.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun showAccountPicker() {
        val accounts = try {
            AccountManager.get(this).getAccountsByType("com.google")
        } catch (e: Exception) {
            emptyArray()
        }

        if (accounts.isEmpty()) {
            MaterialAlertDialogBuilder(this)
                .setTitle("No Google accounts")
                .setMessage(
                    "Add a Google account in Android Settings first, or contacts will be saved to the " +
                        "local device account."
                )
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open account settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_SYNC_SETTINGS))
                }
                .show()
            return
        }

        val names = accounts.map { it.name }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("Select Google account")
            .setItems(names) { _, which ->
                currentSettings = currentSettings.copy(selectedGoogleAccount = names[which])
                binding.tvSelectedAccount.text = names[which]
                persistSettings()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private enum class ExportKind { VCF, CSV }

    private fun exportContacts(kind: ExportKind) {
        lifecycleScope.launch {
            val hasContacts = withContext(Dispatchers.IO) {
                database.contactDao().getAllContactsForBackup().any { it.status != "EXISTING" }
            }
            if (!hasContacts) {
                Toast.makeText(this@SettingsActivity, "No contacts to export", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val extension = if (kind == ExportKind.VCF) "vcf" else "csv"
            if (kind == ExportKind.VCF) {
                createVcfLauncher.launch(defaultFileName(extension))
            } else {
                createCsvLauncher.launch(defaultFileName(extension))
            }
        }
    }

    private fun writeVcf(uri: Uri) {
        lifecycleScope.launch {
            val success = withContext(Dispatchers.IO) {
                try {
                    val contacts = database.contactDao().getAllContactsForBackup()
                        .filter { it.status != "EXISTING" }
                    val settings = database.appSettingsDao().getSettings() ?: AppSettingsEntity()
                    val content = ExportBackupUtils.toVcf(
                        contacts,
                        settings.contactPrefix,
                        settings.usePrefix
                    )
                    contentResolver.openOutputStream(uri)?.use {
                        it.write(content.toByteArray(Charsets.UTF_8))
                    }
                    true
                } catch (e: Exception) {
                    e.printStackTrace()
                    false
                }
            }
            Toast.makeText(
                this@SettingsActivity,
                if (success) "VCF exported" else "Export failed",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun writeCsv(uri: Uri) {
        lifecycleScope.launch {
            val success = withContext(Dispatchers.IO) {
                try {
                    val contacts = database.contactDao().getAllContactsForBackup()
                        .filter { it.status != "EXISTING" }
                    val content = ExportBackupUtils.toCsv(contacts)
                    contentResolver.openOutputStream(uri)?.use {
                        it.write(content.toByteArray(Charsets.UTF_8))
                    }
                    true
                } catch (e: Exception) {
                    e.printStackTrace()
                    false
                }
            }
            Toast.makeText(
                this@SettingsActivity,
                if (success) "CSV exported" else "Export failed",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun createBackup() {
        lifecycleScope.launch {
            val json = withContext(Dispatchers.IO) {
                val contacts = database.contactDao().getAllContactsForBackup()
                val settings = database.appSettingsDao().getSettings()
                val logs = database.activityLogDao().getAllLogs()
                ExportBackupUtils.toBackupJson(contacts, settings, logs)
            }
            pendingBackupJson = json
            createBackupLauncher.launch(defaultFileName("json"))
        }
    }

    private fun writeBackup(uri: Uri) {
        val content = pendingBackupJson
        if (content.isNullOrEmpty()) {
            Toast.makeText(this, "Backup content was lost. Please try again.", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val success = withContext(Dispatchers.IO) {
                try {
                    contentResolver.openOutputStream(uri)?.use {
                        it.write(content.toByteArray(Charsets.UTF_8))
                    }
                    true
                } catch (e: Exception) {
                    e.printStackTrace()
                    false
                }
            }
            pendingBackupJson = null
            Toast.makeText(
                this@SettingsActivity,
                if (success) "Backup saved" else "Backup failed",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun readBackup(uri: Uri) {
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) {
                try {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                } catch (e: Exception) {
                    e.printStackTrace()
                    null
                }
            }
            if (text.isNullOrBlank()) {
                Toast.makeText(this@SettingsActivity, "Could not read the backup file", Toast.LENGTH_SHORT).show()
                return@launch
            }

            val payload = try {
                ExportBackupUtils.parseBackup(text)
            } catch (e: Exception) {
                MaterialAlertDialogBuilder(this@SettingsActivity)
                    .setTitle("Invalid backup")
                    .setMessage(e.message ?: "This file is not a WA Contact Sync backup.")
                    .setPositiveButton("OK", null)
                    .show()
                return@launch
            }

            MaterialAlertDialogBuilder(this@SettingsActivity)
                .setTitle("Restore app data")
                .setMessage(
                    "Merge ${payload.contacts.size} contact records and ${payload.logs.size} log entries?\n\n" +
                        "Existing records with the same phone number are updated. Device contacts are not " +
                        "modified, and links to device contacts are only kept when the number still matches."
                )
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Restore") { _, _ -> restorePayload(payload) }
                .show()
        }
    }

    private fun restorePayload(payload: ExportBackupUtils.BackupPayload) {
        lifecycleScope.launch {
            val summary = withContext(Dispatchers.IO) {
                try {
                    payload.settings?.let { database.appSettingsDao().saveSettings(it.copy(id = 1)) }

                    var inserted = 0
                    var updated = 0
                    for (contact in payload.contacts) {
                        val existing = database.contactDao().getContactByNumber(contact.normalizedNumber)
                        val safeNativeId = contact.nativeContactId?.takeIf {
                            contactsRepository.rawContactMatchesNumber(it, contact.normalizedNumber)
                        }
                        if (existing == null) {
                            database.contactDao().insertContact(
                                contact.copy(id = 0L, nativeContactId = safeNativeId)
                            )
                            inserted++
                        } else {
                            database.contactDao().updateContact(
                                contact.copy(id = existing.id, nativeContactId = safeNativeId)
                            )
                            updated++
                        }
                    }

                    payload.logs.forEach { database.activityLogDao().insertLog(it.copy(id = 0L)) }
                    database.activityLogDao().insertLog(
                        ActivityLogEntity(
                            title = "Backup restored",
                            description = "Restored $inserted new and updated $updated existing records",
                            type = "INFO"
                        )
                    )
                    "Restored $inserted new and updated $updated records"
                } catch (e: Exception) {
                    e.printStackTrace()
                    "Restore failed: ${e.message}"
                }
            }
            Toast.makeText(this@SettingsActivity, summary, Toast.LENGTH_LONG).show()
            loadSettings()
        }
    }

    private fun confirmClearHistory() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.clear_history_title)
            .setMessage(R.string.clear_history_body)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_clear) { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) {
                    database.activityLogDao().clearLogs()
                }
            }
            .show()
    }

    private fun collectSettings(): AppSettingsEntity {
        return currentSettings.copy(
            contactPrefix = binding.etPrefix.text?.toString().orEmpty(),
            usePrefix = binding.switchUsePrefix.isChecked,
            smartNamingEnabled = binding.switchSmartNaming.isChecked,
            accessibilityScanEnabled = binding.switchAccessibilityScanner.isChecked,
            autoCaptureEnabled = binding.switchAutoCapture.isChecked,
            reviewBeforeSaving = binding.switchReviewBeforeSaving.isChecked
        )
    }

    private fun persistSettings(onDone: (() -> Unit)? = null) {
        if (!settingsLoaded) {
            onDone?.invoke()
            return
        }
        val updated = collectSettings()
        currentSettings = updated
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                database.appSettingsDao().saveSettings(updated)
            }
            onDone?.invoke()
        }
    }

    private fun saveAndExit() {
        if (finishing) return
        finishing = true
        if (!settingsLoaded) {
            finish()
            return
        }
        persistSettings { finish() }
    }

    private fun defaultFileName(extension: String): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        return "wa-contact-sync-$stamp.$extension"
    }
}
