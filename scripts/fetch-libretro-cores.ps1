$ErrorActionPreference = "Stop"

$DestDir = Join-Path $PSScriptRoot "..\android\app\src\main\jniLibs\arm64-v8a"
New-Item -ItemType Directory -Force -Path $DestDir | Out-Null

$TmpDir = Join-Path $env:TEMP ("libretro-cores-" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Force -Path $TmpDir | Out-Null

try {
    $Cores = @(
        @{
            Url = "https://buildbot.libretro.com/nightly/android/latest/arm64-v8a/fceumm_libretro_android.so.zip"
            RawName = "fceumm_libretro_android.so"
            OutName = "libfceumm_libretro_android.so"
        },
        @{
            Url = "https://buildbot.libretro.com/nightly/android/latest/arm64-v8a/snes9x_libretro_android.so.zip"
            RawName = "snes9x_libretro_android.so"
            OutName = "libsnes9x_libretro_android.so"
        }
    )

    foreach ($core in $Cores) {
        $zipPath = Join-Path $TmpDir ($core.RawName + ".zip")
        Write-Host "Downloading $($core.Url) ..."
        Invoke-WebRequest -Uri $core.Url -OutFile $zipPath -UseBasicParsing
        Expand-Archive -Path $zipPath -DestinationPath $TmpDir -Force
        $extracted = Join-Path $TmpDir $core.RawName
        $dest = Join-Path $DestDir $core.OutName
        Move-Item -Path $extracted -Destination $dest -Force
        Write-Host "Installed $dest"
    }
} finally {
    Remove-Item -Path $TmpDir -Recurse -Force -ErrorAction SilentlyContinue
}
