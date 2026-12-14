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
private const val FFMPEG_PATH = "lib/arm64-v8a/libffmpeg.mx.so"
private const val SMB2_PATH = "lib/arm64-v8a/libsmb2.so"
private const val REAL_SMB2_PATH = "lib/arm64-v8a/libsmb3.so"
private const val PROXY_RESOURCE = "/native/libsmbx.so"

private const val STOCK_VP_SHA256 = "5bd6a24235ca0220a2a9b770daa8d76d42c24fb339cca554e3acf7eb82221c34"
private const val SMB_1M_VP_SHA256 = "13db454b227703f8d989714f100d6350b5dca76a54b49738a50a79ba974dbdbc"
private const val STOCK_FFMPEG_SHA256 = "c48305271b0db9af76867812d9671c91738ca25ddc786df8dec82d066b1a5a2a"
private const val FFURL_LOG_FFMPEG_SHA256 = "2bf71f4e600e301141e2da7c5aaa554d929952f2a2e44c89d250c03129dc6299"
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
    description = "Logs every FFmpeg ffurl_read() request size and caller, then replaces ARM64 libsmb2.so with the transparent MXSMB proxy so the generic URL-read boundary can be correlated with exact downstream SMB requests.",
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
            patchedHash = FFURL_LOG_FFMPEG_SHA256,
            label = "libffmpeg.mx.so URL read diagnostics",
            patches = listOf(
                // ffurl_read() has already saved its incoming URLContext, buffer,
                // and requested size into x20, x21, and w19 by 0x3ea804.
                // Replace only the following `mov x25, xzr` with a branch into
                // verified zero-filled executable alignment padding at 0x637e04.
                BytePatch(
                    0x3ea804,
                    hex("f9031faa"),
                    hex("80350914"),
                ),
                // Diagnostic trampoline in .text padding (0x637e04..0x637e3f):
                //
                //   av_log(NULL, AV_LOG_INFO, "MXURL %d %p\n", size, caller_lr)
                //
                // The caller return address identifies how ffurl_read() was
                // reached. In particular, AVIO fill_buffer() calls ffurl_read()
                // through its read_packet callback at 0x3ebb44, so its LR has
                // page offset 0xb48 even with ASLR. After logging, restore every
                // value needed by the original ffurl_read() body and resume at
                // 0x3ea808. No ELF sections, relocations, or live .rodata are
                // changed.
                BytePatch(
                    0x637e04,
                    ByteArray(57),
                    hex("e0031faa0104805222010010e303132ae4031eaa6e4a1194880640f9f9031faae10315aae203132a77caf6174d5855524c2025642025700a00"),
                ),
            ),
        )

        val smb2 = get(SMB2_PATH, true)
        requireHash(smb2, STOCK_SMB2_SHA256, "libsmb2.so")

        // Preserve the exact MX Player SMB implementation under a distinct SONAME.
        val realSmb2 = get(REAL_SMB2_PATH, false)
        installRealSmb2(smb2, realSmb2)

        // All existing DT_NEEDED entries still request libsmb2.so, so replacing that
        // exact file with the proxy makes the downstream SMB request logger unavoidable.
        installProxy(smb2)
    }
}
