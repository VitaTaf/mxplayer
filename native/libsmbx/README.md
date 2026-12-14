# libsmb2 SMB diagnostic proxy

The bundled `libsmbx.so` build artifact is installed into MX Player as `libsmb2.so` by the **Log SMB streaming diagnostics** Morphe patch.

The patch preserves MX Player's verified original `libsmb2.so` as `libsmb3.so` and changes that copy's SONAME to `libsmb3.so`. The diagnostic proxy has SONAME `libsmb2.so`, depends on `libsmb3.so`, and exports `smb2_read_async()` for instrumentation. All other SMB symbols resolve from the original `libsmb3.so` dependency.

This design deliberately avoids ELF interposition-order assumptions: MX Player's existing native libraries continue to request `libsmb2.so`, so they must load the diagnostic proxy first.

## What it logs

The Android log tag is `MXSMB`.

The proxy records:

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

Extract the ARM64 `libsmb2.so` from the supported MX Player Pro 1.93.4 APK and pass it to `build.ps1`:

```powershell
.\build.ps1 -Libsmb2Path C:\path\to\libsmb2.so
```

The script copies the stock library to `build\libsmb3.so`, changes its single SONAME string to `libsmb3.so`, and links the diagnostic proxy against that renamed copy. The output remains named `libsmbx.so` in the repository, but its ELF SONAME is `libsmb2.so` because Morphe installs it over the application's original `libsmb2.so` path.

To log every read rather than sampling them:

```powershell
.\build.ps1 -Libsmb2Path C:\path\to\libsmb2.so -LogEveryRead
```

Logging every request can perturb the workload and is not recommended for throughput measurements unless the sampled build does not expose enough detail.
