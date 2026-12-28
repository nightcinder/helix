package android.webkit

/** Records what the WebView client asked of an SSL error so tests can check cancel against proceed. */
internal class RecordingSslErrorHandler : SslErrorHandler() {
    var cancelled = false
        private set
    var proceeded = false
        private set

    override fun cancel() {
        cancelled = true
    }

    override fun proceed() {
        proceeded = true
    }
}
