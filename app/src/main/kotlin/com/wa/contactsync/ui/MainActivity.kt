package com.wa.contactsync.ui

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.Spinner
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.wa.contactsync.R
import com.wa.contactsync.data.entity.AppSettingsEntity
import com.wa.contactsync.data.entity.CapturedContactEntity
import com.wa.contactsync.databinding.ActivityMainBinding
import com.wa.contactsync.databinding.DialogContactDetailBinding
import com.wa.contactsync.databinding.DialogFilterBinding
import com.wa.contactsync.domain.ContactFilter
import com.wa.contactsync.domain.ContactFilterState
import com.wa.contactsync.domain.ExportBackupUtils
import com.wa.contactsync.service.ScanRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: MainViewModel by viewModels()
    private lateinit var contactAdapter: ContactAdapter

    private var allContacts: List<CapturedContactEntity> = emptyList()
    private var filterState = ContactFilterState()
    private var currentSettings: AppSettingsEntity? = null
    private var pendingBackupJson: String? = null

    private enum class ExportType { VCF, CSV, BACKUP }

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        updateServiceStatus()
    }

    private val createVcfLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/vcard")
    ) { uri ->
        uri?.let { writeExport(it, ExportType.VCF) }
    }

    private val createCsvLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        uri?.let { writeExport(it, ExportType.CSV) }
    }

    private val createBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri?.let { writeExport(it, ExportType.BACKUP) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        setupRecyclerView()
        setupListeners()
        setupObservers()
        checkPermissions()
    }

    override fun onResume() {
        super.onResume()
        updateServiceStatus()
    }

    override fun onCreateOptionsMenu(menu: Menu?): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_settings -> {
                startActivity(Intent(this, SettingsActivity::class.java))
                true
            }
            R.id.action_activity_log -> {
                startActivity(Intent(this, ActivityLogActivity::class.java))
                true
            }
            R.id.action_scan -> {
                startManualScan()
                true
            }
            R.id.action_export -> {
                showExportDialog()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun setupRecyclerView() {
        contactAdapter = ContactAdapter { contact -> showContactDialog(contact) }
        binding.rvContacts.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = contactAdapter
        }
    }

    private fun setupObservers() {
        viewModel.allContacts.observe(this) { contacts ->
            allContacts = contacts
            applyFilters()
            val lastCapture = contacts.maxOfOrNull { it.lastActivityTime }
            binding.tvLastCapture.text = if (lastCapture == null) {
                "No contacts captured yet"
            } else {
                "Last capture: ${formatTimestamp(lastCapture)}"
            }
        }
        viewModel.totalCount.observe(this) { binding.tvTotalCount.text = (it ?: 0).toString() }
        viewModel.savedCount.observe(this) { binding.tvSavedCount.text = (it ?: 0).toString() }
        viewModel.pendingCount.observe(this) { binding.tvPendingCount.text = (it ?: 0).toString() }
        viewModel.failedCount.observe(this) { binding.tvFailedCount.text = (it ?: 0).toString() }
        viewModel.existingCount.observe(this) { binding.tvExistingCount.text = (it ?: 0).toString() }
        viewModel.activityLogs.observe(this) { logs ->
            val recent = logs.take(3)
            binding.tvRecentActivity.text = if (recent.isEmpty()) {
                "No activity recorded yet."
            } else {
                recent.joinToString("\n") { log ->
                    "• ${log.title} — ${log.description} (${formatShortTimestamp(log.timestamp)})"
                }
            }
        }
        viewModel.settings.observe(this) { settings ->
            currentSettings = settings
            val account = settings?.selectedGoogleAccount
            binding.tvAccountStatus.text = if (account.isNullOrBlank()) {
                if (hasGoogleAccount()) "No Google account selected (tap to choose)" else "No Google account on this device"
            } else {
                "Google account: $account"
            }
        }
        viewModel.events.observe(this) { event ->
            event.getIfNotHandled()?.let(::handleEvent)
        }
    }

    private fun setupListeners() {
        binding.etSearch.doAfterTextChanged { text ->
            filterState = filterState.copy(query = text?.toString().orEmpty())
            applyFilters()
        }
        binding.btnFilter.setOnClickListener { showFilterDialog() }
        binding.btnNotificationSettings.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        binding.btnAccessibilitySettings.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        binding.btnScanNow.setOnClickListener { startManualScan() }
        binding.btnViewLog.setOnClickListener {
            startActivity(Intent(this, ActivityLogActivity::class.java))
        }
        binding.tvAccountStatus.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    private fun applyFilters() {
        val filtered = ContactFilter.apply(allContacts, filterState)
        contactAdapter.submitList(filtered)

        binding.tvEmptyState.text = if (allContacts.isEmpty()) {
            getString(R.string.empty_contacts)
        } else {
            "No contacts match the current search and filters."
        }
        binding.tvEmptyState.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        binding.rvContacts.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE

        binding.tvFilterSummary.text = when {
            allContacts.isEmpty() -> ""
            filterState.isActive -> "Showing ${filtered.size} of ${allContacts.size} contacts (filtered)"
            else -> "Showing ${filtered.size} contact(s)"
        }
        binding.btnFilter.text = if (filterState.isActive) "Filter •" else getString(R.string.action_filter)
    }

    private fun checkPermissions() {
        val permissions = listOf(
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.WRITE_CONTACTS,
            Manifest.permission.GET_ACCOUNTS
        )
        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            requestPermissionsLauncher.launch(missing.toTypedArray())
        }
    }

    private fun updateServiceStatus() {
        val notificationEnabled = NotificationManagerCompat.getEnabledListenerPackages(this)
            .contains(packageName)
        binding.tvNotificationStatus.text = if (notificationEnabled) {
            "Notification access: Enabled"
        } else {
            "Notification access: Disabled"
        }
        binding.btnNotificationSettings.text = if (notificationEnabled) "Settings" else "Enable"

        val accessibilityEnabled = isAccessibilityServiceEnabled()
        binding.tvAccessibilityStatus.text = if (accessibilityEnabled) {
            "Screen scanner: Enabled"
        } else {
            "Screen scanner: Disabled"
        }
        binding.btnAccessibilitySettings.text = if (accessibilityEnabled) "Settings" else "Enable"
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val manager = getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            ?: return false
        return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo?.serviceInfo?.packageName == packageName }
    }

    private fun hasGoogleAccount(): Boolean {
        return try {
            AccountManager.get(this).getAccountsByType("com.google").isNotEmpty()
        } catch (e: Exception) {
            false
        }
    }

    private fun startManualScan() {
        if (!isAccessibilityServiceEnabled()) {
            MaterialAlertDialogBuilder(this)
                .setTitle("Screen scanner is off")
                .setMessage(
                    "The optional read-only scanner must be enabled in Android accessibility settings " +
                        "before it can read phone numbers from the visible WhatsApp screen."
                )
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                .show()
            return
        }

        if (currentSettings?.accessibilityScanEnabled == false) {
            MaterialAlertDialogBuilder(this)
                .setTitle("Scanner disabled in app")
                .setMessage("Enable \"Read-only screen scanner\" in Settings first.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open settings") { _, _ ->
                    startActivity(Intent(this, SettingsActivity::class.java))
                }
                .show()
            return
        }

        ScanRequest.request()
        MaterialAlertDialogBuilder(this)
            .setTitle("Scan the visible WhatsApp screen")
            .setMessage(
                "WhatsApp will open. The scanner reads only phone numbers that are fully visible " +
                    "on screen (chat list, chat header, contact info).\n\n" +
                    "It cannot read conversations that are not on screen, and it never clicks or types. " +
                    "Open a chat or the chat list, then return here to review what was found."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open WhatsApp") { _, _ -> openWhatsApp() }
            .show()
    }

    private fun openWhatsApp() {
        val intent = packageManager.getLaunchIntentForPackage("com.whatsapp")
            ?: packageManager.getLaunchIntentForPackage("com.whatsapp.w4b")
        if (intent == null) {
            Toast.makeText(this, "WhatsApp is not installed", Toast.LENGTH_SHORT).show()
        } else {
            startActivity(intent)
        }
    }

    private fun showFilterDialog() {
        val dialogBinding = DialogFilterBinding.inflate(layoutInflater)

        val statusLabels = listOf("All statuses", "Pending", "Saved", "Ignored", "Failed")
        val statusValues = listOf(null, "PENDING", "SAVED", "IGNORED", "FAILED")

        val sourceOptions = buildList {
            add("All sources")
            addAll(ContactFilter.distinctSources(allContacts))
            filterState.source?.let { if (it !in this) add(it) }
        }
        val sourceValues = listOf<String?>(null) + sourceOptions.drop(1)

        val tagOptions = buildList {
            add("All tags")
            addAll(listOf("Lead", "Customer", "Friend", "Business", "Follow up", "Unknown"))
            addAll(ContactFilter.distinctTags(allContacts))
            filterState.tag?.let { if (it !in this) add(it) }
        }.distinct()
        val tagValues = listOf<String?>(null) + tagOptions.drop(1)

        val dateLabels = listOf("All time", "Today", "Last 7 days", "Last 30 days")
        val dateValues = listOf<Int?>(null, 1, 7, 30)

        setupSpinner(dialogBinding.spinnerStatus, statusLabels, statusValues.indexOf(filterState.status))
        setupSpinner(dialogBinding.spinnerSource, sourceOptions, sourceValues.indexOf(filterState.source))
        setupSpinner(dialogBinding.spinnerTag, tagOptions, tagValues.indexOf(filterState.tag))
        setupSpinner(
            dialogBinding.spinnerDate,
            dateLabels,
            dateValues.indexOf(filterState.sinceDays)
        )

        MaterialAlertDialogBuilder(this)
            .setTitle("Filter contacts")
            .setView(dialogBinding.root)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Reset") { _, _ ->
                filterState = ContactFilterState(query = binding.etSearch.text?.toString().orEmpty())
                applyFilters()
            }
            .setPositiveButton("Apply") { _, _ ->
                filterState = filterState.copy(
                    status = statusValues.getOrNull(dialogBinding.spinnerStatus.selectedItemPosition),
                    source = sourceValues.getOrNull(dialogBinding.spinnerSource.selectedItemPosition),
                    tag = tagValues.getOrNull(dialogBinding.spinnerTag.selectedItemPosition),
                    sinceDays = dateValues.getOrNull(dialogBinding.spinnerDate.selectedItemPosition)
                )
                applyFilters()
            }
            .show()
    }

    private fun setupSpinner(spinner: Spinner, labels: List<String>, selectedIndex: Int) {
        spinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            labels
        )
        spinner.setSelection(selectedIndex.coerceAtLeast(0))
    }

    private fun showContactDialog(contact: CapturedContactEntity) {
        val dialogBinding = DialogContactDetailBinding.inflate(layoutInflater)

        dialogBinding.tvDetailPhone.text = contact.phoneNumber
        dialogBinding.tvDetailMeta.text = buildString {
            append(contact.source)
            append(" • ")
            append(contact.status)
            append(" • ")
            append(formatTimestamp(contact.timestamp))
        }
        dialogBinding.etName.setText(contact.displayName)
        dialogBinding.etNotes.setText(contact.notes)

        val tagAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_dropdown_item_1line,
            TAGS
        )
        dialogBinding.actTag.setAdapter(tagAdapter)
        dialogBinding.actTag.setText(contact.tag, false)

        dialogBinding.tvDetailAccount.text = buildString {
            append("Account: ")
            append(contact.googleAccount ?: "local device account")
            if (contact.nativeContactId != null) append(" • linked to a device contact")
        }
        dialogBinding.btnSave.text = when (contact.status) {
            "SAVED" -> "Save changes"
            "FAILED" -> "Retry save"
            else -> "Save to contacts"
        }
        dialogBinding.btnIgnore.visibility = if (contact.status == "IGNORED") View.GONE else View.VISIBLE

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(dialogBinding.root)
            .create()

        dialogBinding.btnCancel.setOnClickListener { dialog.dismiss() }
        dialogBinding.btnIgnore.setOnClickListener {
            dialog.dismiss()
            viewModel.ignoreContact(contact)
        }
        dialogBinding.btnDelete.setOnClickListener {
            dialog.dismiss()
            confirmDelete(contact)
        }
        dialogBinding.btnSave.setOnClickListener {
            val name = dialogBinding.etName.text?.toString().orEmpty().trim()
                .ifBlank { contact.normalizedNumber }
            val tag = dialogBinding.actTag.text?.toString().orEmpty().trim().ifBlank { "Unknown" }
            val notes = dialogBinding.etNotes.text?.toString().orEmpty().trim()

            if (contact.status == "SAVED") {
                viewModel.updateContactDetails(contact, name, tag, notes)
            } else {
                viewModel.saveContact(contact.copy(displayName = name, tag = tag, notes = notes))
            }
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun confirmDelete(contact: CapturedContactEntity) {
        if (contact.nativeContactId == null) {
            MaterialAlertDialogBuilder(this)
                .setTitle("Delete contact?")
                .setMessage("This removes the captured record from the app. Device contacts are not changed.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ -> viewModel.deleteContact(contact, false) }
                .show()
            return
        }

        val checkbox = CheckBox(this).apply {
            text = "Also delete the device contact"
            isChecked = true
            setPadding(48, 24, 48, 0)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("Delete contact?")
            .setMessage("The app record will be removed. The linked device contact can also be removed.")
            .setView(checkbox)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                viewModel.deleteContact(contact, checkbox.isChecked)
            }
            .show()
    }

    private fun showExportDialog() {
        val options = arrayOf(
            "Export VCF (vCard)",
            "Export CSV",
            "Back up app data (JSON)"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle("Export & backup")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        if (allContacts.isEmpty()) {
                            Toast.makeText(this, "No contacts to export", Toast.LENGTH_SHORT).show()
                        } else {
                            createVcfLauncher.launch(defaultFileName("vcf"))
                        }
                    }
                    1 -> {
                        if (allContacts.isEmpty()) {
                            Toast.makeText(this, "No contacts to export", Toast.LENGTH_SHORT).show()
                        } else {
                            createCsvLauncher.launch(defaultFileName("csv"))
                        }
                    }
                    2 -> {
                        lifecycleScope.launch {
                            pendingBackupJson = viewModel.createBackupJson()
                            createBackupLauncher.launch(defaultFileName("json"))
                        }
                    }
                }
            }
            .show()
    }

    private fun writeExport(uri: Uri, type: ExportType) {
        val content = when (type) {
            ExportType.VCF -> {
                val settings = currentSettings ?: AppSettingsEntity()
                ExportBackupUtils.toVcf(allContacts, settings.contactPrefix, settings.usePrefix)
            }
            ExportType.CSV -> ExportBackupUtils.toCsv(allContacts)
            ExportType.BACKUP -> pendingBackupJson.orEmpty()
        }
        if (content.isEmpty()) {
            Toast.makeText(this, "Nothing to write", Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.write(content.toByteArray(Charsets.UTF_8))
                    }
                    true
                } catch (e: Exception) {
                    e.printStackTrace()
                    false
                }
            }
            pendingBackupJson = null
            Toast.makeText(
                this@MainActivity,
                if (result) "Export saved" else "Export failed",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun defaultFileName(extension: String): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        return "wa-contact-sync-$stamp.$extension"
    }

    private fun handleEvent(event: UiEvent) {
        when (event) {
            is UiEvent.Message -> {
                Snackbar.make(binding.root, event.text, Snackbar.LENGTH_LONG).show()
            }
            is UiEvent.Saved -> {
                Snackbar.make(
                    binding.root,
                    "Saved ${event.contact.displayName}",
                    Snackbar.LENGTH_LONG
                ).setAction(R.string.action_undo) {
                    viewModel.undoSave(event.contact)
                }.show()
            }
            is UiEvent.Deleted -> {
                Snackbar.make(binding.root, "Contact removed", Snackbar.LENGTH_SHORT).show()
            }
        }
    }

    private fun formatTimestamp(timestamp: Long): String {
        return SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()).format(Date(timestamp))
    }

    private fun formatShortTimestamp(timestamp: Long): String {
        return SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(timestamp))
    }

    companion object {
        private val TAGS = listOf("Unknown", "Lead", "Customer", "Friend", "Business", "Follow up")
    }
}
