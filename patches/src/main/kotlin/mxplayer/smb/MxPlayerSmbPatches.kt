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

private const val HELLO_PATH = "lib/arm64-v8a/libhello.so"
private const val VP_PATH = "lib/arm64-v8a/libmxvp.so"
private const val FFMPEG_PATH = "lib/arm64-v8a/libffmpeg.mx.so"
private const val SMB2_PATH = "lib/arm64-v8a/libsmb2.so"
private const val SHIM_PATH = "lib/arm64-v8a/libsmbx.so"
private const val SHIM_RESOURCE = "/native/libsmbx.so"

private const val STOCK_HELLO_SHA256 = "a51ce194c90638c76707112cf2914a3ec390cb3b7fb3a89eda56a53ce9d6290b"
private const val LOGGING_HELLO_SHA256 = "f726339d54eff2ee06743861333728bc67f4e22e76d20a1bba7c716745013813"
private const val STOCK_VP_SHA256 = "5bd6a24235ca0220a2a9b770daa8d76d42c24fb339cca554e3acf7eb82221c34"
private const val LOGGING_VP_SHA256 = "17227988c8dddda43354dc2aac2534d1c0cce2da916a30fe012bc61875588a63"
private const val STOCK_FFMPEG_SHA256 = "c48305271b0db9af76867812d9671c91738ca25ddc786df8dec82d066b1a5a2a"
private const val LOGGING_FFMPEG_SHA256 = "3d7cb47363667280838cdae849771960e8b7d7e013970b4412ca6846316693b3"
private const val STOCK_SMB2_SHA256 = "3e39124be1d778cd0f72efbe562413887d52515f8fed8d35fab055836f6c70ab"
private const val SHIM_SHA256 = "cdbf03a7a9631ae3369253412fb83ff6e2f42ab79ed2cb7a6d9aeadedf78225c"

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

private fun installShim(destination: File) {
    val shimBytes = object {}.javaClass.getResourceAsStream(SHIM_RESOURCE)?.use { it.readBytes() }
        ?: error("Patch bundle is missing $SHIM_RESOURCE")

    val digest = MessageDigest.getInstance("SHA-256").digest(shimBytes)
        .joinToString("") { "%02x".format(it) }
    check(digest == SHIM_SHA256) {
        "Embedded libsmbx.so hash mismatch. Expected $SHIM_SHA256, found $digest."
    }

    destination.parentFile?.mkdirs()
    destination.writeBytes(shimBytes)
    requireHash(destination, SHIM_SHA256, "Installed libsmbx.so")
}

@Suppress("unused")
val logSmbStreamingDiagnostics = rawResourcePatch(
    name = "Log SMB streaming diagnostics",
    description = "Interposes MX Player's ARM64 SMB reads from both libffmpeg.mx.so (playback) and libmxvp.so (browser/sidecar access) to log read sizes, offsets, completion latency, effective throughput, submission gaps, in-flight depth, and negotiated maximum read size without changing SMB read behavior.",
    default = false,
) {
    compatibleWith(MX_PLAYER_PRO_1934)
    category("MX Player Pro")
    dependsOn(bypassMxPlayerResigningProtection)

    execute {
        val smb2 = get(SMB2_PATH, true)
        requireHash(smb2, STOCK_SMB2_SHA256, "libsmb2.so")

        val hello = get(HELLO_PATH, true)
        patchFileExact(
            file = hello,
            stockHash = STOCK_HELLO_SHA256,
            patchedHash = LOGGING_HELLO_SHA256,
            label = "libhello.so SMB dependency",
            patches = listOf(
                // libhello.so is MX Player's top-level native library and directly
                // depends on libsmb2.so even though it does not import SMB symbols.
                // If left untouched, Android loads the real libsmb2.so as a root-level
                // sibling before libsmbx.so, so FFmpeg can bind smb2_read_async directly
                // to the real library and bypass the diagnostic interposer.
                BytePatch(0x417, hex("6c6962736d62322e736f"), hex("6c6962736d62782e736f")),
            ),
        )

        val ffmpeg = get(FFMPEG_PATH, true)
        patchFileExact(
            file = ffmpeg,
            stockHash = STOCK_FFMPEG_SHA256,
            patchedHash = LOGGING_FFMPEG_SHA256,
            label = "libffmpeg.mx.so SMB dependency",
            patches = listOf(
                // FFmpeg contains MX Player's actual smb:// playback protocol.
                // Route its direct libsmb2 dependency through the diagnostic shim.
                BytePatch(0x8e8a, hex("6c6962736d62322e736f"), hex("6c6962736d62782e736f")),
            ),
        )

        val vp = get(VP_PATH, true)
        patchFileExact(
            file = vp,
            stockHash = STOCK_VP_SHA256,
            patchedHash = LOGGING_VP_SHA256,
            label = "libmxvp.so SMB dependency",
            patches = listOf(
                // Keep the existing DT_NEEDED string-table slot and replace the
                // same-length dependency name: libsmb2.so -> libsmbx.so.
                // libsmbx.so itself depends on the original libsmb2.so and only
                // interposes smb2_read_async().
                BytePatch(0xc861, hex("6c6962736d62322e736f"), hex("6c6962736d62782e736f")),
            ),
        )

        val shim = get(SHIM_PATH, false)
        installShim(shim)
    }
}
