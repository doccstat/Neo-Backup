/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles

import com.machiav3lli.backup.data.dbs.entity.Backup
import com.machiav3lli.backup.utils.ProfileData

/** MODE_DATA/Backup.hasMode includes other data types; use the actual archive flags here. */
fun Backup.profileData(): Set<ProfileData> = listOf(
    ProfileData.CE to hasAppData,
    ProfileData.DE to hasDevicesProtectedData,
    ProfileData.EXTERNAL to hasExternalData,
    ProfileData.OBB to hasObbData,
    ProfileData.MEDIA to hasMediaData,
).filter { it.second }.map { it.first }.toSet()
