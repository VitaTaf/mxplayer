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
  Replaces the ARM64 `libsmb2.so` with a transparent diagnostic proxy and stores MX Player's verified original implementation as `libsmb3.so`. Because every existing native consumer still requests `libsmb2.so`, all SMB reads are forced through the logger without relying on ELF symbol-interposition order. It measures read size, offset, latency, effective throughput, submission gaps, in-flight request depth, and negotiated maximum read size. This diagnostic patch is disabled by default.

## Compatibility

Tested with:

- MX Player Pro `1.93.4`
- Package: `com.mxtech.videoplayer.pro`
- ARM64 devices

## Usage

Add this repository as a remote patch source in Morphe Manager, then apply the desired patches to a compatible MX Player Pro APK.

