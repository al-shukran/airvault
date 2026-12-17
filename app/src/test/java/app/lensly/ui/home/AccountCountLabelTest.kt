package app.lensly.ui.home

import org.junit.Test
import kotlin.test.assertEquals

class AccountCountLabelTest {
    @Test
    fun zeroAccountsReadsInThePlural() {
        assertEquals("0 accounts", accountCountLabel(0))
    }

    @Test
    fun oneAccountReadsInTheSingular() {
        assertEquals("1 account", accountCountLabel(1))
    }

    @Test
    fun twoAccountsReadInThePlural() {
        assertEquals("2 accounts", accountCountLabel(2))
    }

    @Test
    fun twelveAccountsReadInThePlural() {
        assertEquals("12 accounts", accountCountLabel(12))
    }
}
