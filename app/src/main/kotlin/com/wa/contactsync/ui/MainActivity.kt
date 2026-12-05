package com.wa.contactsync.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.wa.contactsync.data.entity.CapturedContactEntity
import com.wa.contactsync.databinding.ActivityMainBinding
import com.wa.contactsync.domain.ExportBackupUtils
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: MainViewModel by viewModels()
    private lateinit var contactAdapter: ContactAdapter
    private var cachedContacts: List<CapturedContactEntity> = emptyList()

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val contactsGranted = permissions[Manifest.permission.READ_CONTACTS] == true &&
                permissions[Manifest.permission.WRITE_CONTACTS] == true
        if (!contactsGranted) {
            Toast.makeText(this, "Contacts permission is required to save contacts", Toast.LENGTH_SHORT).show()
        }
        updatePermissionBanner()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        setupRecyclerView()
        setupObservers()
        setupListeners()
        checkPermissions()
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu?): Boolean {
        menuInflater.inflate(com.wa.contactsync.R.menu.main_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        return when (item.itemId) {
            com.wa.contactsync.R.id.action_settings -> {
                startActivity(Intent(this, SettingsActivity::class.java))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermissionBanner()
    }

    private fun setupRecyclerView() {
        contactAdapter = ContactAdapter { contact ->
            showContactActionDialog(contact)
        }
        binding.rvContacts.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = contactAdapter
        }
    }

    private fun setupObservers() {
        viewModel.allContacts.observe(this) { contacts ->
            cachedContacts = contacts
            contactAdapter.submitList(contacts)
            val pendingCount = contacts.count { it.status == "PENDING" }
            binding.tvPendingCount.text = pendingCount.toString()
        }

        viewModel.totalCount.observe(this) { total ->
            binding.tvTotalCount.text = (total ?: 0).toString()
        }

        viewModel.savedCount.observe(this) { saved ->
            binding.tvSavedCount.text = (saved ?: 0).toString()
        }
    }

    private fun setupListeners() {
        binding.btnEnablePermission.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        binding.btnExportVcf.setOnClickListener {
            exportVcf()
        }

        binding.btnExportCsv.setOnClickListener {
            exportCsv()
        }
    }

    private fun checkPermissions() {
        val permissionsToRequest = mutableListOf(
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.WRITE_CONTACTS,
            Manifest.permission.GET_ACCOUNTS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val missing = permissionsToRequest.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isNotEmpty()) {
            requestPermissionsLauncher.launch(missing.toTypedArray())
        }
    }

    private fun updatePermissionBanner() {
        val isNotificationAccessGranted = NotificationManagerCompat.getEnabledListenerPackages(this)
            .contains(packageName)

        if (isNotificationAccessGranted) {
            binding.cardPermissions.visibility = android.view.View.GONE
        } else {
            binding.cardPermissions.visibility = android.view.View.VISIBLE
            binding.tvPermissionStatus.text = "Notification access is required for automatic capture"
        }
    }

    private fun showContactActionDialog(contact: CapturedContactEntity) {
        val options = arrayOf("Save to Contacts", "Ignore", "Delete")
        AlertDialog.Builder(this)
            .setTitle(contact.displayName)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> viewModel.saveContactNow(contact)
                    1 -> viewModel.ignoreContact(contact)
                    2 -> viewModel.deleteContact(contact)
                }
            }
            .show()
    }

    private fun exportVcf() {
        if (cachedContacts.isEmpty()) {
            Toast.makeText(this, "No contacts to export", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val vcfContent = ExportBackupUtils.toVcf(cachedContacts, "WA - ", true)
            val file = File(getExternalFilesDir(null), "contacts_export.vcf")
            FileOutputStream(file).use { it.write(vcfContent.toByteArray()) }
            Toast.makeText(this, "Exported to: ${file.name}", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Export failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun exportCsv() {
        if (cachedContacts.isEmpty()) {
            Toast.makeText(this, "No contacts to export", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val csvContent = ExportBackupUtils.toCsv(cachedContacts)
            val file = File(getExternalFilesDir(null), "contacts_export.csv")
            FileOutputStream(file).use { it.write(csvContent.toByteArray()) }
            Toast.makeText(this, "Exported to: ${file.name}", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Export failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
