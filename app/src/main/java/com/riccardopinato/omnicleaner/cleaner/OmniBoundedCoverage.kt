package com.riccardopinato.omnicleaner.cleaner

internal enum class OmniScanCoverageStatus { COMPLETE, PARTIAL, DENIED, UNAVAILABLE }

/**
 * A bounded preview can end in the middle of the final folder even when its
 * pending-folder stack is empty. Remaining siblings are unvisited coverage,
 * not proof that no additional matches exist.
 */
internal class OmniBoundedCoverage(private val limit: Int) {
    init { require(limit > 0) }

    var scannedCount: Int = 0
        private set
    private var unvisitedSiblings = false

    val reachedLimit: Boolean get() = scannedCount >= limit

    fun recordMatch(childIndex: Int, childCount: Int) {
        check(!reachedLimit)
        scannedCount++
        if (reachedLimit && childIndex < childCount - 1) {
            unvisitedSiblings = true
        }
    }

    fun hasUnvisitedWork(pendingFolders: Boolean): Boolean =
        unvisitedSiblings || pendingFolders

    fun status(pendingFolders: Boolean, unreadable: Int): OmniScanCoverageStatus =
        if (hasUnvisitedWork(pendingFolders) || unreadable > 0) {
            OmniScanCoverageStatus.PARTIAL
        } else {
            OmniScanCoverageStatus.COMPLETE
        }
}
