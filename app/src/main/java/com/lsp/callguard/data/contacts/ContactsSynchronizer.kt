package com.lsp.callguard.data.contacts

import com.lsp.callguard.data.repository.DeviceContactCacheRepository
import com.lsp.callguard.domain.model.AppSettings
import com.lsp.callguard.domain.model.DeviceContact
import com.lsp.callguard.domain.model.LicenseState
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps the contacts cache equal to the device's address book while the user has contacts on, and
 * empty otherwise (constitution II). Screening only reads the cache, so a contact missing from it
 * would be blocked as an unknown caller.
 */
class ContactsSynchronizer(
    settings: Flow<AppSettings>,
    license: Flow<LicenseState>,
    private val contactCache: DeviceContactCacheRepository,
    private val hasContactsPermission: () -> Boolean,
    private val loadDeviceContacts: suspend () -> List<DeviceContact>
) {
    private val mutex = Mutex()

    /** Contacts are switched on, consented to and included in the current plan. */
    val enabled: Flow<Boolean> = combine(settings, license) { current, plan ->
        current.useContactsAutomatically &&
            current.hasAcceptedContactsConsent &&
            plan.features.contactsAllowed
    }.distinctUntilChanged()

    /** Never throws; a failed read keeps the previous cache, so known contacts stay allowed. */
    suspend fun sync(): Result<Unit> = mutex.withLock {
        try {
            if (enabled.first() && hasContactsPermission()) {
                contactCache.replaceAll(loadDeviceContacts())
            } else {
                contactCache.clear()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
