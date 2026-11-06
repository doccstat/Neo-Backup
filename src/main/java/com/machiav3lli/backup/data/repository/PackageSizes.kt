/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.data.repository

import com.machiav3lli.backup.data.entity.Package
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.yield

/** Publish metadata before querying sizes; replace rows rather than mutating published objects. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<List<Package>>.withStorageStats(
    foreground: Flow<Boolean>,
    readStats: suspend (Package) -> Package,
): Flow<List<Package>> = transformLatest { packages ->
    val updated = packages.toMutableList()
    emit(updated.toList())
    // transformLatest starts undispatched: let its upstream observe changes before blocking Binder.
    yield()
    var lastEmission = System.nanoTime()
    for ((index, pkg) in packages.withIndex()) {
        if (!pkg.storageStatsPending) continue
        foreground.first { it }
        currentCoroutineContext().ensureActive()
        // A running Binder call cannot be cancelled; never start another after cancellation.
        updated[index] = readStats(pkg)
        currentCoroutineContext().ensureActive()
        // Bound list recompositions when Android answers many size queries quickly.
        if (System.nanoTime() - lastEmission >= 250_000_000L) {
            emit(updated.toList())
            lastEmission = System.nanoTime()
        }
    }
    emit(updated.toList())
}
