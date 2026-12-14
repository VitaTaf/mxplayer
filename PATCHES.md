# Patches

> Generated from `patches-list.json` — **v1.0.1-dev.6** (`dev`) · **4 patches** across **1 app** · back to [README](README.md)

---

## MX Player Pro (com.mxtech.videoplayer.pro)

**Supported versions:** `1.93.4`

| Patch | Details |
|---|---|
| **Bypass MX Player re-signing protection** | Disables the six verified native anti-repack sabotage branches in MX Player Pro 1.93.4 so a Morphe-signed build can start normally. |
| **Increase SMB read buffer to 1 MiB** | Raises MX Player's FFmpeg AVIO buffer for SMB URLs from the default 32 KiB to 1 MiB, reducing per-read latency overhead while leaving libsmb2's negotiated maximum-read limit intact. |
| **Log SMB streaming diagnostics** | Replaces MX Player's ARM64 libsmb2.so with a transparent diagnostic proxy and keeps the verified original as libsmb3.so, forcing every SMB consumer through the logger while preserving the original SMB implementation. |
| **Strip HDR10+ dynamic metadata (HW+)** | Installs the tested ARM64 buildAnnexB interposer that removes only HDR10+ ST 2094-40 SEI messages before MediaCodec while preserving HDR10 static metadata and Dolby Vision RPU. |

---
