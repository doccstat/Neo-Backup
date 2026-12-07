/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles

import com.machiav3lli.backup.ENCRYPTION
import com.machiav3lli.backup.manager.handler.PGPHandler
import com.machiav3lli.backup.ui.pages.pref_encryption_mode
import com.machiav3lli.backup.utils.decryptStream
import com.machiav3lli.backup.utils.getEncryptionPassword
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream
import org.koin.java.KoinJavaComponent.get
import java.io.InputStream

/** Decoder for v1 vaults, which store a separate salt/IV for each archive. */
internal class ProfileArchiveCodec(private val encoding: ProfileEncoding) {
    private fun password(): String {
        val mode = if (encoding.encryption == "password") ENCRYPTION.PASSWORD else ENCRYPTION.PGP
        check(pref_encryption_mode.value == mode.ordinal) { "Select ${encoding.encryption} encryption in preferences" }
        return getEncryptionPassword().also { check(it.isNotEmpty()) { "Encryption password is empty" } }
    }

    fun input(raw: InputStream): InputStream {
        var input = raw
        try {
            input = when (encoding.encryption) {
                "password" -> input.decryptStream(password(), encoding.salt, encoding.iv)
                "pgp" -> {
                    password()
                    get<PGPHandler>(PGPHandler::class.java).decryptStream(input).getOrThrow()
                }
                else -> input
            }
            return when (encoding.compression) {
                "gz" -> GzipCompressorInputStream(input)
                "zst" -> ZstdCompressorInputStream(input)
                else -> input
            }
        } catch (e: Throwable) { input.close(); throw e }
    }
}
