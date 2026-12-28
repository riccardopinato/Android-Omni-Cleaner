package com.riccardopinato.omnicleaner.cleaner

import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class OmniSafFolderListingTest {
    @Test fun emptyCursorIsCompleteButNullQueryIsPartial() {
        val empty = omniReadSafFolder<String> { true }
        val missing = omniReadSafFolder<String> { false }
        assertEquals(OmniScanCoverageStatus.COMPLETE, OmniBoundedCoverage(10).status(false, empty.unreadable))
        assertEquals(OmniScanCoverageStatus.PARTIAL, OmniBoundedCoverage(10).status(false, missing.unreadable))
        assertTrue(missing.children.isEmpty())
    }

    @Test fun providerLoadingAndErrorArePartialWithoutSuppressingKnownRows() {
        val loading = omniReadSafFolder<String> {
            it.children += "valid"
            it.noteProviderState(true, null)
            true
        }
        val error = omniReadSafFolder<String> {
            it.noteProviderState(false, "provider error")
            true
        }
        assertEquals(listOf("valid"), loading.children)
        assertEquals(1, loading.unreadable)
        assertEquals(1, error.unreadable)
        assertEquals(OmniScanCoverageStatus.PARTIAL, OmniBoundedCoverage(10).status(false, loading.unreadable))
        assertEquals(0, omniReadSafFolder<String> { it.noteProviderState(false, null); true }.unreadable)
    }

    @Test fun ordinaryCursorFailurePreservesRowsAndMarksPartial() {
        val result = omniReadSafFolder<String> {
            it.children += "valid"
            it.recordUnreadable()
            throw IllegalStateException("synthetic cursor failure")
        }
        assertEquals(listOf("valid"), result.children)
        assertEquals(2, result.unreadable)
        assertEquals(OmniScanCoverageStatus.PARTIAL, OmniBoundedCoverage(10).status(false, result.unreadable))
    }

    @Test fun securityFailureIsNotMaskedAsPartial() {
        val denied = SecurityException("revoked")
        try {
            omniReadSafFolder<String> { it.children += "stale"; throw denied }
            fail("expected SecurityException")
        } catch (e: SecurityException) {
            assertSame(denied, e)
        }
    }

    @Test fun distinguishSourceWideDenialFromDeniedDescendant() {
        assertTrue(omniSafDenialIsSourceWide(isRoot = true, hasGrant = true))
        assertTrue(omniSafDenialIsSourceWide(isRoot = false, hasGrant = false))
        assertFalse(omniSafDenialIsSourceWide(isRoot = false, hasGrant = true))
        assertTrue(omniSafDenialIsSourceWide(isRoot = true, hasGrant = false))
    }

    @Test fun revokedGrantCannotPublishBufferedRowsOrCompleteStatus() {
        val visible = mutableListOf("unrelated")
        val statuses = mutableListOf(OmniScanCoverageStatus.COMPLETE)
        val previouslyRead = listOf("private cached row")
        val published = omniSafPublishIfGranted(false) {
            visible += previouslyRead
            statuses += OmniScanCoverageStatus.COMPLETE
        }
        assertFalse(published)
        statuses += OmniScanCoverageStatus.DENIED
        assertEquals(listOf("unrelated"), visible)
        assertEquals(listOf(OmniScanCoverageStatus.COMPLETE, OmniScanCoverageStatus.DENIED), statuses)
        assertTrue(omniSafPublishIfGranted(true) { visible += previouslyRead })
        assertEquals(listOf("unrelated", "private cached row"), visible)
    }

    @Test fun unreadableRootDistinguishesRevokedGrantFromUnavailableProvider() {
        assertEquals(OmniScanCoverageStatus.DENIED, omniSafUnreadableRootStatus(false))
        assertEquals(OmniScanCoverageStatus.UNAVAILABLE, omniSafUnreadableRootStatus(true))
    }

    @Test fun finalGrantSnapshotDeniesOnlyRevokedSafSourcesAfterEarlierPublication() {
        data class Source(
            val id: String,
            val isSaf: Boolean,
            val status: OmniScanCoverageStatus,
            val count: Int,
            val unreadable: Int,
        )
        data class Row(val sourceId: String, val name: String)
        val revoked = Source("saf:a", true, OmniScanCoverageStatus.COMPLETE, 2, 0)
        val retained = Source("saf:b", true, OmniScanCoverageStatus.PARTIAL, 1, 3)
        val media = Source("media:x", false, OmniScanCoverageStatus.COMPLETE, 1, 0)
        val laterVolume = Source("volume:y", false, OmniScanCoverageStatus.COMPLETE, 1, 0)
        val sources = mutableListOf(media)
        val mediaRow = Row(media.id, "media")
        val keptRow = Row(retained.id, "retained")
        val laterRow = Row(laterVolume.id, "later")
        val resources = mutableListOf(mediaRow)
        assertTrue(omniSafPublishIfGranted(true) {
            sources += revoked
            resources += listOf(Row(revoked.id, "private"), Row(revoked.id, "private2"))
        })
        assertTrue(omniSafPublishIfGranted(true) {
            sources += retained
            resources += keptRow
        })
        // A later volume read takes place after the source-local grant fence.
        sources += laterVolume
        resources += laterRow
        omniReconcileSafReadGrants(
            sources, resources, setOf(retained.id),
            safSourceId = { it.id.takeIf { _ -> it.isSaf } },
            resourceSourceId = { it.sourceId },
            deny = { it.copy(status = OmniScanCoverageStatus.DENIED, count = 0, unreadable = it.unreadable + 1) },
        )
        assertEquals(
            listOf(media, revoked.copy(status = OmniScanCoverageStatus.DENIED, count = 0, unreadable = 1), retained, laterVolume),
            sources,
        )
        assertEquals(listOf(mediaRow, keptRow, laterRow), resources)
    }

    @Test fun cancellationIsNotSwallowed() {
        val cancelled = CancellationException("cancelled")
        try {
            omniReadSafFolder<String> { throw cancelled }
            fail("expected cancellation")
        } catch (e: CancellationException) {
            assertSame(cancelled, e)
        }
    }
}
