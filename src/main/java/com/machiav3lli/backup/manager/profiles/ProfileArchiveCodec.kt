/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles

import com.machiav3lli.backup.data.dbs.entity.Backup
import com.machiav3lli.backup.manager.handler.PGPHandler
import com.machiav3lli.backup.ui.pages.pref_encryption_mode
import com.machiav3lli.backup.utils.CIPHER_ALGORITHM
import com.machiav3lli.backup.ENCRYPTION
import com.machiav3lli.backup.utils.decryptStream
import com.machiav3lli.backup.utils.encryptStream
import com.machiav3lli.backup.utils.getCompressionLevel
import com.machiav3lli.backup.utils.getCompressionType
import com.machiav3lli.backup.utils.getCryptoSalt
import com.machiav3lli.backup.utils.getEncryptionPassword
import com.machiav3lli.backup.utils.initIv
import com.machiav3lli.backup.utils.isCompressionEnabled
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorOutputStream
import org.koin.java.KoinJavaComponent.get
import java.io.InputStream
import java.io.OutputStream

/** Uses Neo's configured encryption. An empty configured password is an error, not plaintext. */
class ProfileArchiveCodec(val encoding: ProfileEncoding) {
    companion object {
        private fun encryption(): String = when (pref_encryption_mode.value) {
            ENCRYPTION.NONE.ordinal -> "none"
            ENCRYPTION.PASSWORD.ordinal -> "password"
            ENCRYPTION.PGP.ordinal -> "pgp"
            else -> error("Unknown encryption mode")
        }

        fun legacy(backup: Backup): ProfileArchiveCodec {
            val encryption = when (backup.cipherType) {
                null, "" -> "none"
                CIPHER_ALGORITHM -> "password"
                "AES_256" -> "pgp" // BackupAppAction records the OpenPGP symmetric algorithm.
                else -> throw IllegalArgumentException("Unsupported legacy encryption algorithm")
            }
            return ProfileArchiveCodec(ProfileEncoding(
                backup.compressionType?.takeUnless { it.isEmpty() || it == "no" }, encryption,
                if (encryption == "password") requireNotNull(backup.iv) { "Missing encryption IV" } else byteArrayOf(),
                if (encryption == "password") getCryptoSalt() else byteArrayOf()))
        }

        fun configured(): ProfileArchiveCodec {
            val encryption = encryption()
            if (encryption != "none") check(getEncryptionPassword().isNotEmpty()) { "Set the encryption password first" }
            val compression = if (isCompressionEnabled()) getCompressionType().takeUnless { it == "no" } else null
            return ProfileArchiveCodec(ProfileEncoding(compression, encryption,
                if (encryption == "password") initIv(CIPHER_ALGORITHM) else byteArrayOf(),
                if (encryption == "password") getCryptoSalt() else byteArrayOf()))
        }
    }

    private fun password(): String {
        val mode = if (encoding.encryption == "password") ENCRYPTION.PASSWORD else ENCRYPTION.PGP
        check(pref_encryption_mode.value == mode.ordinal) { "Select ${encoding.encryption} encryption in preferences" }
        return getEncryptionPassword().also { check(it.isNotEmpty()) { "Encryption password is empty" } }
    }

    fun output(raw: OutputStream): OutputStream {
        var output = raw
        try {
            output = when (encoding.encryption) {
                "password" -> output.encryptStream(password(), encoding.salt, encoding.iv)
                "pgp" -> {
                    password()
                    get<PGPHandler>(PGPHandler::class.java).encryptStream(output).getOrThrow()
                        ?: error("PGP writer unavailable")
                }
                else -> output
            }
            return when (encoding.compression) {
                "gz" -> GzipCompressorOutputStream(output)
                "zst" -> ZstdCompressorOutputStream.builder().setOutputStream(output)
                    .setLevel(getCompressionLevel()).get()
                else -> output
            }
        } catch (e: Throwable) { output.close(); throw e }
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
