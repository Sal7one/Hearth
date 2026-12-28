# Build only the benchmark plugin. Prepare the matching static libraries first.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('Android','Windows','AndroidControl')][string]$Platform,
    [string]$Sdk = $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA/Android/Sdk" }),
    [string]$NdkVersion = '27.0.12077973',
    [string]$OutRoot = "$PSScriptRoot/../../../../build/hex-match/bridge"
)
$ErrorActionPreference = 'Stop'
$tools = "$Sdk/cmake/3.22.1/bin"
$ninja = "$tools/ninja.exe"
$options = @('-G', 'Ninja', "-DCMAKE_MAKE_PROGRAM=$ninja", '-DCMAKE_BUILD_TYPE=Release')

if ($Platform -eq 'Windows') {
    if (-not (Get-Command cl.exe -ErrorAction SilentlyContinue)) {
        $vswhere = "${env:ProgramFiles(x86)}/Microsoft Visual Studio/Installer/vswhere.exe"
        $vs = & $vswhere -latest -products '*' -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
        if (-not $vs) { throw 'The x64 MSVC build tools are required' }
        Import-Module "$vs/Common7/Tools/Microsoft.VisualStudio.DevShell.dll"
        Enter-VsDevShell -VsInstallPath $vs -SkipAutomaticLocation -DevCmdArguments '-arch=x64 -host_arch=x64'
    }
    $destination = "$OutRoot/windows"
    $binary = "$destination/hearth_match_parakeet.dll"
    $options += '-DCMAKE_TRY_COMPILE_CONFIGURATION=Release'
    $cmake = 'cmake.exe'
} else {
    $cmake = "$tools/cmake.exe"
    $ndk = "$Sdk/ndk/$NdkVersion"
    $control = $Platform -eq 'AndroidControl'
    $destination = if ($control) { "$OutRoot/android" } else { "$OutRoot/android-exact" }
    $binary = "$destination/libhearth_match_parakeet.so"
    $options += @("-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake",
        '-DANDROID_ABI=arm64-v8a', '-DANDROID_STL=c++_shared', '-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON')
    if ($control) {
        $options += @('-DANDROID_PLATFORM=android-28', '-DUNPATCHED_ANDROID=ON')
    } else {
        $options += @('-DANDROID_PLATFORM=android-31', '-DUNPATCHED_ANDROID=OFF')
    }
}

& $cmake -S $PSScriptRoot -B $destination @options
if ($LASTEXITCODE -ne 0) { throw 'CMake configure failed' }
& $cmake --build $destination
if ($LASTEXITCODE -ne 0) { throw 'Plugin build failed' }
if ($Platform -ne 'Windows') {
    & "$ndk/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip.exe" --strip-unneeded $binary
    if ($LASTEXITCODE -ne 0) { throw 'Could not strip Android library' }
}
Get-FileHash -LiteralPath $binary -Algorithm SHA256 | Format-List Path, Hash
