# MX Player Patches

A Morphe patch source for MX Player Pro.

Currently includes patches for **MX Player Pro 1.93.4** that strip HDR10+ dynamic metadata from the HW+ decoding path and provide optional SMB streaming diagnostics.

## Patches

- **Bypass re-signing protection**  
  Prevents MX Player Pro from breaking after Morphe re-signs the APK.

- **Strip HDR10+ dynamic metadata**  
  Removes HDR10+ ST 2094-40 metadata before it reaches the hardware decoder.

- **Increase SMB read buffer to 1 MiB**
  Raises the outer IJKIO/FFmpeg AVIO buffer from 32 KiB to 1 MiB before MX Player's shared-cache/read-through layer, so that layer can request larger sequential SMB reads. It preserves libsmb2's negotiated maximum-read limit and does not inflate the separate 4 KiB background-cache worker. Disabled by default.

- **Log SMB streaming diagnostics**
  Adds an `MXIO 32K` / `MXIO other` marker at MX Player's outer IJKIO read boundary and replaces ARM64 `libsmb2.so` with the transparent `MXSMB` diagnostic proxy. The two logs share logcat PID/TID information, so the outer I/O request class can be correlated with the exact downstream SMB request without using FFmpeg's variadic logging path. This patch is disabled by default and is intentionally mutually exclusive with the experimental 1 MiB buffer patch while tracing.

## Compatibility

Tested with:

- MX Player Pro `1.93.4`
- Package: `com.mxtech.videoplayer.pro`
- ARM64 devices

## Usage

Add this repository as a remote patch source in Morphe Manager, then apply the desired patches to a compatible MX Player Pro APK.

