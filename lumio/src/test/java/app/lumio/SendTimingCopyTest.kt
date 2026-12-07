package app.lumio

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.Test

class SendTimingCopyTest {

    @Test
    fun theSentScreenDoesNotSayAboutOneSecondOnEthereumMainnet() {
        assertFalse(EVM_SENT_TIMING.contains("1 second"), EVM_SENT_TIMING)
    }

    @Test
    fun theSentScreenUsesTheNeutralLineOnEveryEvmChain() {
        assertEquals("Waiting for the network to confirm the transaction.", EVM_SENT_TIMING)
    }
}
