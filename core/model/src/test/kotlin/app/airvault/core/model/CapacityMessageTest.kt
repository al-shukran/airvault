package app.airvault.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CapacityMessageTest {
    @Test
    fun aNetworkLimitNamesTheMaximumNetworks() {
        assertEquals("example.app: a chain app holds at most $MAX_NETWORKS networks", capacityMessage(CAPACITY_NETWORKS, "example.app"))
    }

    @Test
    fun aScopeLimitNamesTheMaximumKeyScopes() {
        assertEquals("example.app: a chain app holds at most $MAX_SCOPES key scopes", capacityMessage(CAPACITY_SCOPES, "example.app"))
    }

    @Test
    fun aPrefixLimitNamesTheMaximumKeyPaths() {
        assertEquals("example.app: a key scope holds at most $MAX_PREFIXES key paths", capacityMessage(CAPACITY_PREFIXES, "example.app"))
    }

    @Test
    fun aLevelLimitNamesTheMaximumLevels() {
        assertEquals("example.app: a key path holds at most $MAX_LEVELS levels", capacityMessage(CAPACITY_LEVELS, "example.app"))
    }

    @Test
    fun theAppLimitIsNotAPerAppLimit() {
        assertFailsWith<IllegalStateException> { capacityMessage(CAPACITY_APPS, "example.app") }
    }
}
