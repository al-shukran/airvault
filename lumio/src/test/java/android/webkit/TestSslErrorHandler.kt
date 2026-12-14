package android.webkit

/** A certificate error handler of the web view for tests, which records the cancel. */
class TestSslErrorHandler : SslErrorHandler() {
    var cancelled = false
        private set

    override fun cancel() {
        cancelled = true
    }
}
