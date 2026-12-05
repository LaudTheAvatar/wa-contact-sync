package com.wa.contactsync.ui

import android.accounts.AccountManager
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.wa.contactsync.data.AppDatabase
import com.wa.contactsync.data.entity.AppSettingsEntity
import com.wa.contactsync.databinding.ActivitySettingsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var database: AppDatabase
    private var currentSettings: AppSettingsEntity = AppSettingsEntity()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        database = AppDatabase.getDatabase(this)

        setupToolbar()
        loadSettings()
        setupListeners()
    }

    private fun setupToolbar() {
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener {
            saveAndExit()
        }
    }

    private fun loadSettings() {
        lifecycleScope.launch {
            val settings = withContext(Dispatchers.IO) {
                database.appSettingsDao().getSettings()
            }
            if (settings != null) {
                currentSettings = settings
                binding.etPrefix.setText(settings.contactPrefix)
                binding.switchUsePrefix.isChecked = settings.usePrefix
                binding.switchSmartNaming.isChecked = settings.smartNamingEnabled
                binding.switchAutoCapture.isChecked = settings.autoCaptureEnabled
                binding.switchReviewBeforeSaving.isChecked = settings.reviewBeforeSaving
                binding.tvSelectedAccount.text = settings.selectedGoogleAccount ?: "None selected"
            }
        }
    }

    private fun setupListeners() {
        binding.btnSelectAccount.setOnClickListener {
            showAccountPicker()
        }
    }

    private fun showAccountPicker() {
        val am = AccountManager.get(this)
        val accounts = am.getAccountsByType("com.google")
        if (accounts.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("No Google Accounts")
                .setMessage("No Google accounts were found on this device.")
                .setPositiveButton("OK", null)
                .show()
            return
        }

        val accountNames = accounts.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Select Google Account")
            .setItems(accountNames) { _, which ->
                val selected = accountNames[which]
                binding.tvSelectedAccount.text = selected
                currentSettings = currentSettings.copy(selectedGoogleAccount = selected)
            }
            .show()
    }

    private fun saveAndExit() {
        val updatedSettings = currentSettings.copy(
            contactPrefix = binding.etPrefix.text.toString(),
            usePrefix = binding.switchUsePrefix.isChecked,
            smartNamingEnabled = binding.switchSmartNaming.isChecked,
            autoCaptureEnabled = binding.switchAutoCapture.isChecked,
            reviewBeforeSaving = binding.switchReviewBeforeSaving.isChecked
        )

        lifecycleScope.launch(Dispatchers.IO) {
            database.appSettingsDao().saveSettings(updatedSettings)
            withContext(Dispatchers.Main) {
                finish()
            }
        }
    }

    override fun onBackPressed() {
        saveAndExit()
        super.onBackPressed()
    }
}
