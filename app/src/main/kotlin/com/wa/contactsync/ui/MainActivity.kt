package com.wa.contactsync.ui

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.ArrayAdapter
import android.widget.CheckBox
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
import com.google.android.material.textfield.MaterialAutoCompleteTextView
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

    private var pendingCount = 0
    private var notificationEnabled = false
    private var accessibilityEnabled = false
    private var syncingChips = false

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
                getString(R.string.last_capture_none)
            } else {
                getString(R.string.last_capture, formatTimestamp(lastCapture))
            }
            refreshHero()
        }
        viewModel.totalCount.observe(this) { binding.tvTotalCount.text = (it ?: 0).toString() }
        viewModel.savedCount.observe(this) { binding.tvSavedCount.text = (it ?: 0).toString() }
        viewModel.pendingCount.observe(this) {
            pendingCount = it ?: 0
            refreshHero()
        }
        viewModel.failedCount.observe(this) { binding.tvFailedCount.text = (it ?: 0).toString() }
        viewModel.existingCount.observe(this) { binding.tvExistingCount.text = (it ?: 0).toString() }
        viewModel.activityLogs.observe(this) { logs ->
            val recent = logs.take(3)
            binding.tvRecentActivity.text = if (recent.isEmpty()) {
                getString(R.string.empty_logs)
            } else {
                recent.joinToString("\n") { log ->
                    "• ${log.title} — ${log.description} (${formatShortTimestamp(log.timestamp)})"
                }
            }
        }
        viewModel.settings.observe(this) { settings ->
            currentSettings = settings
            val account = settings?.selectedGoogleAccount
            binding.tvAccountStatus.text = when {
                !account.isNullOrBlank() -> getString(R.string.account_selected, account)
                hasGoogleAccount() -> getString(R.string.account_none)
                else -> getString(R.string.account_none_device)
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
            // On Samsung One UI, restricted sideloaded apps may block accessibility
            // visibility. If the scanner seems not to see WhatsApp, open:
            //   Settings > Apps > WA Contact Sync ⋮ > Allow restricted settings
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        binding.btnViewLog.setOnClickListener {
            startActivity(Intent(this, ActivityLogActivity::class.java))
        }
        binding.btnEmptyAction.setOnClickListener {
            if (filterState.isActive) {
                binding.etSearch.setText("")
                filterState = ContactFilterState()
                applyFilters()
            } else {
                startManualScan()
            }
        }
        binding.btnHeroAction.setOnClickListener { handleHeroAction() }
        binding.rowAccount.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.statTotal.setOnClickListener { setStatusFilter(null) }
        binding.statSaved.setOnClickListener { setStatusFilter("SAVED") }
        binding.statExisting.setOnClickListener { setStatusFilter("EXISTING") }
        binding.statFailed.setOnClickListener { setStatusFilter("FAILED") }

        binding.chipGroupStatus.setOnCheckedStateChangeListener { _, checkedIds ->
            if (syncingChips) return@setOnCheckedStateChangeListener
            val status = when (checkedIds.firstOrNull()) {
                R.id.chipPending -> "PENDING"
                R.id.chipSaved -> "SAVED"
                R.id.chipFailed -> "FAILED"
                R.id.chipExisting -> "EXISTING"
                else -> null
            }
            filterState = filterState.copy(status = status)
            applyFilters()
        }
    }

    private fun setStatusFilter(status: String?) {
        filterState = filterState.copy(status = status)
        applyFilters()
        scrollToContacts()
    }

    private fun handleHeroAction() {
        when {
            pendingCount > 0 -> {
                setStatusFilter("PENDING")
            }
            !notificationEnabled -> {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
            else -> startManualScan()
        }
    }

    private fun scrollToContacts() {
        binding.scrollView.post {
            binding.scrollView.smoothScrollTo(0, binding.chipGroupStatus.top)
        }
    }

    private fun refreshHero() {
        val total = allContacts.size
        when {
            pendingCount > 0 -> {
                binding.tvHeroOverline.setText(R.string.hero_pending_overline)
                binding.tvPendingCount.text = pendingCount.toString()
                binding.tvHeroUnit.visibility = View.VISIBLE
                binding.tvHeroUnit.setText(R.string.hero_pending_unit)
                binding.tvHeroSubtitle.setText(R.string.hero_pending_subtitle)
                binding.btnHeroAction.setText(R.string.hero_review)
            }
            !notificationEnabled -> {
                binding.tvHeroOverline.setText(R.string.hero_paused_overline)
                binding.tvPendingCount.setText(R.string.hero_count_off)
                binding.tvHeroUnit.visibility = View.GONE
                binding.tvHeroSubtitle.setText(R.string.hero_paused_subtitle)
                binding.btnHeroAction.setText(R.string.hero_fix)
            }
            total == 0 -> {
                binding.tvHeroOverline.setText(R.string.hero_ready_overline)
                binding.tvPendingCount.setText(R.string.hero_count_zero)
                binding.tvHeroUnit.visibility = View.GONE
                binding.tvHeroSubtitle.setText(R.string.hero_ready_subtitle)
                binding.btnHeroAction.setText(R.string.hero_scan)
            }
            else -> {
                binding.tvHeroOverline.setText(R.string.hero_clear_overline)
                binding.tvPendingCount.setText(R.string.hero_count_clear)
                binding.tvHeroUnit.visibility = View.GONE
                binding.tvHeroSubtitle.setText(R.string.hero_clear_subtitle)
                binding.btnHeroAction.setText(R.string.hero_scan)
            }
        }
    }

    private fun applyFilters() {
        val filtered = ContactFilter.apply(allContacts, filterState)
        contactAdapter.submitList(filtered)

        val hasAnyContacts = allContacts.isNotEmpty()
        val hasMatches = filtered.isNotEmpty()
        binding.tvEmptyTitle.setText(
            if (hasAnyContacts) R.string.empty_no_matches_title else R.string.empty_title
        )
        binding.tvEmptyState.setText(
            if (hasAnyContacts) R.string.empty_filtered else R.string.empty_contacts
        )
        binding.btnEmptyAction.setText(
            if (hasAnyContacts) R.string.empty_clear_filters else R.string.empty_action
        )
        binding.emptyState.visibility = if (hasMatches) View.GONE else View.VISIBLE
        binding.rvContacts.visibility = if (hasMatches) View.VISIBLE else View.GONE

        binding.tvFilterSummary.text = when {
            allContacts.isEmpty() -> ""
            filterState.isActive ->
                getString(R.string.filter_summary_filtered, filtered.size, allContacts.size)
            else -> getString(R.string.filter_summary, filtered.size, allContacts.size)
        }
        binding.btnFilter.text = if (filterState.isActive) {
            getString(R.string.action_filter) + " •"
        } else {
            getString(R.string.action_filter)
        }
        syncChips()
    }

    private fun syncChips() {
        val target = when (filterState.status) {
            "PENDING" -> R.id.chipPending
            "SAVED" -> R.id.chipSaved
            "FAILED" -> R.id.chipFailed
            "EXISTING" -> R.id.chipExisting
            else -> R.id.chipAll
        }
        if (binding.chipGroupStatus.checkedChipId == target) return
        syncingChips = true
        binding.chipGroupStatus.check(target)
        syncingChips = false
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
        notificationEnabled = NotificationManagerCompat.getEnabledListenerPackages(this)
            .contains(packageName)
        binding.tvNotificationStatus.setText(
            if (notificationEnabled) R.string.notifications_on_detail else R.string.notifications_off_detail
        )
        binding.btnNotificationSettings.setText(
            if (notificationEnabled) R.string.action_manage else R.string.action_fix
        )
        tintDot(
            binding.viewNotificationDot,
            if (notificationEnabled) R.color.status_saved else R.color.status_pending
        )

        accessibilityEnabled = isAccessibilityServiceEnabled()
        binding.tvAccessibilityStatus.setText(
            if (accessibilityEnabled) R.string.scanner_on_detail else R.string.scanner_off_detail
        )
        binding.btnAccessibilitySettings.setText(
            if (accessibilityEnabled) R.string.action_manage else R.string.action_fix
        )
        tintDot(
            binding.viewAccessibilityDot,
            if (accessibilityEnabled) R.color.status_saved else R.color.status_ignored
        )

        binding.toolbar.subtitle = getString(
            if (notificationEnabled) R.string.toolbar_subtitle_active else R.string.toolbar_subtitle_setup
        )
        refreshHero()
    }

    private fun tintDot(view: View, colorRes: Int) {
        view.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, colorRes))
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

        val statusLabels = listOf(
            getString(R.string.filter_all_statuses),
            getString(R.string.filter_pending),
            getString(R.string.filter_saved),
            getString(R.string.filter_ignored),
            getString(R.string.filter_failed),
            getString(R.string.filter_existing)
        )
        val statusValues = listOf(null, "PENDING", "SAVED", "IGNORED", "FAILED", "EXISTING")

        val sourceOptions = buildList {
            add(getString(R.string.filter_all_sources))
            addAll(ContactFilter.distinctSources(allContacts))
            filterState.source?.let { if (it !in this) add(it) }
        }
        val sourceValues = listOf<String?>(null) + sourceOptions.drop(1)

        val tagOptions = buildList {
            add(getString(R.string.filter_all_tags))
            addAll(listOf("Lead", "Customer", "Friend", "Business", "Follow up", "Unknown"))
            addAll(ContactFilter.distinctTags(allContacts))
            filterState.tag?.let { if (it !in this) add(it) }
        }.distinct()
        val tagValues = listOf<String?>(null) + tagOptions.drop(1)

        val dateLabels = listOf(
            getString(R.string.filter_all_time),
            getString(R.string.filter_today),
            getString(R.string.filter_last_7),
            getString(R.string.filter_last_30)
        )
        val dateValues = listOf<Int?>(null, 1, 7, 30)

        setupDropdown(
            dialogBinding.dropdownStatus,
            statusLabels,
            statusValues.indexOf(filterState.status)
        )
        setupDropdown(
            dialogBinding.dropdownSource,
            sourceOptions,
            sourceValues.indexOf(filterState.source)
        )
        setupDropdown(
            dialogBinding.dropdownTag,
            tagOptions,
            tagValues.indexOf(filterState.tag)
        )
        setupDropdown(
            dialogBinding.dropdownDate,
            dateLabels,
            dateValues.indexOf(filterState.sinceDays)
        )

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.filter_title)
            .setView(dialogBinding.root)
            .setNegativeButton(R.string.action_cancel, null)
            .setNeutralButton(R.string.action_reset) { _, _ ->
                filterState = ContactFilterState(query = binding.etSearch.text?.toString().orEmpty())
                applyFilters()
            }
            .setPositiveButton(R.string.action_apply) { _, _ ->
                filterState = filterState.copy(
                    status = statusValues.getOrNull(
                        selectedIndex(dialogBinding.dropdownStatus, statusLabels)
                    ),
                    source = sourceValues.getOrNull(
                        selectedIndex(dialogBinding.dropdownSource, sourceOptions)
                    ),
                    tag = tagValues.getOrNull(
                        selectedIndex(dialogBinding.dropdownTag, tagOptions)
                    ),
                    sinceDays = dateValues.getOrNull(
                        selectedIndex(dialogBinding.dropdownDate, dateLabels)
                    )
                )
                applyFilters()
            }
            .show()
    }

    private fun setupDropdown(
        view: MaterialAutoCompleteTextView,
        labels: List<String>,
        selectedIndex: Int
    ) {
        view.setSimpleItems(labels.toTypedArray())
        view.setText(labels.getOrElse(selectedIndex) { labels.first() }, false)
    }

    private fun selectedIndex(view: MaterialAutoCompleteTextView, labels: List<String>): Int {
        val index = labels.indexOf(view.text?.toString().orEmpty())
        return if (index >= 0) index else 0
    }

    private fun showContactDialog(contact: CapturedContactEntity) {
        val dialogBinding = DialogContactDetailBinding.inflate(layoutInflater)

        dialogBinding.tvDetailName.text = contact.displayName
        dialogBinding.tvDetailPhone.text = contact.phoneNumber
        dialogBinding.tvDetailInitial.text = initialsForName(contact.displayName)
        dialogBinding.tvDetailInitial.setTextColor(
            ContextCompat.getColor(this, StatusUi.textColorRes(contact.status))
        )
        dialogBinding.tvDetailInitial.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, StatusUi.containerColorRes(contact.status))
        )
        dialogBinding.tvDetailStatus.text = StatusUi.label(contact.status)
        dialogBinding.tvDetailStatus.setTextColor(
            ContextCompat.getColor(this, StatusUi.textColorRes(contact.status))
        )
        dialogBinding.tvDetailStatus.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, StatusUi.containerColorRes(contact.status))
        )
        dialogBinding.tvDetailMeta.text =
            "${contact.source} · ${formatTimestamp(contact.timestamp)}"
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
            append(
                getString(
                    R.string.detail_account,
                    contact.googleAccount ?: "local device account"
                )
            )
            if (contact.nativeContactId != null) {
                append("\n")
                append(getString(R.string.detail_linked))
            }
        }
        dialogBinding.btnSave.setText(
            when (contact.status) {
                "SAVED" -> R.string.action_save_changes
                "FAILED" -> R.string.action_retry_save
                else -> R.string.action_save_contact
            }
        )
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

    private fun initialsForName(name: String): String {
        val words = name.trim().split(Regex("\\s+")).filter { word -> word.any { it.isLetter() } }
        val letters = words.take(2).mapNotNull { word -> word.firstOrNull { it.isLetter() } }
        return if (letters.isEmpty()) "#" else letters.joinToString("").uppercase(Locale.getDefault())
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
