package dev.filippo.groove.library

import androidx.sqlite.SQLiteDriver

expect fun createLibrarySqliteDriver(): SQLiteDriver

internal interface LibraryLock {
    fun lock()
    fun unlock()
}

internal expect fun createLibraryLock(): LibraryLock
