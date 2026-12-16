package com.lsp.callguard.data.contacts

import com.lsp.callguard.data.local.entity.DeviceContactEntity
import com.lsp.callguard.data.repository.DeviceContactCacheRepository
import com.lsp.callguard.domain.engine.CallDecisionEngine
import com.lsp.callguard.domain.engine.CallDecisionReason
import com.lsp.callguard.domain.model.AppSettings
import com.lsp.callguard.domain.model.DeviceContact
import com.lsp.callguard.domain.model.LicenseState
import com.lsp.callguard.domain.model.Tier
import com.lsp.callguard.domain.phone.PhoneNormalizer
import com.lsp.callguard.fakes.FakeAllowedNumberDao
import com.lsp.callguard.fakes.FakeDeviceContactDao
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactsSynchronizerTest {

    private val mom = DeviceContact("1", "Mãe", "+5511987654321")
    private val doctor = DeviceContact("2", "Médico", "+5511912345678")

    private val settings = MutableStateFlow(
        AppSettings(useContactsAutomatically = true, hasAcceptedContactsConsent = true)
    )
    private val license = MutableStateFlow(LicenseState(tier = Tier.PLUS))
    private var permission = true
    private var addressBook: () -> List<DeviceContact> = { listOf(mom) }

    private val dao = FakeDeviceContactDao(
        listOf(DeviceContactEntity("1_${mom.phoneE164}", mom.displayName, mom.phoneE164, 0))
    )

    private val synchronizer = ContactsSynchronizer(
        settings = settings,
        license = license,
        contactCache = DeviceContactCacheRepository(dao),
        hasContactsPermission = { permission },
        loadDeviceContacts = { addressBook() }
    )

    private val cachedPhones get() = dao.current.map { it.phoneE164 }

    @Test
    fun `contact saved after the import is allowed once synced`() = runTest {
        val engine = CallDecisionEngine(FakeAllowedNumberDao(), dao, PhoneNormalizer())
        suspend fun reason() =
            engine.evaluate("11912345678", settings.value, contactsAllowed = true, defaultRegion = "BR").reason

        addressBook = { listOf(mom, doctor) }
        assertEquals(CallDecisionReason.BLOCKED_NOT_IN_WHITELIST, reason())

        assertTrue(synchronizer.sync().isSuccess)

        assertEquals(CallDecisionReason.ALLOWED_BY_CONTACTS, reason())
    }

    @Test
    fun `deleted contact leaves the cache`() = runTest {
        addressBook = { listOf(doctor) }

        synchronizer.sync()

        assertEquals(listOf(doctor.phoneE164), cachedPhones)
    }

    @Test
    fun `failed read keeps the previous cache`() = runTest {
        addressBook = { throw IOException("provider unavailable") }

        assertTrue(synchronizer.sync().isFailure)

        assertEquals(listOf(mom.phoneE164), cachedPhones)
    }

    @Test
    fun `turning contacts off erases the cache without reading contacts`() = runTest {
        addressBook = { error("must not read contacts") }
        settings.value = settings.value.copy(useContactsAutomatically = false)

        assertTrue(synchronizer.sync().isSuccess)

        assertTrue(cachedPhones.isEmpty())
    }

    @Test
    fun `missing permission erases the cache`() = runTest {
        permission = false

        synchronizer.sync()

        assertTrue(cachedPhones.isEmpty())
    }

    @Test
    fun `downgrade erases the cache and upgrading restores it`() = runTest {
        license.value = LicenseState(tier = Tier.FREE)
        synchronizer.sync()
        assertTrue(cachedPhones.isEmpty())

        license.value = LicenseState(tier = Tier.PRO)
        synchronizer.sync()
        assertEquals(listOf(mom.phoneE164), cachedPhones)
    }

    @Test
    fun `disabled without consent`() = runTest {
        settings.value = settings.value.copy(hasAcceptedContactsConsent = false)

        assertFalse(synchronizer.enabled.first())
    }
}
