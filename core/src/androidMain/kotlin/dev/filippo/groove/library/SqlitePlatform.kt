package dev.filippo.groove.library

import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.util.concurrent.locks.ReentrantLock

actual fun createLibrarySqliteDriver(): SQLiteDriver = BundledSQLiteDriver()

internal actual fun createLibraryLock(): LibraryLock = object : LibraryLock {
    private val mutex = ReentrantLock()
    override fun lock() = mutex.lock()
    override fun unlock() = mutex.unlock()
}
