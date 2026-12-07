package com.pigbibi.photocull.media

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class SafeTrashHelperTest {
    @Test
    fun emptySelectionReturnsNullWithoutRequestingTrash() {
        var invoked = false
        val result = SafeTrashHelper.buildTrashPayload(emptyList()) {
            invoked = true
            "unexpected"
        }
        assertNull(result)
        assertFalse(invoked)
    }

    @Test
    fun nonEmptySelectionDelegatesExactUrisToTrashFactory() {
        val u1 = Uri.parse("content://media/external/images/media/101")
        val u2 = Uri.parse("content://media/external/images/media/102")
        var captured: List<Uri> = emptyList()
        val result = SafeTrashHelper.buildTrashPayload(listOf(u1, u2)) { targets ->
            captured = targets
            "trash-intent-token"
        }
        assertEquals("trash-intent-token", result)
        assertEquals(2, captured.size)
    }
}
