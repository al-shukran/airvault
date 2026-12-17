package app.lumio.receive

import org.junit.Test
import kotlin.test.assertEquals

class AccountTitleOfTest {
    @Test
    fun anAccountWithNoIndexGivesItsNameAlone() {
        val account = ReceiveAccount(name = "PulsarNova", label = null, group = null, address = "0x0", index = null)
        assertEquals("PulsarNova", accountTitleOf(account))
    }

    @Test
    fun anAccountWithAnIndexGivesItsNameAndTheIndex() {
        val account = ReceiveAccount(name = "PulsarNova", label = null, group = null, address = "0x0", index = 5)
        assertEquals("PulsarNova #5", accountTitleOf(account))
    }

    @Test
    fun anAccountAtIndexZeroGivesItsNameAndZero() {
        val account = ReceiveAccount(name = "PulsarNova", label = null, group = null, address = "0x0", index = 0)
        assertEquals("PulsarNova #0", accountTitleOf(account))
    }
}
