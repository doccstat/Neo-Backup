/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles

import android.content.Context
import android.os.Process
import com.machiav3lli.backup.utils.AndroidProfile
import com.machiav3lli.backup.manager.handler.ShellHandler
import com.machiav3lli.backup.utils.ProfileRules
import com.machiav3lli.backup.utils.ProfileTarget
import com.machiav3lli.backup.utils.ProfileUser
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable
data class ProfileCopies(
    val users: List<ProfileUser>, val targets: List<ProfileTarget>, val messages: List<String>,
) {
    fun checked(packageName: String): ProfileCopies {
        ProfileRules.requirePackage(packageName)
        require(users.distinctBy { it.id }.size == users.size) { "Duplicate users" }
        require(targets.distinctBy { it.key }.size == targets.size) { "Duplicate profile packages" }
        targets.forEach { target ->
            require(target.packageName == packageName && target.user.unlocked &&
                users.singleOrNull { it.id == target.user.id } == target.user) { "Mismatched profile catalog" }
        }
        return this
    }
}

/** Binder probe runs as root while Neo itself stays exclusively in the hosting profile. */
class ProfileDiscovery(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = false }
    private fun probe(arguments: String): String {
        check(AndroidProfile.fromUid(Process.myUid()) == 0) { "Choose profiles from Neo in owner user 0" }
        val apk = ProfileRules.quote(context.applicationInfo.sourceDir)
        val command = "CLASSPATH=$apk /system/bin/app_process /system/bin " +
            "com.machiav3lli.backup.manager.profiles.ProfileProbe $arguments"
        val result = ShellHandler.runAsRoot(command)
        return result.out.singleOrNull { it.startsWith("NEO_PROFILES_V1=") }
            ?.removePrefix("NEO_PROFILES_V1=") ?: error("Profile probe did not return a complete catalog")
    }
    fun users(): List<ProfileUser> = json.decodeFromString<List<ProfileUser>>(probe("users"))
        .also { users -> require(users.distinctBy { it.id }.size == users.size) }
        .sortedBy { it.id }

    fun copies(packageName: String): ProfileCopies {
        ProfileRules.requirePackage(packageName)
        if (packageName.startsWith("com.machiav3lli.backup")) return ProfileCopies(emptyList(), emptyList(), emptyList())
        return json.decodeFromString<ProfileCopies>(probe("copies ${ProfileRules.quote(packageName)}"))
            .checked(packageName)
    }

    fun current(expected: ProfileTarget): ProfileTarget {
        val actual = json.decodeFromString<List<ProfileTarget>>(
            probe("apps ${expected.user.id} ${ProfileRules.quote(expected.packageName)}")
        ).singleOrNull() ?: error("Package is not installed for selected user")
        ProfileRules.requireSameInstallation(expected, actual)
        return actual
    }

}
