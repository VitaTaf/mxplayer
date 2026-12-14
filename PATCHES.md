# Patches

> Generated from `patches-list.json` — **v1.0.1-dev.9** (`dev`) · **4 patches** across **1 app** · back to [README](README.md)

---

## MX Player Pro (com.mxtech.videoplayer.pro)

**Supported versions:** `1.93.4`

| Patch | Details |
|---|---|
| **Bypass MX Player re-signing protection** | Disables the six verified native anti-repack sabotage branches in MX Player Pro 1.93.4 so a Morphe-signed build can start normally. |
| **Increase SMB read buffer to 1 MiB** | Raises MX Player's outer IJKIO AVIO buffer from FFmpeg's default 32 KiB to 1 MiB before the shared-cache/read-through layer, allowing larger sequential SMB reads without overriding libsmb2's requested count or negotiated maximum. |
| **Log SMB streaming diagnostics** | Logs the size passed into MX Player's IJKIO read boundary and replaces ARM64 libsmb2.so with the transparent SMB diagnostic proxy, allowing the outer I/O request size to be correlated with the actual SMB request on the same thread. |
| **Strip HDR10+ dynamic metadata (HW+)** | Installs the tested ARM64 buildAnnexB interposer that removes only HDR10+ ST 2094-40 SEI messages before MediaCodec while preserving HDR10 static metadata and Dolby Vision RPU. |

---
