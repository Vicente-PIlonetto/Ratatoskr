package app.ratatoskr.core

actual fun boostCurrentThread() {
    Thread.currentThread().priority = Thread.MAX_PRIORITY
}
