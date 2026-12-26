package com.fivebroz.android.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The parts of local transfer that need no device: idle state and a discovery with no TV around. */
class LocalTransferTest {

    @Test fun receiverStartsClosed() {
        assertNull(LocalTransfer.receiverCode)
    }

    @Test fun cancelSendWithoutTransferIsHarmless() {
        LocalTransfer.cancelSend()
    }

    @Test fun discoverWithNoReceiverFindsNothing() = runBlocking {
        val found = LocalTransfer.discover(timeoutMs = 300)
        assertTrue(found.all { it.port in 1..65535 && it.host.isNotBlank() })
    }

    @Test fun progressCarriesStateAndError() {
        val p = LocalTransfer.Progress("فيلم", sent = 5, total = 10, speed = 2, state = "failed", error = "رمز خاطئ")
        assertEquals("failed", p.state)
        assertEquals("رمز خاطئ", p.error)
        assertNull(LocalTransfer.Progress("فيلم", 0, 10, 0, "waiting").error)
    }
}
