/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.machiav3lli.backup.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidProfileTest {
    @Test
    fun ownerSystemAndAppUids() {
        for (uid in listOf(0, 1_000, 2_000, 10_123, 99_999)) {
            assertEquals(0, AndroidProfile.fromUid(uid))
        }
    }

    @Test
    fun userBoundaryIsNotAnAppIdBoundary() {
        assertEquals(0, AndroidProfile.fromUid(99_999))
        assertEquals(1, AndroidProfile.fromUid(100_000))
        assertEquals(1, AndroidProfile.fromUid(110_123))
        assertEquals(1, AndroidProfile.fromUid(199_999))
        assertEquals(2, AndroidProfile.fromUid(200_000))
    }

    @Test
    fun workProfileUid() {
        assertEquals(10, AndroidProfile.fromUid(1_010_123))
    }

    @Test
    fun highOemCloneProfileUid() {
        // Representative OEM ID, not a hard-coded assumption about any device.
        assertEquals(999, AndroidProfile.fromUid(99_910_123))
    }

    @Test
    fun samePackageInDifferentProfilesKeepsDifferentUserIds() {
        for (user in listOf(0, 1, 10, 11, 128, 900, 901, 999)) {
            assertEquals(user, AndroidProfile.fromUid(user * 100_000 + 10_123))
        }
    }

    @Test
    fun largestNonNegativeUidDoesNotOverflow() {
        assertEquals(21_474, AndroidProfile.fromUid(Int.MAX_VALUE))
    }

    @Test
    fun appUidGuardAcceptsOnlyTheSelectedProfile() {
        for (profile in listOf(0, 10, 900, 901)) {
            for (appId in listOf(10_000, 10_334, 90_000, 99_999)) {
                val uid = profile * 100_000 + appId
                assertTrue(AndroidProfile.isAppUidInProfile(uid, profile))
                assertFalse(AndroidProfile.isAppUidInProfile(uid, profile + 1))
            }
        }
    }

    @Test
    fun appUidGuardRejectsSystemUidsInEveryProfile() {
        for (profile in listOf(0, 10, 900, 901)) {
            for (appId in listOf(0, 1_000, 2_000, 9_999)) {
                assertFalse(AndroidProfile.isAppUidInProfile(profile * 100_000 + appId, profile))
            }
        }
        assertFalse(AndroidProfile.isAppUidInProfile(-1, 0))
        assertFalse(AndroidProfile.isAppUidInProfile(10_334, -1))
    }

    @Test(expected = IllegalArgumentException::class)
    fun unknownUidMustNotSilentlyBecomeOwner() {
        AndroidProfile.fromUid(-1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun minimumUidIsRejected() {
        AndroidProfile.fromUid(Int.MIN_VALUE)
    }
}
