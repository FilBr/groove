package dev.filippo.groove.library

import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import platform.Foundation.NSRecursiveLock

actual fun createLibrarySqliteDriver(): SQLiteDriver = BundledSQLiteDriver()

internal actual fun createLibraryLock(): LibraryLock = object : LibraryLock {
    private val mutex = NSRecursiveLock()
    override fun lock() = mutex.lock()
    override fun unlock() = mutex.unlock()
}
