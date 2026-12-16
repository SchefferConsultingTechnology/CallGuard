package com.lsp.callguard.telecom.screening

import android.telecom.Call
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallDirectionTest {

    @Test
    fun `calls made by the user are not screened`() {
        assertFalse(shouldScreen(Call.Details.DIRECTION_OUTGOING))
    }

    @Test
    fun `incoming and undetermined calls are screened`() {
        assertTrue(shouldScreen(Call.Details.DIRECTION_INCOMING))
        assertTrue(shouldScreen(Call.Details.DIRECTION_UNKNOWN))
        assertTrue(shouldScreen(null))
    }
}
