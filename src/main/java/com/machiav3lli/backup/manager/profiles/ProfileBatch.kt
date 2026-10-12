/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles

import com.machiav3lli.backup.utils.ProfileData
import com.machiav3lli.backup.utils.ProfileRules
import com.machiav3lli.backup.utils.ProfileTarget
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.time.Instant

/** A frozen, explicitly confirmed data-only batch. Never identifies an app by package name alone. */
class ProfileBatch private constructor(val items: List<Item>, val restoring: Boolean) {
    data class Item(val target: ProfileTarget, val snapshot: ProfileSnapshot?)

    suspend fun execute(
        current: (ProfileTarget) -> ProfileTarget,
        backup: suspend (ProfileTarget) -> Unit,
        restore: suspend (ProfileTarget, ProfileSnapshot) -> Unit,
        progress: (Int, Item?) -> Unit,
    ) {
        // Reject a stale/locked/recreated member before starting ANY member of the batch.
        items.forEach { item ->
            currentCoroutineContext().ensureActive()
            progress(0, item)
            ProfileRules.requireSameInstallation(item.target, current(item.target))
        }
        items.forEachIndexed { index, item ->
            currentCoroutineContext().ensureActive()
            progress(index, item)
            if (restoring) restore(item.target, requireNotNull(item.snapshot)) else backup(item.target)
            progress(index + 1, null)
        }
    }

    companion object {
        fun backupApp(packageName: String, modes: Map<ProfileTarget, Int>): ProfileBatch {
            modes.forEach { (target, mode) ->
                require(target.packageName == packageName && target.user.id != 0) {
                    "Select other-profile copies of this app only"
                }
                ProfileData.fromMode(mode)
            }
            return plan(modes.keys.toList(), modes.keys.map { it.key }.toSet(), false)
        }

        fun compatibleSnapshots(target: ProfileTarget, snapshots: List<ProfileSnapshot>): List<ProfileSnapshot> =
            snapshots.mapNotNull { snapshot -> runCatching {
                ProfileRules.requireRestore(snapshot.target, target)
                Instant.parse(snapshot.created) to snapshot
            }.getOrNull() }.sortedByDescending { it.first }.map { it.second }

        fun plan(
            apps: List<ProfileTarget>,
            selected: Set<String>,
            restoring: Boolean,
            snapshots: Map<String, List<ProfileSnapshot>> = emptyMap(),
        ): ProfileBatch {
            require(selected.isNotEmpty()) { "Select at least one app" }
            require(apps.distinctBy { it.key }.size == apps.size) { "Duplicate profile identity" }
            val byKey = apps.associateBy { it.key }
            val items = selected.sorted().map { key ->
                val target = requireNotNull(byKey[key]) { "Selection is no longer in the visible catalog; refresh apps" }
                require(target.user.unlocked) { "User ${target.user.id} is locked or stopped" }
                require(!target.packageName.startsWith("com.machiav3lli.backup")) { "Neo cannot operate on itself" }
                val snapshot = if (restoring) requireNotNull(
                    compatibleSnapshots(target, snapshots[key].orEmpty()).firstOrNull()
                ) { "No compatible data snapshot for ${target.packageName} / user ${target.user.id}" } else null
                Item(target, snapshot)
            }
            return ProfileBatch(items.toList(), restoring)
        }
    }
}
