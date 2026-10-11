/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.machiav3lli.backup.utils

/** Arguments for the pause script, which runs as root. Never accept process-group IDs. */
internal object ProcessIds {
    fun arguments(pids: List<String>?): String {
        if (pids.isNullOrEmpty()) return ""
        require(pids.all { pid ->
            pid.isNotEmpty() && pid[0] in '1'..'9' && pid.all { it in '0'..'9' } &&
                pid.toIntOrNull() != null
        }) { "Invalid process ID returned by pause script" }
        // An empty separator used to turn 123, 456 into the unrelated PID 123456.
        return pids.joinToString(separator = " ", prefix = " ")
    }
}
