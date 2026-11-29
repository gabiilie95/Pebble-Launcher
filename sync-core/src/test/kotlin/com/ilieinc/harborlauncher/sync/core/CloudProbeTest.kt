package com.ilieinc.harborlauncher.sync.core

import com.ilieinc.harborlauncher.sync.core.CloudProbe.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals

class CloudProbeTest {

    @Test
    fun apiDisabled() {
        // Real response from harbor-launcher on 2026-11-29, before Firestore was created.
        val verdict = CloudProbe.classify(
            403,
            "PERMISSION_DENIED",
            listOf("SERVICE_DISABLED"),
            "Cloud Firestore API has not been used in project harbor-launcher before or it is disabled.",
        )
        assertEquals(Verdict.API_DISABLED, verdict)
    }

    @Test
    fun apiDisabledWithoutDetails() {
        assertEquals(
            Verdict.API_DISABLED,
            CloudProbe.classify(403, "PERMISSION_DENIED", emptyList(), "Cloud Firestore API has not been used in project x"),
        )
    }

    @Test
    fun noDatabase() {
        val verdict = CloudProbe.classify(
            404,
            "NOT_FOUND",
            emptyList(),
            "The database (default) does not exist for project harbor-launcher Please visit https://console.cloud.google.com/datastore/setup",
        )
        assertEquals(Verdict.NO_DATABASE, verdict)
    }

    @Test
    fun rulesDenialMeansReachable() {
        assertEquals(
            Verdict.REACHABLE,
            CloudProbe.classify(403, "PERMISSION_DENIED", emptyList(), "Missing or insufficient permissions."),
        )
    }

    @Test
    fun missingDocumentMeansReachable() {
        assertEquals(
            Verdict.REACHABLE,
            CloudProbe.classify(404, "NOT_FOUND", emptyList(), "Document \"projects/p/databases/(default)/documents/users/x\" not found."),
        )
    }

    @Test
    fun okMeansReachable() {
        assertEquals(Verdict.REACHABLE, CloudProbe.classify(200, null, emptyList(), null))
    }

    @Test
    fun unknownProject() {
        assertEquals(
            Verdict.NO_PROJECT,
            CloudProbe.classify(403, "PERMISSION_DENIED", listOf("CONSUMER_INVALID"), "Permission denied on resource project nope."),
        )
    }

    @Test
    fun otherErrors() {
        assertEquals(Verdict.OTHER, CloudProbe.classify(500, "INTERNAL", emptyList(), "boom"))
        assertEquals(Verdict.OTHER, CloudProbe.classify(400, "INVALID_ARGUMENT", emptyList(), "bad"))
    }
}
