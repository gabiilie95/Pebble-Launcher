package com.ilieinc.harborlauncher.sync.core

/**
 * Explains why the Firestore SDK says it cannot reach the cloud.
 *
 * The Android SDK reports project-level failures (Firestore API turned off, no database created) as
 * "client is offline", which looks like a connection problem. A plain REST request to the same project
 * returns the real reason, and this decides what that reason means for the user.
 */
object CloudProbe {

    enum class Verdict {
        /** The Cloud Firestore API is turned off (or was never used) in the Firebase project. */
        API_DISABLED,

        /** The Firebase project has no Firestore database with the expected id. */
        NO_DATABASE,

        /** The project id does not exist or is not visible. */
        NO_PROJECT,

        /** Firestore answered normally (a rules denial or a missing document), so the backend is fine. */
        REACHABLE,

        /** Firestore answered with some other error; show its message. */
        OTHER,
    }

    /**
     * @param httpCode the HTTP status of the probe response.
     * @param status the `error.status` field of the JSON body (e.g. "PERMISSION_DENIED"), if any.
     * @param reasons the `reason` fields of the `error.details` ErrorInfo entries (e.g. "SERVICE_DISABLED").
     * @param message the `error.message` field, if any.
     */
    fun classify(httpCode: Int, status: String?, reasons: List<String>, message: String?): Verdict {
        val text = message.orEmpty()
        return when {
            httpCode in 200..299 -> Verdict.REACHABLE

            "SERVICE_DISABLED" in reasons ||
                text.contains("API has not been used", ignoreCase = true) ||
                text.contains("API is disabled", ignoreCase = true) -> Verdict.API_DISABLED

            httpCode == 404 && text.contains("database", ignoreCase = true) &&
                text.contains("does not exist", ignoreCase = true) -> Verdict.NO_DATABASE

            "CONSUMER_INVALID" in reasons ||
                (httpCode == 404 && text.contains("project", ignoreCase = true) && !text.contains("document", ignoreCase = true)) ->
                Verdict.NO_PROJECT

            // A security-rules denial or a missing document means the database exists and answered.
            httpCode == 403 && status == "PERMISSION_DENIED" -> Verdict.REACHABLE
            httpCode == 404 -> Verdict.REACHABLE

            else -> Verdict.OTHER
        }
    }
}
