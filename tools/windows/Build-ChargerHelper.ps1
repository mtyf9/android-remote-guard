#requires -Version 7.3
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$component = (Resolve-Path (Join-Path $PSScriptRoot '../../AndroidGuardChargerBoot')).Path
$ndk = $env:ANDROID_NDK_HOME
if (!$ndk -and $env:ANDROID_HOME) {
    $ndk = Join-Path $env:ANDROID_HOME 'ndk/27.2.12479018'
}
if (!$ndk) { throw 'Set ANDROID_NDK_HOME to the Android NDK directory.' }
$compiler = Join-Path $ndk 'toolchains/llvm/prebuilt/windows-x86_64/bin/aarch64-linux-android28-clang.cmd'
if (!(Test-Path -LiteralPath $compiler)) { throw "Missing NDK compiler: $compiler" }
$build = Join-Path $component 'build'
New-Item -ItemType Directory -Force $build | Out-Null
$output = Join-Path $build 'sagit-charge-start'
& $compiler -Os -Wall -Wextra -Werror -static '-Wl,--gc-sections' -s -o $output (Join-Path $component 'sagit-charge-start.c')
Get-Item -LiteralPath $output
