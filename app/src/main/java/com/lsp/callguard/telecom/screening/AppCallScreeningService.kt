package com.lsp.callguard.telecom.screening

import android.telecom.Call
import android.telecom.CallScreeningService
import android.util.Log
import com.lsp.callguard.BuildConfig
import com.lsp.callguard.core.phone.PhoneServices
import com.lsp.callguard.data.local.database.CallGuardDatabase
import com.lsp.callguard.data.local.preferences.LicensePreferences
import com.lsp.callguard.data.local.preferences.SettingsPreferences
import com.lsp.callguard.data.local.preferences.appPreferencesDataStore
import com.lsp.callguard.data.repository.CallDecisionLogRepository
import com.lsp.callguard.domain.engine.CallDecision
import com.lsp.callguard.domain.engine.CallDecisionEngine
import com.lsp.callguard.domain.model.Tier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class AppCallScreeningService : CallScreeningService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onScreenCall(callDetails: Call.Details) {
        if (!shouldScreen(callDetails.directionOrNull())) {
            respondToCall(callDetails, responseFor(allow = true))
            return
        }

        // Default, not IO: the answer must not wait for a thread held by a stuck read.
        serviceScope.launch(Dispatchers.Default) {
            // Fail-open: an error or a delay must never block a call (including
            // emergencies/family). Without an answer in time the call is allowed.
            val screening = answerInTimeOrNull(
                scope = serviceScope,
                timeoutMs = DECISION_TIMEOUT_MS,
                onFailure = ::logFailure
            ) {
                evaluateCall(callDetails.handle?.schemeSpecificPart)
            }

            respondToCall(callDetails, responseFor(allow = screening?.decision?.allow ?: true))

            // After the answer, so writing the history can neither delay nor change it.
            if (screening != null) record(screening)
        }
    }

    private suspend fun evaluateCall(phoneNumber: String?): Screening {
        val database = CallGuardDatabase.getInstance(applicationContext)
        val dataStore = applicationContext.appPreferencesDataStore

        val settings = SettingsPreferences(dataStore).settingsFlow.first()
        val license = LicensePreferences(dataStore).licenseFlow.first()
        val defaultRegion = PhoneServices.regionProvider(applicationContext).defaultRegion()

        val engine = CallDecisionEngine(
            allowedNumberDao = database.allowedNumberDao(),
            deviceContactDao = database.deviceContactDao(),
            normalizer = PhoneServices.normalizer
        )

        val decision = engine.evaluate(
            phone = phoneNumber,
            settings = settings,
            contactsAllowed = license.features.contactsAllowed,
            defaultRegion = defaultRegion
        )

        return Screening(phoneNumber, decision, defaultRegion, license.tier)
    }

    private suspend fun record(screening: Screening) {
        // Phone numbers never reach the log of a release build (constitution II).
        if (BuildConfig.DEBUG) {
            Log.d(
                TAG,
                "phone=${screening.phone} allow=${screening.decision.allow} " +
                    "reason=${screening.decision.reason}"
            )
        }

        runCatching {
            val logRepository = CallDecisionLogRepository(
                dao = CallGuardDatabase.getInstance(applicationContext).callDecisionLogDao(),
                normalizer = PhoneServices.normalizer
            )

            logRepository.logDecision(
                originalPhone = screening.phone,
                decision = screening.decision,
                defaultRegion = screening.defaultRegion
            )
            logRepository.purge(screening.tier)
        }.onFailure(::logFailure)
    }

    /** Only the error type in release: an exception message may carry personal data. */
    private fun logFailure(error: Throwable?) {
        val cause = error?.javaClass?.simpleName ?: "timeout"
        Log.e(TAG, "Screening problem: $cause", error.takeIf { BuildConfig.DEBUG })
    }

    private fun responseFor(allow: Boolean): CallResponse {
        val response = CallResponse.Builder()
            .setDisallowCall(!allow)
            .setRejectCall(!allow)

        if (!allow) {
            response.setSkipCallLog(false).setSkipNotification(false)
        }
        return response.build()
    }

    private class Screening(
        val phone: String?,
        val decision: CallDecision,
        val defaultRegion: String?,
        val tier: Tier
    )

    private companion object {
        const val TAG = "CallGuardScreening"

        /** The system stops waiting after 5 s; the margin covers starting the app and replying. */
        const val DECISION_TIMEOUT_MS = 3_000L
    }
}
