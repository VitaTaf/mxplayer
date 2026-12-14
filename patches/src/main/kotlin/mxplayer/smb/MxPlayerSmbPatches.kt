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

private const val VP_PATH = "lib/arm64-v8a/libmxvp.so"
private const val SMB2_PATH = "lib/arm64-v8a/libsmb2.so"
private const val REAL_SMB2_PATH = "lib/arm64-v8a/libsmb3.so"
private const val PROXY_RESOURCE = "/native/libsmbx.so"

private const val STOCK_VP_SHA256 = "5bd6a24235ca0220a2a9b770daa8d76d42c24fb339cca554e3acf7eb82221c34"
private const val SMB_1M_VP_SHA256 = "13db454b227703f8d989714f100d6350b5dca76a54b49738a50a79ba974dbdbc"
private const val IJKIO_LOG_VP_SHA256 = "ca25eaf5e6ecd73bcc7f061097e56fbd5694efd08b8ce8f8114e4747c9651f2e"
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
    description = "Raises MX Player's outer IJKIO AVIO buffer from FFmpeg's default 32 KiB to 1 MiB before the shared-cache/read-through layer, allowing larger sequential SMB reads without overriding libsmb2's requested count or negotiated maximum.",
    default = false,
) {
    compatibleWith(MX_PLAYER_PRO_1934)
    category("MX Player Pro")
    dependsOn(bypassMxPlayerResigningProtection)

    execute {
        val vp = get(VP_PATH, true)
        check(sha256(vp) != IJKIO_LOG_VP_SHA256) {
            "Increase SMB read buffer to 1 MiB cannot be enabled together with Log SMB streaming diagnostics. Disable the 1 MiB experiment for the diagnostic capture."
        }
        patchFileExact(
            file = vp,
            stockHash = STOCK_VP_SHA256,
            patchedHash = SMB_1M_VP_SHA256,
            label = "libmxvp.so outer IJKIO AVIO buffer",
            patches = listOf(
                // IJKIO URLProtocol open callback (VA/file offset 0xea134).
                // x23 holds the *outer* FFmpeg URLContext and x26 holds its
                // IJKIO private context. The 32 KiB reads observed at libsmb2
                // are already passed into ijkio_read(), so this is the layer
                // whose AVIO allocation must be enlarged.
                //
                // Replace the original instruction at 0xea16c:
                //   ldr x0, [x26, #8]
                // with a branch to verified executable NOP padding at 0x172e88.
                BytePatch(
                    0xea16c,
                    hex("400740f9"),
                    hex("47230214"),
                ),
                // Trampoline in existing .text padding:
                //   ldr x0, [x26, #8]      ; displaced original instruction
                //   mov w8, #0x100000      ; 1 MiB
                //   str w8, [x23, #0x24]   ; outer URLContext.max_packet_size
                //   b   0xea170            ; resume IJKIO open callback
                //
                // ffio_fdopen() subsequently allocates this 1 MiB destination
                // buffer before ijkio_read() is called, so larger read sizes are
                // memory-safe. The separate 4 KiB IJKIO background cache worker
                // is deliberately left unchanged.
                BytePatch(
                    0x172e88,
                    hex("1f2003d51f2003d51f2003d51f2003d5"),
                    hex("400740f90802a052e82600b9b7dcfd17"),
                ),
            ),
        )
    }
}

@Suppress("unused")
val logSmbStreamingDiagnostics = rawResourcePatch(
    name = "Log SMB streaming diagnostics",
    description = "Logs the size passed into MX Player's IJKIO read boundary and replaces ARM64 libsmb2.so with the transparent SMB diagnostic proxy, allowing the outer I/O request size to be correlated with the actual SMB request on the same thread.",
    default = false,
) {
    compatibleWith(MX_PLAYER_PRO_1934)
    category("MX Player Pro")
    dependsOn(bypassMxPlayerResigningProtection)

    execute {
        val vp = get(VP_PATH, true)
        check(sha256(vp) != SMB_1M_VP_SHA256) {
            "Log SMB streaming diagnostics cannot be enabled together with Increase SMB read buffer to 1 MiB. Disable the 1 MiB experiment for this diagnostic capture."
        }
        patchFileExact(
            file = vp,
            stockHash = STOCK_VP_SHA256,
            patchedHash = IJKIO_LOG_VP_SHA256,
            label = "libmxvp.so IJKIO read diagnostics",
            patches = listOf(
                // IJKIO URLProtocol read callback at VA/file offset 0xea298 has
                // signature (URLContext *h, unsigned char *buf, int size). By
                // 0xea2d8 the original buffer is saved in x19 and size in w20,
                // so logging here does not disturb the incoming arguments.
                BytePatch(
                    0xea2d8,
                    hex("f44f42a9"),
                    hex("ec220214"),
                ),
                // Avoid FFmpeg's variadic av_log()/va_list path entirely. The
                // trampoline calls Android's non-variadic __android_log_write()
                // and emits one of two fixed messages:
                //   MXIO 32K
                //   MXIO other
                // The downstream MXSMB line contains the exact SMB request size.
                // Both lines retain logcat PID/TID, making thread correlation
                // sufficient to locate the layer that introduces 32 KiB reads.
                BytePatch(
                    0x172e88,
                    hex("1f2003d51f2003d51f2003d51f2003d51f2003d51f2003d51f2003d51f2003d51f2003d51f2003d51f2003d51f2003d51f2003d51f2003d5"),
                    hex("f50300aa8000805262f6ffd0429436919f224071432400914200839ae10302aaf6420094e00315aae10313aae203142af44f42a908ddfd17"),
                ),
                // Fixed strings used as both Android log tag and message. Keeping
                // this path non-variadic prevents the diagnostic logger from
                // corrupting FFmpeg's va_list state.
                BytePatch(
                    0x40da5,
                    ByteArray(25),
                    hex("4d58494f2033324b004d58494f206f74686572000000000000"),
                ),
            ),
        )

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
