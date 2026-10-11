/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.machiav3lli.backup.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProcessIdsTest {
    @Test
    fun noStoppedProcessesMeansNoArguments() {
        assertEquals("", ProcessIds.arguments(null))
        assertEquals("", ProcessIds.arguments(emptyList()))
    }

    @Test
    fun singleProcessHasOneLeadingSeparator() {
        assertEquals(" 123", ProcessIds.arguments(listOf("123")))
    }

    @Test
    fun multipleProcessesMustNotBecomeOneUnrelatedPid() {
        assertEquals(" 123 456 789", ProcessIds.arguments(listOf("123", "456", "789")))
    }

    @Test
    fun onlyPositiveIndividualProcessIdsAreAccepted() {
        for (invalid in listOf("", "0", "-1", "+1", "01", " 123", "1 2", "1;id", "2147483648")) {
            assertThrows(IllegalArgumentException::class.java) {
                ProcessIds.arguments(listOf("123", invalid))
            }
        }
    }
}
