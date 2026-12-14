package android.webkit

/** A network error of the web view for tests. Only this package may construct its base class. */
class TestWebResourceError : WebResourceError() {
    override fun getErrorCode() = WebViewClient.ERROR_HOST_LOOKUP
    override fun getDescription() = "net::ERR_NAME_NOT_RESOLVED"
}
