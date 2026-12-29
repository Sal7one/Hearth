# Run in x64 Developer PowerShell after preparing the Hex comparison archives.
# Uses the Windows transcribe.cpp revision, for functional checks only.
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path "$PSScriptRoot/../../../..").Path
$tcpp = "$root/build/hex-match/tcpp"
$pin = 'e5570b1e4584eacfb075d245366dc22a940e0f6e'
if ((git -C "$tcpp/src" rev-parse HEAD) -ne $pin) {
    throw 'Expected the Windows transcribe.cpp comparison checkout'
}
$flags = @('/nologo', '/std:c++17', '/utf-8', '/F4000000', '/EHsc', '/O2', '/MD',
           "/I$root/common-jni/src/main/cpp", "/I$tcpp/src/include",
           '/DTRANSCRIBE_STATIC', '/DDOTPROD=0', "/DTCPP_PIN=`"$pin`"")
$libs = @("$tcpp/win-cpu/src/transcribe.lib", "$tcpp/win-cpu/ggml/src/ggml.lib",
          "$tcpp/win-cpu/ggml/src/ggml-cpu.lib", "$tcpp/win-cpu/ggml/src/ggml-base.lib")
$out = "$root/build/alternatives/gigaam"
$null = New-Item -ItemType Directory -Force "$out/host"
Push-Location "$out/host"
try {
    cl.exe @flags /LD "$PSScriptRoot/backend.cpp" @libs advapi32.lib /Fe:gigacanary.dll
    if ($LASTEXITCODE) { throw 'Failed to build the adapter' }
    cl.exe @flags "$PSScriptRoot/smoke.cpp" /Fe:gigasmoke.exe
    if ($LASTEXITCODE) { throw 'Failed to build the smoke test' }
} finally {
    Pop-Location
}

function Test-GigaCanaryAdapter($Language, $Model) {
    Push-Location "$root/build/alternatives/corpus/pilot/$Language"
    try {
        $id = (Get-Content order.tsv -TotalCount 1).Split("`t")[0]
        & "$out/host/gigasmoke.exe" "$out/host/gigacanary.dll" "$out/models/$Model-Q8_0.gguf" $Language $id
        if ($LASTEXITCODE) { throw "Smoke test failed for $Language / $Model" }
    } finally {
        Pop-Location
    }
}
Test-GigaCanaryAdapter ru gigaam-v3-e2e-ctc
Test-GigaCanaryAdapter ru gigaam-v3-e2e-rnnt
Test-GigaCanaryAdapter es canary-180m-flash
Test-GigaCanaryAdapter en canary-180m-flash
