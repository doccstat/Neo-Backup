/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.data.repository

import com.machiav3lli.backup.Sort
import com.machiav3lli.backup.data.dbs.entity.AppInfo
import com.machiav3lli.backup.data.dbs.entity.Backup
import com.machiav3lli.backup.data.entity.Package
import com.machiav3lli.backup.utils.applySort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PackageSizesTest {
    private fun pkg(name: String, installed: Boolean = true) = Package(
        AppInfo(name, name, "1", 1, 0, null, isSystem = false, permissions = emptyList())
            .apply { this.installed = installed }
    ).withCatalogBackups(emptySet())

    @Test(timeout = 5000)
    fun metadataArrivesBeforeBlockedSizesAndPublishedRowsStayUnchanged() = runBlocking {
        val original = pkg("com.example.app")
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val output = Channel<List<Package>>(Channel.UNLIMITED)
        val job = launch {
            flowOf(listOf(original)).withStorageStats(flowOf(true)) {
                entered.complete(Unit)
                release.await()
                it.withStorageStats(null)
            }.collect { output.send(it) }
        }
        try {
            val first = output.receive().single()
            entered.await()
            assertTrue(first.storageStatsPending)
            assertFalse(first.storageStatsUnavailable)
            release.complete(Unit)
            val last = output.receive().single()
            assertTrue(last.storageStatsUnavailable)
            assertFalse(last.storageStatsPending)
            assertTrue(first.storageStatsPending)
            assertNotEquals(first, last)
            job.join()
        } finally { job.cancelAndJoin() }
    }

    @Test(timeout = 5000)
    fun pauseBeforeNextQueryAndResumeWithoutRepeatingCompletedWork() = runBlocking {
        val foreground = MutableStateFlow(false)
        val firstEntered = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val output = Channel<List<Package>>(Channel.UNLIMITED)
        val calls = mutableListOf<String>()
        val job = launch {
            flowOf(listOf(pkg("a"), pkg("b"))).withStorageStats(foreground) {
                calls += it.packageName
                if (calls.size == 1) {
                    firstEntered.complete(Unit)
                    release.await()
                } else secondEntered.complete(Unit)
                it.withStorageStats(null)
            }.collect { output.send(it) }
        }
        try {
            assertEquals(2, output.receive().size)
            assertNull(withTimeoutOrNull(50) { firstEntered.await() })
            foreground.value = true
            firstEntered.await()
            foreground.value = false
            release.complete(Unit)
            assertNull(withTimeoutOrNull(50) { secondEntered.await() })
            foreground.value = true
            secondEntered.await()
            job.join()
            assertEquals(listOf("a", "b"), calls)
        } finally { job.cancelAndJoin() }
    }

    @Test(timeout = 5000)
    fun newerCatalogCancelsObsoleteScanAfterAnUncancellableCallReturns() = runBlocking {
        val catalog = MutableStateFlow(listOf(pkg("old-a"), pkg("old-b")))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val output = Channel<List<Package>>(Channel.UNLIMITED)
        val calls = mutableListOf<String>()
        val job = launch {
            catalog.withStorageStats(flowOf(true)) {
                calls += it.packageName
                entered.complete(Unit)
                withContext(NonCancellable) { release.await() }
                it.withStorageStats(null)
            }.collect { output.send(it) }
        }
        try {
            output.receive()
            entered.await()
            catalog.value = emptyList()
            // Wait for the upstream transform to process cancellation before releasing Binder.
            assertNull(withTimeoutOrNull(50) { output.receive() })
            release.complete(Unit)
            assertTrue(output.receive().isEmpty())
            assertEquals(listOf("old-a"), calls)
        } finally {
            release.complete(Unit)
            job.cancelAndJoin()
        }
    }

    @Test(timeout = 5000)
    fun blockingSizeReadDoesNotBlockUpstreamCancellation() = runBlocking {
        val catalog = MutableStateFlow(listOf(pkg("old-a"), pkg("old-b")))
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val output = Channel<List<Package>>(Channel.UNLIMITED)
        val calls = CopyOnWriteArrayList<String>()
        val job = launch {
            catalog.withStorageStats(flowOf(true)) {
                calls += it.packageName
                entered.complete(Unit)
                check(release.await(3, TimeUnit.SECONDS))
                it.withStorageStats(null)
            }.flowOn(Dispatchers.IO).collect { output.send(it) }
        }
        try {
            output.receive()
            entered.await()
            catalog.value = emptyList()
            assertNull(withTimeoutOrNull(50) { output.receive() })
            release.countDown()
            assertTrue(output.receive().isEmpty())
            assertEquals(listOf("old-a"), calls)
        } finally {
            release.countDown()
            job.cancelAndJoin()
        }
    }

    @Test(timeout = 5000)
    fun emptyUninstalledAndSpecialRowsNeverQuerySizes() = runBlocking {
        for (rows in listOf(emptyList(), listOf(pkg("gone", false), pkg("special.sms")))) {
            val results = flowOf(rows).withStorageStats(flowOf(false)) {
                error("Unexpected size query: ${it.packageName}")
            }.toList()
            assertEquals(rows, results.first())
            assertEquals(rows, results.last())
        }
    }

    @Test(timeout = 5000)
    fun backupUpdatesRemainObservableWithoutRestartingBlockedSizeReads() = runBlocking {
        val original = pkg("com.example.app")
        val backups = MutableStateFlow(emptySet<Backup>())
        val output = Channel<List<Package>>(Channel.UNLIMITED)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val job = launch {
            flowOf(listOf(original)).withStorageStats(flowOf(true)) {
                calls++
                entered.complete(Unit)
                release.await()
                it.withStorageStats(null)
            }.combine(backups) { rows, history ->
                rows.map { it.withCatalogBackups(history) }
            }.collect { output.send(it) }
        }
        try {
            val before = output.receive().single()
            entered.await()
            backups.value = setOf(Backup(
                packageName = original.packageName, packageLabel = "App",
                backupDate = LocalDateTime.of(2026, 1, 1, 0, 0), cpuArch = null,
            ))
            val after = output.receive().single()
            assertTrue(after.storageStatsPending)
            assertNotEquals(before, after)
            assertEquals(before, original)
            assertEquals(1, calls)
        } finally { job.cancelAndJoin() }
    }

    @Test
    fun installedAndEnabledChangesAreObservableBeforeSizesArrive() {
        val installed = pkg("com.example.app")
        val disabled = pkg("com.example.app").also { (it.packageInfo as AppInfo).enabled = false }
        val uninstalled = pkg("com.example.app", installed = false)
        assertTrue(installed.storageStatsPending)
        assertTrue(disabled.storageStatsPending)
        assertNotEquals(installed, disabled)
        assertNotEquals(installed, uninstalled)
        assertNotEquals(disabled, uninstalled)
    }

    @Test
    fun pendingAndFailedSizesSortAfterKnownZeroInBothDirections() {
        val pending = pkg("a")
        val failed = pkg("b").withStorageStats(null)
        val zero = pkg("c", installed = false)
        val rows = listOf(pending, failed, zero)
        for (sort in listOf(Sort.APP_SIZE, Sort.DATA_SIZE, Sort.APPDATA_SIZE)) {
            for (ascending in listOf(true, false)) {
                assertEquals(listOf(zero, pending, failed), rows.applySort(sort.ordinal, ascending))
            }
        }
        assertEquals(rows, rows.applySort(Sort.PACKAGENAME.ordinal, true))
        assertEquals(rows.reversed(), rows.applySort(Sort.PACKAGENAME.ordinal, false))
    }
}
