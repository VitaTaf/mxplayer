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
$KnownGoodSha256 = 'cdbf03a7a9631ae3369253412fb83ff6e2f42ab79ed2cb7a6d9aeadedf78225c'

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
    '-Wl,-soname,libsmbx.so',
    '-Wl,--build-id=sha1',
    '-Wl,--unresolved-symbols=ignore-all',
    "-Wl,--version-script=$MapPath",
    '-Wl,--no-as-needed'
)

if ($LogEveryRead) {
    $CompilerArgs += '-DMXSMB_LOG_EVERY_READ=1'
}

$CompilerArgs += @(
    $Libsmb2Path,
    '-o',
    $OutputPath,
    $SourcePath
)

Write-Host "NDK:       $NdkPath"
Write-Host "Target:    $Target"
Write-Host "libsmb2:   $Libsmb2Path"
Write-Host "Output:    $OutputPath"
Write-Host "Every read: $($LogEveryRead.IsPresent)"

& $Clang @CompilerArgs
if ($LASTEXITCODE -ne 0) {
    throw "clang failed with exit code $LASTEXITCODE"
}

$Hash = (Get-FileHash -Algorithm SHA256 $OutputPath).Hash.ToLowerInvariant()
$Size = (Get-Item $OutputPath).Length

Write-Host ""
Write-Host "Built libsmbx.so"
Write-Host "Size:   $Size bytes"
Write-Host "SHA256: $Hash"
Write-Host ""

if (-not $LogEveryRead -and $Hash -eq $KnownGoodSha256) {
    Write-Host 'The rebuild is byte-identical to the bundled diagnostic shim.'
} elseif (-not $LogEveryRead) {
    Write-Warning "The rebuild is not byte-identical to the bundled shim ($KnownGoodSha256). This can be normal when using a different NDK/Clang/LLD version. Update the Kotlin resource hash only after verifying the rebuilt library."
}
