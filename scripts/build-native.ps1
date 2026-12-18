param(
    [string]$Sdk = "C:\Users\perec\AppData\Local\Android\Sdk",
    [switch]$Baseline,
    [switch]$Fast
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$cpp = Join-Path $root "app\src\main\cpp"
$jni = Join-Path $root "app\src\main\jniLibs\arm64-v8a"
$ndk = Join-Path $Sdk "ndk\26.1.10909125"
$cmake = Join-Path $Sdk "cmake\3.22.1\bin\cmake.exe"
$ninja = Join-Path $Sdk "cmake\3.22.1\bin\ninja.exe"
$toolchain = Join-Path $ndk "build\cmake\android.toolchain.cmake"
New-Item -ItemType Directory -Force -Path $jni | Out-Null
$doBase = $Baseline -or (-not $Fast)
$doFast = $Fast -or (-not $Baseline)

function Build-Variant([string]$name, [string]$flags, [string]$targetName) {
    $buildDir = Join-Path $root "build\native-$name-16k"
    $common = @(
        "-G", "Ninja",
        "-S", $cpp,
        "-B", $buildDir,
        "-DCMAKE_MAKE_PROGRAM=$ninja",
        "-DCMAKE_TOOLCHAIN_FILE=$toolchain",
        "-DANDROID_ABI=arm64-v8a",
        "-DANDROID_PLATFORM=android-29",
        "-DCMAKE_BUILD_TYPE=Release",
        "-DANDROID_STL=c++_static",
        "-DCMAKE_C_FLAGS=$flags",
        "-DCMAKE_CXX_FLAGS=$flags",
        "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384",
        "-DCMAKE_MODULE_LINKER_FLAGS=-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384",
        "-DCMAKE_EXE_LINKER_FLAGS=-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"
    )
    Write-Output "== configure $name =="
    & $cmake @common
    if ($LASTEXITCODE -ne 0) { throw "cmake configure failed for $name" }
    Write-Output "== build $name =="
    & $cmake --build $buildDir --target zephyrllm -j 6
    if ($LASTEXITCODE -ne 0) { throw "cmake build failed for $name" }
    $out = Join-Path $buildDir "libzephyrllm.so"
    Copy-Item $out (Join-Path $jni $targetName) -Force
    Write-Output "copied $targetName ($((Get-Item $out).Length) bytes)"
}

if ($doBase) {
    Build-Variant "base" "-march=armv8-a -O3" "libzephyrllm.so"
}
if ($doFast) {
    Build-Variant "i8mm" "-march=armv8.2-a+dotprod+i8mm+fp16 -O3" "libzephyrllm_i8mm.so"
}
# libc++ is linked statically into libzephyrllm, so no separate 4 KB-aligned
# libc++_shared.so is shipped (that would break 16 KB page devices).
Remove-Item (Join-Path $jni "libc++_shared.so") -Force -ErrorAction SilentlyContinue
