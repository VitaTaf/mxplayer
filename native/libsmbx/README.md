# libsmbx SMB diagnostic shim

`libsmbx.so` is a small ARM64 interposer used by the **Log SMB streaming diagnostics** Morphe patch.

The patch changes the direct SMB dependency in `libhello.so` (the top-level native loader), `libffmpeg.mx.so` (the actual `smb://` movie playback path), and `libmxvp.so` (SMB browser/sidecar access) from `libsmb2.so` -> `libsmbx.so`. Patching `libhello.so` is required to keep the real `libsmb2.so` from being loaded earlier as a root-level sibling and winning symbol resolution before the interposer. The shim itself has a `DT_NEEDED` dependency on the original `libsmb2.so`, so all SMB symbols that the shim does not override continue to resolve from MX Player's bundled library. Only `smb2_read_async()` is interposed.

## What it logs

The Android log tag is `MXSMB`.

The shim records:

- requested bytes for sampled `smb2_read_async()` calls;
- callback status / completed bytes;
- the read offset reported in `smb2_read_cb_data`;
- request latency and per-request effective throughput;
- time from the previous completion to the next submission (`submit_gap`);
- current and maximum number of SMB reads in flight;
- `smb2_get_max_read_size()` after the SMB connection has been negotiated;
- a roughly one-second aggregate summary with average request size, average latency, throughput, and maximum submission gap.

To limit observer overhead, the bundled build logs the first 16 reads and then every 32nd read, plus one aggregate summary per second. Errors are always logged.

Capture only these messages with:

```powershell
adb logcat -s "MXSMB:I" "*:S"
```

For a complete capture including warnings/errors:

```powershell
adb logcat -v threadtime | Select-String 'MXSMB'
```

## Rebuilding

The shim deliberately does not redistribute MX Player's `libsmb2.so`. To reproduce the build, extract the ARM64 `libsmb2.so` from the supported MX Player Pro 1.93.4 APK and pass it to `build.ps1`:

```powershell
.\build.ps1 -Libsmb2Path C:\path\to\libsmb2.so
```

The original library is used only at link time so the shim records a `DT_NEEDED` dependency on `libsmb2.so`.

To log every read rather than sampling them:

```powershell
.\build.ps1 -Libsmb2Path C:\path\to\libsmb2.so -LogEveryRead
```

Logging every request can perturb the workload and is not recommended for throughput measurements unless the sampled build does not expose enough detail.
