package app.lumio.data.provider

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class FailureForTest {
    @Test
    fun unauthorizedAndForbiddenAreFatalForTheKey() {
        for (code in listOf(401, 403)) {
            val error = failureFor(code, retryAfter = null, banMs = null)
            assertIs<ProviderError.Fatal>(error)
            assertEquals("The provider rejected the request.", error.message)
        }
    }

    @Test
    fun notFoundIsFatalUnlessItIsAnAnswer() {
        val fatal = failureFor(404, retryAfter = null, banMs = null, notFoundIsAnswer = false)
        assertIs<ProviderError.Fatal>(fatal)
        assertEquals("The provider does not serve this request.", fatal.message)

        assertIs<ProviderError.NotFound>(failureFor(404, retryAfter = null, banMs = null, notFoundIsAnswer = true))
    }

    @Test
    fun aRateLimitWithoutRetryAfterTakesTheBanWait() {
        val error = failureFor(429, retryAfter = null, banMs = 5000L)
        assertIs<ProviderError.RateLimited>(error)
        assertEquals(5000L, error.retryAfterMs)
    }

    @Test
    fun requestTimeoutAndServerErrorsAreTransient() {
        assertIs<ProviderError.Transient>(failureFor(408, retryAfter = null, banMs = null))
        assertIs<ProviderError.Transient>(failureFor(503, retryAfter = null, banMs = null))
    }

    @Test
    fun anUnlistedStatusIsFatalWithItsCode() {
        val error = failureFor(418, retryAfter = null, banMs = null)
        assertIs<ProviderError.Fatal>(error)
        assertEquals("The provider answered HTTP 418.", error.message)
    }
}
