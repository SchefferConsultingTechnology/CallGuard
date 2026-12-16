package com.lsp.callguard

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.lsp.callguard.core.phone.PhoneServices
import com.lsp.callguard.data.billing.BillingRepository
import com.lsp.callguard.data.contacts.ContactsSyncJobService
import com.lsp.callguard.data.contacts.ContactsSynchronizer
import com.lsp.callguard.data.local.database.CallGuardDatabase
import com.lsp.callguard.data.local.preferences.LicensePreferences
import com.lsp.callguard.data.local.preferences.PhoneDataPreferences
import com.lsp.callguard.data.local.preferences.SettingsPreferences
import com.lsp.callguard.data.local.preferences.appPreferencesDataStore
import com.lsp.callguard.data.migration.PhoneDataRenormalizer
import com.lsp.callguard.data.repository.CallDecisionLogRepository
import com.lsp.callguard.data.repository.ContactsRepository
import com.lsp.callguard.data.repository.DeviceContactCacheRepository
import com.lsp.callguard.domain.phone.RegionProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class CallGuardApplication : Application() {

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val contactsSynchronizer: ContactsSynchronizer by lazy {
        ContactsSynchronizer(
            settings = SettingsPreferences(appPreferencesDataStore).settingsFlow,
            license = LicensePreferences(appPreferencesDataStore).licenseFlow,
            contactCache = DeviceContactCacheRepository(
                CallGuardDatabase.getInstance(this).deviceContactDao()
            ),
            hasContactsPermission = ::hasContactsPermission,
            loadDeviceContacts = ContactsRepository(
                this,
                PhoneServices.regionProvider(this)
            )::getDeviceContacts
        )
    }

    override fun onCreate() {
        super.onCreate()

        val licensePreferences = LicensePreferences(appPreferencesDataStore)
        BillingRepository.getInstance(this, licensePreferences).startConnection()

        applicationScope.launch {
            val regionProvider = PhoneServices.regionProvider(this@CallGuardApplication)

            // Loads phone metadata off the main thread so the first screened call doesn't pay for it.
            runCatching {
                PhoneServices.normalizer.normalize("0", regionProvider.defaultRegion())
            }

            phoneDataRenormalizer(regionProvider).runIfNeeded()

            // At start and whenever contacts are switched or the plan changes. Watching starts
            // before reading, so a change made in between is not missed.
            contactsSynchronizer.enabled.collect { enabled ->
                runCatching {
                    if (enabled) {
                        ContactsSyncJobService.ensureScheduled(this@CallGuardApplication)
                    } else {
                        ContactsSyncJobService.cancel(this@CallGuardApplication)
                    }
                }
                contactsSynchronizer.sync()
            }
        }

        // History follows the current tier's retention, at start and whenever the tier changes.
        applicationScope.launch {
            val logRepository = CallDecisionLogRepository(
                dao = CallGuardDatabase.getInstance(this@CallGuardApplication).callDecisionLogDao(),
                normalizer = PhoneServices.normalizer
            )

            licensePreferences.licenseFlow
                .map { it.tier }
                .distinctUntilChanged()
                .collect { tier -> runCatching { logRepository.purge(tier) } }
        }
    }

    private fun phoneDataRenormalizer(regionProvider: RegionProvider): PhoneDataRenormalizer {
        val database = CallGuardDatabase.getInstance(this)
        val contactsRepository = ContactsRepository(this, regionProvider)

        return PhoneDataRenormalizer(
            allowedNumberDao = database.allowedNumberDao(),
            contactCache = DeviceContactCacheRepository(database.deviceContactDao()),
            preferences = PhoneDataPreferences(appPreferencesDataStore),
            hasContactsConsent = { contactsSynchronizer.enabled.first() },
            hasContactsPermission = ::hasContactsPermission,
            loadDeviceContacts = contactsRepository::getDeviceContacts,
            normalizer = PhoneServices.normalizer,
            regionProvider = regionProvider
        )
    }

    private fun hasContactsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
    }
}
