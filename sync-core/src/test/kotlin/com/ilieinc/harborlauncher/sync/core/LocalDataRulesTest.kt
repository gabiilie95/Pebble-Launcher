package com.ilieinc.harborlauncher.sync.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalDataRulesTest {

    @Test
    fun layoutDatabasesAreCleared() {
        listOf(
            "launcher.db", "launcher.db-journal", "launcher.db-wal", "launcher.db-shm",
            "launcher_4_by_5.db", "launcher_5_by_6.db-journal",
            "restored.db", "restored.db-journal",
            "preferences", "preferences-wal", "preferences-shm",
        ).forEach { assertTrue(LocalDataRules.isLayoutDatabase(it), it) }
    }

    @Test
    fun firestoreAndOtherFilesAreKept() {
        listOf(
            // Firestore's cache file, as named by the SDK for the default app.
            "firestore.%5BDEFAULT%5D.harbor-launcher.%28default%29",
            "firestore.%5BDEFAULT%5D.harbor-launcher.%28default%29-journal",
            "firestore.%5BDEFAULT%5D.harbor-launcher.%28default%29-wal",
            "androidx.work.workdb", "androidx.work.workdb-wal",
            "app_icons.db", "widgetpreviews.db", "preferences.db", "launcher",
        ).forEach { assertFalse(LocalDataRules.isLayoutDatabase(it), it) }
    }

    @Test
    fun recognisesFirestoreCrash() {
        assertTrue(
            LocalDataRules.isFirestoreInternalError(
                listOf("Internal error in Cloud Firestore (27.2.0).", "attempt to write a readonly database (code 1032 SQLITE_READONLY_DBMOVED)"),
            ),
        )
        assertTrue(LocalDataRules.isFirestoreInternalError(listOf("The client has already been terminated")))
        assertFalse(LocalDataRules.isFirestoreInternalError(listOf(null, "Attempt to invoke virtual method on a null object reference")))
        assertFalse(LocalDataRules.isFirestoreInternalError(emptyList()))
    }

    @Test
    fun quietRecoveryAtMostOncePerInterval() {
        val minute = 60_000L
        assertTrue(LocalDataRules.shouldRecoverQuietly(nowMs = 1_000_000, lastRecoveryMs = 0, minIntervalMs = minute))
        assertFalse(LocalDataRules.shouldRecoverQuietly(nowMs = 1_030_000, lastRecoveryMs = 1_000_000, minIntervalMs = minute))
        assertTrue(LocalDataRules.shouldRecoverQuietly(nowMs = 1_060_000, lastRecoveryMs = 1_000_000, minIntervalMs = minute))
        // The clock moved backwards: don't block recovery forever.
        assertTrue(LocalDataRules.shouldRecoverQuietly(nowMs = 500_000, lastRecoveryMs = 1_000_000, minIntervalMs = minute))
    }
}
