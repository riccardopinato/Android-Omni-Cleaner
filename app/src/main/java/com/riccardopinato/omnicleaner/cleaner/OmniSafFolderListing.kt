package com.riccardopinato.omnicleaner.cleaner

import java.util.concurrent.CancellationException

internal class OmniSafFolderListing<T> {
    val children = ArrayList<T>()
    var unreadable = 0
        private set

    fun recordUnreadable() { unreadable++ }

    fun noteProviderState(loading: Boolean, error: String?) {
        if (loading || !error.isNullOrBlank()) recordUnreadable()
    }
}

internal inline fun <T> omniReadSafFolder(
    read: (OmniSafFolderListing<T>) -> Boolean,
): OmniSafFolderListing<T> {
    val result = OmniSafFolderListing<T>()
    try {
        if (!read(result)) result.recordUnreadable()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (denied: SecurityException) {
        throw denied
    } catch (_: Exception) {
        result.recordUnreadable()
    }
    return result
}

internal fun omniSafDenialIsSourceWide(isRoot: Boolean, hasGrant: Boolean): Boolean =
    isRoot || !hasGrant

internal fun omniSafUnreadableRootStatus(hasGrant: Boolean): OmniScanCoverageStatus =
    if (hasGrant) OmniScanCoverageStatus.UNAVAILABLE else OmniScanCoverageStatus.DENIED

/** The scanner buffers rows per source and commits status/rows together only with a fresh grant. */
internal inline fun omniSafPublishIfGranted(hasGrant: Boolean, publish: () -> Unit): Boolean {
    if (!hasGrant) return false
    publish()
    return true
}

/** Reconcile buffered scan reports and rows before the complete scan result is exposed. */
internal fun <S, R> omniReconcileSafReadGrants(
    sources: MutableList<S>,
    resources: MutableList<R>,
    currentSafReadIds: Set<String>,
    safSourceId: (S) -> String?,
    resourceSourceId: (R) -> String,
    deny: (S) -> S,
) {
    val revokedIds = HashSet<String>()
    for (index in sources.indices) {
        val source = sources[index]
        val id = safSourceId(source) ?: continue
        if (id !in currentSafReadIds) {
            revokedIds += id
            sources[index] = deny(source)
        }
    }
    if (revokedIds.isNotEmpty()) resources.removeAll { resourceSourceId(it) in revokedIds }
}
