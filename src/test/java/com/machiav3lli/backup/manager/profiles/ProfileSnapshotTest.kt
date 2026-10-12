/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles

import com.machiav3lli.backup.utils.ProfileData
import com.machiav3lli.backup.utils.ProfileTarget
import com.machiav3lli.backup.utils.ProfileUser
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ProfileSnapshotTest {
    private val target = ProfileTarget(ProfileUser(900, 10, "Clone", true), "com.example.fixture",
        90010334, 7, "1.2", 1234, "/data/user/900/com.example.fixture", "/data/user_de/900/com.example.fixture",
        listOf("/data/app/base.apk"), listOf("a".repeat(64)))
    private val archive = ProfileArchive(ProfileData.CE, "data.tar", 1024, "b".repeat(64), ProfileEncoding())
    private val snapshot = ProfileSnapshot(id = "12345678-1234-1234-1234-123456789abc",
        created = "2026-10-11T00:00:00Z", target = target, archives = listOf(archive))

    @Test fun jsonRoundTripsCompleteIdentity() {
        assertEquals(snapshot, Json.decodeFromString<ProfileSnapshot>(Json.encodeToString(snapshot)))
    }

    @Test fun rejectsWrongNamespaceUnsafeFilenamesAndUnknownFormat() {
        assertThrows(IllegalArgumentException::class.java) { archive.copy(file = "../data.tar") }
        assertThrows(IllegalArgumentException::class.java) { archive.copy(kind = ProfileData.DE) }
        assertThrows(IllegalArgumentException::class.java) { archive.copy(sha256 = "bad") }
        assertThrows(IllegalArgumentException::class.java) { snapshot.copy(format = 99) }
        assertThrows(IllegalArgumentException::class.java) { snapshot.copy(id = "../escape") }
        assertThrows(IllegalArgumentException::class.java) { snapshot.copy(archives = listOf(archive, archive)) }
        assertThrows(IllegalArgumentException::class.java) { snapshot.copy(archives = emptyList()) }
    }

    @Test fun validationAlsoRunsOnUntrustedJson() {
        val json = Json.encodeToString(snapshot)
        assertThrows(IllegalArgumentException::class.java) {
            Json.decodeFromString<ProfileSnapshot>(json.replace("data.tar", "../escape.tar"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Json.decodeFromString<ProfileSnapshot>(json.replace("90010334", "10334"))
        }
    }

    @Test fun checksEncodingAndAllowsEachDataTypeWithoutCredentialData() {
        assertThrows(IllegalArgumentException::class.java) { ProfileEncoding(compression = "unknown") }
        assertThrows(IllegalArgumentException::class.java) { ProfileEncoding(encryption = "password") }
        for (kind in ProfileData.entries) {
            val partial = snapshot.copy(archives = listOf(archive.copy(kind = kind, file = kind.archiveName + ".tar")))
            assertEquals(partial, Json.decodeFromString<ProfileSnapshot>(Json.encodeToString(partial)))
            assertEquals(listOf(kind), partial.archives.map { it.kind })
        }
    }

    @Test fun locksAreSharedByPackageNotProfile() {
        assertSame(ProfileOperationLocks.forPackage(target.packageName), ProfileOperationLocks.forPackage(target.packageName))
        assertNotSame(ProfileOperationLocks.forPackage(target.packageName), ProfileOperationLocks.forPackage("com.example.other"))
    }
}
