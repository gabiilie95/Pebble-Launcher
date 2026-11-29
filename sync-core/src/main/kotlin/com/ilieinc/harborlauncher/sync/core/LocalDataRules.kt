package com.ilieinc.harborlauncher.sync.core

/**
 * Rules for the app's own local files that sit next to Cloud Firestore's cache.
 *
 * Firestore keeps its offline cache as a SQLite file in the same `databases` folder as the launcher's
 * layout. Deleting or replacing that file while Firestore has it open makes Firestore's next write fail
 * with SQLITE_READONLY_DBMOVED, which Firestore turns into a crash ("Internal error in Cloud Firestore").
 */
object LocalDataRules {

    private val SQLITE_SIDE_FILE_SUFFIXES = listOf("-journal", "-wal", "-shm")

    /**
     * True for the files a layout restore replaces and may delete first: the launcher's grid databases
     * (`launcher.db`, `launcher_4_by_5.db`, ...), the staged `restored.db`, and the `preferences`
     * database, each with its SQLite side files. Everything else, Firestore's cache included, is kept.
     */
    fun isLayoutDatabase(fileName: String): Boolean {
        val base = SQLITE_SIDE_FILE_SUFFIXES.firstOrNull { fileName.endsWith(it) }
            ?.let { fileName.removeSuffix(it) } ?: fileName
        return base == "restored.db" ||
            base == "preferences" ||
            (base.startsWith("launcher") && base.endsWith(".db"))
    }

    private const val FIRESTORE_INTERNAL_ERROR = "Internal error in Cloud Firestore"

    /** What Firestore throws when an instance is used after terminate(), as Harbor does just before a restart. */
    private const val FIRESTORE_TERMINATED = "The client has already been terminated"

    /**
     * True when an uncaught exception is Firestore's own crash, or a use of Firestore after it was shut
     * down for a restart. [messages] is the cause chain's messages.
     */
    fun isFirestoreInternalError(messages: List<String?>): Boolean =
        messages.any { it != null && (it.startsWith(FIRESTORE_INTERNAL_ERROR) || it.startsWith(FIRESTORE_TERMINATED)) }

    /**
     * Whether to restart quietly after a Firestore crash instead of showing the crash dialog. Only once
     * per [minIntervalMs], so a crash that repeats right after every start still reaches the normal
     * crash handling (and its bug report) instead of looping.
     */
    fun shouldRecoverQuietly(nowMs: Long, lastRecoveryMs: Long, minIntervalMs: Long): Boolean =
        lastRecoveryMs <= 0L || nowMs < lastRecoveryMs || nowMs - lastRecoveryMs >= minIntervalMs
}
