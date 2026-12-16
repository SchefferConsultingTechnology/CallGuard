package com.lsp.callguard.telecom.screening

import android.os.Build
import android.telecom.Call

/** Null where the system does not tell (before Android 10 only incoming calls are screened). */
internal fun Call.Details.directionOrNull(): Int? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) callDirection else null
}

/**
 * Android also reports the calls the user makes. Those are neither judged nor added to the
 * history; any other direction is screened, so an incoming call is never skipped by mistake.
 */
internal fun shouldScreen(direction: Int?): Boolean = direction != Call.Details.DIRECTION_OUTGOING
