package com.lsp.callguard.telecom.screening

import android.telecom.Call

/**
 * Android also reports the calls the user makes. Those are neither judged nor added to the
 * history; any other direction is screened, so an incoming call is never skipped by mistake.
 */
internal fun shouldScreen(direction: Int): Boolean = direction != Call.Details.DIRECTION_OUTGOING
