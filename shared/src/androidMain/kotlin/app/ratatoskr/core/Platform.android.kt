package app.ratatoskr.core

actual fun boostCurrentThread() = android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY)
