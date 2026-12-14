param(
    [string]$NdkPath,
    [Parameter(Mandatory = $true)]
    [string]$Libsmb2Path,
    [int]$ApiLevel = 21,
    [switch]$LogEveryRead
)

$ErrorActionPreference = 'Stop'

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$SourcePath = Join-Path $ScriptDir 'libsmbx.c'
$MapPath = Join-Path $ScriptDir 'smbx.map'
$BuildDir = Join-Path $ScriptDir 'build'
$OutputPath = Join-Path $BuildDir 'libsmbx.so'
$KnownGoodSha256 = 'ceadaba43e08e24426eda4b82e24ea54e40395c02881152ec4ff574a65f1aeb1'
$KnownRealSha256 = '6e4c89edb7e5ea7d65ea01cd2ddac34a14dff84da2af8a206514d4b8c0745d7d'

function Find-NdkPath {
    param([string]$ExplicitPath)

    if ($ExplicitPath) {
        return (Resolve-Path $ExplicitPath).Path
    }

    foreach ($candidate in @($env:ANDROID_NDK_HOME, $env:ANDROID_NDK_ROOT)) {
        if ($candidate -and (Test-Path $candidate)) {
            return (Resolve-Path $candidate).Path
        }
    }

    $sdkRoots = @(
        $env:ANDROID_HOME,
        $env:ANDROID_SDK_ROOT,
        'C:\Android\Sdk',
        (Join-Path $env:LOCALAPPDATA 'Android\Sdk')
    ) | Where-Object { $_ -and (Test-Path $_) } | Select-Object -Unique

    foreach ($sdkRoot in $sdkRoots) {
        $ndkRoot = Join-Path $sdkRoot 'ndk'
        if (Test-Path $ndkRoot) {
            $installed = Get-ChildItem -Path $ndkRoot -Directory | Sort-Object Name -Descending
            foreach ($dir in $installed) {
                $clang = Join-Path $dir.FullName 'toolchains\llvm\prebuilt\windows-x86_64\bin\clang.exe'
                if (Test-Path $clang) {
                    return $dir.FullName
                }
            }
        }
    }

    throw @'
Android NDK not found.

Install an NDK with sdkmanager, or rerun this script with -NdkPath.
'@
}

$NdkPath = Find-NdkPath $NdkPath
$Libsmb2Path = (Resolve-Path $Libsmb2Path).Path
$Clang = Join-Path $NdkPath 'toolchains\llvm\prebuilt\windows-x86_64\bin\clang.exe'

if (-not (Test-Path $Clang)) {
    throw "Android NDK clang was not found at: $Clang"
}

New-Item -ItemType Directory -Force -Path $BuildDir | Out-Null

# Keep MX Player's original SMB implementation under a distinct same-length
# SONAME. The supported APK contains exactly one "libsmb2.so" SONAME string at
# file offset 0x2644, so this does not alter the ELF layout.
$RealSmb2Path = Join-Path $BuildDir 'libsmb3.so'
$RealBytes = [System.IO.File]::ReadAllBytes($Libsmb2Path)
$SonameOffset = 0x2644
$ExpectedSoname = [System.Text.Encoding]::ASCII.GetBytes('libsmb2.so')
$ReplacementSoname = [System.Text.Encoding]::ASCII.GetBytes('libsmb3.so')

for ($i = 0; $i -lt $ExpectedSoname.Length; $i++) {
    if ($RealBytes[$SonameOffset + $i] -ne $ExpectedSoname[$i]) {
        throw "Stock libsmb2.so SONAME bytes do not match at offset 0x$($SonameOffset.ToString('x'))."
    }
    $RealBytes[$SonameOffset + $i] = $ReplacementSoname[$i]
}
[System.IO.File]::WriteAllBytes($RealSmb2Path, $RealBytes)

$RealHash = (Get-FileHash -Algorithm SHA256 $RealSmb2Path).Hash.ToLowerInvariant()
if ($RealHash -ne $KnownRealSha256) {
    throw "Renamed libsmb3.so hash mismatch. Expected $KnownRealSha256, found $RealHash."
}

$Target = "aarch64-linux-android$ApiLevel"
$CompilerArgs = @(
    "--target=$Target",
    '-fuse-ld=lld',
    '-fPIC',
    '-O2',
    '-mno-outline-atomics',
    '-fvisibility=hidden',
    '-ffreestanding',
    '-fno-stack-protector',
    '-fno-builtin',
    '-shared',
    '-nostdlib',
    '-Wl,-soname,libsmb2.so',
    '-Wl,--build-id=sha1',
    '-Wl,--unresolved-symbols=ignore-all',
    "-Wl,--version-script=$MapPath",
    '-Wl,--no-as-needed'
)

if ($LogEveryRead) {
    $CompilerArgs += '-DMXSMB_LOG_EVERY_READ=1'
}

$CompilerArgs += @(
    $RealSmb2Path,
    '-o',
    $OutputPath,
    $SourcePath
)

Write-Host "NDK:       $NdkPath"
Write-Host "Target:    $Target"
Write-Host "stock SMB:  $Libsmb2Path"
Write-Host "real SMB:   $RealSmb2Path"
Write-Host "Output:    $OutputPath"
Write-Host "Every read: $($LogEveryRead.IsPresent)"

& $Clang @CompilerArgs
if ($LASTEXITCODE -ne 0) {
    throw "clang failed with exit code $LASTEXITCODE"
}

$Hash = (Get-FileHash -Algorithm SHA256 $OutputPath).Hash.ToLowerInvariant()
$Size = (Get-Item $OutputPath).Length

Write-Host ""
Write-Host "Built diagnostic SMB proxy (repository artifact: libsmbx.so; SONAME: libsmb2.so)"
Write-Host "Size:   $Size bytes"
Write-Host "SHA256: $Hash"
Write-Host ""

if (-not $LogEveryRead -and $Hash -eq $KnownGoodSha256) {
    Write-Host 'The rebuild is byte-identical to the bundled diagnostic shim.'
} elseif (-not $LogEveryRead) {
    Write-Warning "The rebuild is not byte-identical to the bundled shim ($KnownGoodSha256). This can be normal when using a different NDK/Clang/LLD version. Update the Kotlin resource hash only after verifying the rebuilt library."
}
