# MX Player Patches

A Morphe patch source for MX Player Pro.

Currently includes patches for **MX Player Pro 1.93.4** that strip HDR10+ dynamic metadata from the HW+ decoding path and provide optional SMB streaming diagnostics.

## Patches

- **Bypass re-signing protection**  
  Prevents MX Player Pro from breaking after Morphe re-signs the APK.

- **Strip HDR10+ dynamic metadata**  
  Removes HDR10+ ST 2094-40 metadata before it reaches the hardware decoder.

- **Log SMB streaming diagnostics** (instruments both FFmpeg playback SMB reads and MX Player SMB browser/sidecar reads)
  Adds a native `smb2_read_async()` interposer that measures MX Player's SMB read size, offset, latency, effective throughput, submission gaps, in-flight request depth, and negotiated maximum read size. It routes all three ARM64 consumers/loaders (`libhello.so`, `libffmpeg.mx.so`, and `libmxvp.so`) through the shim so Android cannot bind FFmpeg directly to the real `libsmb2.so`. This diagnostic patch is disabled by default.

## Compatibility

Tested with:

- MX Player Pro `1.93.4`
- Package: `com.mxtech.videoplayer.pro`
- ARM64 devices

## Usage

Add this repository as a remote patch source in Morphe Manager, then apply the desired patches to a compatible MX Player Pro APK.

