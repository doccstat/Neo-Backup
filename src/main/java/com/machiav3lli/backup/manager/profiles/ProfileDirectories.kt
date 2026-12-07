/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles

import android.content.Context
import com.machiav3lli.backup.manager.handler.ShellHandler
import com.machiav3lli.backup.utils.ProfileData
import com.machiav3lli.backup.utils.ProfileRules
import com.machiav3lli.backup.utils.ProfileRules.quote
import com.machiav3lli.backup.utils.ProfileTarget

/** The live endpoint of an action. Never resolve paths from backup properties. */
internal class ProfileDirectories(context: Context) {
    private val discovery = ProfileDiscovery(context)
    private fun root(command: String) = ShellHandler.runAsRoot(command).out.joinToString("\n").trim()

    private fun stat(path: String): List<String> {
        if (path.isEmpty()) return emptyList()
        val p = quote(path)
        return root("if [ -d $p ]; then /system/bin/toybox readlink -f $p && /system/bin/toybox stat -L -c '%u %d:%i' $p; " +
            "elif [ -e $p ] || [ -L $p ]; then exit 1; fi").lines().filter { it.isNotEmpty() }
    }

    fun check(target: ProfileTarget, kinds: Set<ProfileData>, restoring: Boolean): Map<ProfileData, String> {
        discovery.current(target)
        val nodes = mutableMapOf<ProfileData, String>()
        val otherUsers by lazy { discovery.users().filter { it.id != target.user.id } }
        for (kind in kinds) {
            val path = kind.path(target)
            val privateData = kind == ProfileData.CE || kind == ProfileData.DE
            var info = stat(path)
            if (info.isEmpty() && !restoring && kind != ProfileData.CE) continue
            // Neo can create a missing external app directory under an existing, isolated Android tree.
            val parent = info.isEmpty() && restoring && !privateData
            if (parent) info = stat(path.substringBeforeLast('/'))
            check(info.size == 2) { "Missing $kind directory for ${target.packageName} in user ${target.user.id}: $path" }
            ProfileRules.requirePath(target, kind, if (parent) "${info[0]}/${target.packageName}" else info[0])
            val (uid, node) = info[1].split(' ')
            check(node.matches(Regex("[0-9]+:[0-9]+")) && node !in nodes.values) { "Data roots alias each other" }
            if (privateData) {
                check(uid.toInt() == target.uid) { "$path does not belong to UID ${target.uid}" }
            } else {
                val paths = otherUsers.map {
                    val other = kind.externalPath(it.id, target.packageName)
                    quote(if (parent) other.substringBeforeLast('/') else other)
                }
                if (paths.isNotEmpty()) {
                    val others = root("for p in ${paths.joinToString(" ")}; do if [ -e \"\$p\" ]; then " +
                        "/system/bin/toybox stat -L -c '%d:%i' \"\$p\" || exit 1; fi; done")
                    check(node !in others.lines()) { "$path is shared with another user" }
                }
            }
            nodes[kind] = node
        }
        return nodes
    }
}
