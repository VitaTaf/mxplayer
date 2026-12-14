# Patches

> Generated from `patches-list.json` — **v1.0.1-dev.3** (`dev`) · **3 patches** across **1 app** · back to [README](README.md)

---

## MX Player Pro (com.mxtech.videoplayer.pro)

**Supported versions:** `1.93.4`

| Patch | Details |
|---|---|
| **Bypass MX Player re-signing protection** | Disables the six verified native anti-repack sabotage branches in MX Player Pro 1.93.4 so a Morphe-signed build can start normally. |
| **Log SMB streaming diagnostics** | Interposes MX Player's ARM64 SMB reads from both libffmpeg.mx.so (playback) and libmxvp.so (browser/sidecar access) to log read sizes, offsets, completion latency, effective throughput, submission gaps, in-flight depth, and negotiated maximum read size without changing SMB read behavior. |
| **Strip HDR10+ dynamic metadata (HW+)** | Installs the tested ARM64 buildAnnexB interposer that removes only HDR10+ ST 2094-40 SEI messages before MediaCodec while preserving HDR10 static metadata and Dolby Vision RPU. |

---
