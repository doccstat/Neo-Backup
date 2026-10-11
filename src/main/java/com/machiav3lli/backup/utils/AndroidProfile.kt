/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.machiav3lli.backup.utils

/** Android user/profile identity, independent of Binder callers and filesystem aliases. */
internal object AndroidProfile {
    // Android's multi-user UID layout: userId * PER_USER_RANGE + appId.
    // UserHandle.PER_USER_RANGE/getUserId are hidden APIs. Keep the layout here
    // instead of reflecting on them and silently targeting the owner on failure.
    // https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/os/UserHandle.java
    private const val UID_RANGE = 100_000

    fun fromUid(uid: Int): Int {
        require(uid >= 0) { "Cannot determine Android profile from invalid UID $uid" }
        return uid / UID_RANGE
    }
}
