@file:Suppress("DEPRECATION")

package mxplayer.smb

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.rawResourcePatch
import java.io.File
import java.security.MessageDigest
import mxplayer.hdr10plus.bypassMxPlayerResigningProtection

private const val PACKAGE_NAME = "com.mxtech.videoplayer.pro"
private const val VERSION_NAME = "1.93.4"
private const val VERSION_CODE = 2001002584
private const val OFFICIAL_CERT_SHA256 = "0d9b4c778672e753d45aba4f10df31e1d10bf75b1245469131ef01b82f0f91b6"

private const val FFMPEG_PATH = "lib/arm64-v8a/libffmpeg.mx.so"
private const val SMB2_PATH = "lib/arm64-v8a/libsmb2.so"
private const val REAL_SMB2_PATH = "lib/arm64-v8a/libsmb3.so"
private const val PROXY_RESOURCE = "/native/libsmbx.so"

private const val STOCK_FFMPEG_SHA256 = "c48305271b0db9af76867812d9671c91738ca25ddc786df8dec82d066b1a5a2a"
private const val SMB_1M_FFMPEG_SHA256 = "aa2679cb508352c09b4d3a870c342b59e09ad35cb74458cf77777c17521e46d3"
private const val STOCK_SMB2_SHA256 = "3e39124be1d778cd0f72efbe562413887d52515f8fed8d35fab055836f6c70ab"
private const val REAL_SMB2_SHA256 = "6e4c89edb7e5ea7d65ea01cd2ddac34a14dff84da2af8a206514d4b8c0745d7d"
private const val PROXY_SHA256 = "ceadaba43e08e24426eda4b82e24ea54e40395c02881152ec4ff574a65f1aeb1"

private val MX_PLAYER_PRO_1934 = Compatibility(
    packageName = PACKAGE_NAME,
    name = "MX Player Pro",
    apkFileType = ApkFileType.APK_REQUIRED,
    signatures = setOf(OFFICIAL_CERT_SHA256),
    targets = listOf(AppTarget(VERSION_NAME, VERSION_CODE)),
)

private data class BytePatch(val offset: Int, val expected: ByteArray, val replacement: ByteArray)

private fun hex(value: String): ByteArray {
    require(value.length % 2 == 0)
    return ByteArray(value.length / 2) { index ->
        value.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(128 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private fun requireHash(file: File, expected: String, label: String) {
    val actual = sha256(file)
    check(actual == expected) {
        "$label hash mismatch. Expected $expected, found $actual. This patch only supports the verified MX Player Pro 1.93.4 build."
    }
}

private fun patchFileExact(
    file: File,
    stockHash: String,
    patchedHash: String,
    label: String,
    patches: List<BytePatch>,
) {
    when (val currentHash = sha256(file)) {
        patchedHash -> return
        stockHash -> Unit
        else -> error("$label hash mismatch. Expected stock $stockHash (or already-patched $patchedHash), found $currentHash.")
    }

    val bytes = file.readBytes()
    for (patch in patches) {
        check(patch.expected.size == patch.replacement.size)
        check(patch.offset >= 0 && patch.offset + patch.expected.size <= bytes.size) {
            "$label patch offset 0x${patch.offset.toString(16)} is outside the file."
        }
        val actual = bytes.copyOfRange(patch.offset, patch.offset + patch.expected.size)
        check(actual.contentEquals(patch.expected)) {
            "$label bytes at 0x${patch.offset.toString(16)} do not match the verified stock build."
        }
        patch.replacement.copyInto(bytes, patch.offset)
    }

    file.writeBytes(bytes)
    requireHash(file, patchedHash, "$label after patching")
}

private fun installRealSmb2(source: File, destination: File) {
    requireHash(source, STOCK_SMB2_SHA256, "Stock libsmb2.so")
    destination.parentFile?.mkdirs()
    destination.writeBytes(source.readBytes())
    patchFileExact(
        file = destination,
        stockHash = STOCK_SMB2_SHA256,
        patchedHash = REAL_SMB2_SHA256,
        label = "libsmb3.so",
        patches = listOf(
            // The stock library contains a single SONAME string at file offset 0x2644.
            // Keep the name the same length so no ELF layout changes are required.
            BytePatch(0x2644, hex("6c6962736d62322e736f"), hex("6c6962736d62332e736f")),
        ),
    )
}

private fun installProxy(destination: File) {
    val proxyBytes = object {}.javaClass.getResourceAsStream(PROXY_RESOURCE)?.use { it.readBytes() }
        ?: error("Patch bundle is missing $PROXY_RESOURCE")

    val digest = MessageDigest.getInstance("SHA-256").digest(proxyBytes)
        .joinToString("") { "%02x".format(it) }
    check(digest == PROXY_SHA256) {
        "Embedded SMB diagnostic proxy hash mismatch. Expected $PROXY_SHA256, found $digest."
    }

    destination.parentFile?.mkdirs()
    destination.writeBytes(proxyBytes)
    requireHash(destination, PROXY_SHA256, "Installed diagnostic libsmb2.so")
}

@Suppress("unused")
val increaseSmbReadBuffer = rawResourcePatch(
    name = "Increase SMB read buffer to 1 MiB",
    description = "Raises MX Player's FFmpeg AVIO buffer for SMB URLs from the default 32 KiB to 1 MiB, reducing per-read latency overhead while leaving libsmb2's negotiated maximum-read limit intact.",
    default = false,
) {
    compatibleWith(MX_PLAYER_PRO_1934)
    category("MX Player Pro")
    dependsOn(bypassMxPlayerResigningProtection)

    execute {
        val ffmpeg = get(FFMPEG_PATH, true)
        patchFileExact(
            file = ffmpeg,
            stockHash = STOCK_FFMPEG_SHA256,
            patchedHash = SMB_1M_FFMPEG_SHA256,
            label = "libffmpeg.mx.so SMB AVIO buffer",
            patches = listOf(
                // SMB open success path, immediately after smb2_get_max_read_size().
                //
                // Stock:
                //   ldr x8, [sp, #0x68]
                //   str w0, [x21, #0x20]   ; negotiated libsmb2 max read (8 MiB here)
                //   cbz x8, free_done
                //
                // Patched:
                //   str w0, [x21, #0x20]   ; preserve negotiated libsmb2 max read
                //   mov w0, #0x100000      ; 1 MiB
                //   str w0, [x19, #0x24]   ; URLContext buffer/max-packet field
                //
                // The following av_freep(&decoded_url) is made unconditional; av_freep
                // safely accepts a pointer whose value is null. ffio_fdopen later reads
                // URLContext+0x24 and allocates that many bytes for the AVIO buffer.
                BytePatch(
                    0x499844,
                    hex("e83740f9a02200b9680000b4"),
                    hex("a02200b90002a052602600b9"),
                ),
            ),
        )
    }
}

@Suppress("unused")
val logSmbStreamingDiagnostics = rawResourcePatch(
    name = "Log SMB streaming diagnostics",
    description = "Replaces MX Player's ARM64 libsmb2.so with a transparent diagnostic proxy and keeps the verified original as libsmb3.so, forcing every SMB consumer through the logger while preserving the original SMB implementation.",
    default = false,
) {
    compatibleWith(MX_PLAYER_PRO_1934)
    category("MX Player Pro")
    dependsOn(bypassMxPlayerResigningProtection)

    execute {
        val smb2 = get(SMB2_PATH, true)
        requireHash(smb2, STOCK_SMB2_SHA256, "libsmb2.so")

        // Preserve the exact MX Player SMB implementation under a distinct SONAME.
        val realSmb2 = get(REAL_SMB2_PATH, false)
        installRealSmb2(smb2, realSmb2)

        // All existing DT_NEEDED entries still request libsmb2.so, so replacing that
        // exact file with the proxy makes the hook unavoidable. The proxy depends on
        // and forwards to libsmb3.so for the original implementation.
        installProxy(smb2)
    }
}
