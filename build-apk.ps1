[CmdletBinding()]
param(
    [string] $Sdk = $env:ANDROID_HOME,
    [string] $Jdk = $env:JAVA_HOME,
    [string] $BuildTools,
    [string] $BuildDir = (Join-Path $PSScriptRoot 'build')
)

$ErrorActionPreference = 'Stop'

function Invoke-BuildTool {
    param([string] $File, [string[]] $Arguments)
    & $File @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "$(Split-Path $File -Leaf) exited with code $LASTEXITCODE"
    }
}

if (-not $Sdk -or -not $Jdk) {
    throw 'Set ANDROID_HOME and JAVA_HOME or pass -Sdk and -Jdk.'
}
if (-not $BuildTools) {
    $BuildTools = Join-Path $Sdk 'build-tools/35.0.0'
}
$BuildTools = (Resolve-Path -LiteralPath $BuildTools).Path
$env:JAVA_HOME = (Resolve-Path -LiteralPath $Jdk).Path
$androidJar = (Resolve-Path -LiteralPath (Join-Path $Sdk 'platforms/android-36/android.jar')).Path
$source = Join-Path $PSScriptRoot 'app/src/main'
$null = New-Item -ItemType Directory -Force -Path $BuildDir
$BuildDir = (Resolve-Path -LiteralPath $BuildDir).Path

$scratch = Join-Path $BuildDir ("compile-" + [Guid]::NewGuid().ToString('N'))
$null = New-Item -ItemType Directory -Path $scratch
try {
    $generated = Join-Path $scratch 'generated'
    $classes = Join-Path $scratch 'classes'
    $dex = Join-Path $scratch 'dex'
    $null = New-Item -ItemType Directory -Path $generated,$classes,$dex -Force

    $manifest = Join-Path $scratch 'AndroidManifest.xml'
    [xml] $xml = Get-Content -LiteralPath (Join-Path $source 'AndroidManifest.xml') -Raw -Encoding UTF8
    $xml.DocumentElement.SetAttribute('package', 'ua.volyn.svitlo')
    $xml.Save($manifest)
    $resources = Join-Path $scratch 'resources.zip'
    $unsigned = Join-Path $scratch 'unsigned.apk'
    $aligned = Join-Path $scratch 'aligned.apk'
    $apk = Join-Path $BuildDir 'Volyn-Svitlo.apk'

    Invoke-BuildTool (Join-Path $BuildTools 'aapt2.exe') @('compile', '--dir', (Join-Path $source 'res'), '-o', $resources)
    Invoke-BuildTool (Join-Path $BuildTools 'aapt2.exe') @(
        'link', '-I', $androidJar, '--manifest', $manifest, '--java', $generated,
        '--min-sdk-version', '26', '--target-sdk-version', '36',
        '--version-code', '1', '--version-name', '1.0', '-o', $unsigned, $resources
    )
    $sources = Get-ChildItem -LiteralPath (Join-Path $source 'java'),$generated -Recurse -Filter '*.java' |
        ForEach-Object FullName
    Invoke-BuildTool (Join-Path $env:JAVA_HOME 'bin/javac.exe') (
        @('-encoding', 'UTF-8', '--release', '17', '-classpath', $androidJar, '-d', $classes) + $sources
    )
    # Pass one archive to d8.bat to stay below the Windows command length limit.
    $classesJar = Join-Path $scratch 'classes.jar'
    Invoke-BuildTool (Join-Path $env:JAVA_HOME 'bin/jar.exe') @(
        '--create', '--file', $classesJar, '-C', $classes, '.'
    )
    Invoke-BuildTool (Join-Path $BuildTools 'd8.bat') (
        @('--min-api', '26', '--lib', $androidJar, '--output', $dex, $classesJar)
    )
    Push-Location $dex
    try {
        $dexFiles = Get-ChildItem -Filter '*.dex' | ForEach-Object Name
        Invoke-BuildTool (Join-Path $BuildTools 'aapt.exe') (@('add', $unsigned) + $dexFiles)
    } finally {
        Pop-Location
    }

    Invoke-BuildTool (Join-Path $BuildTools 'zipalign.exe') @('-f', '-p', '4', $unsigned, $aligned)
    $key = Join-Path $BuildDir 'local-debug.keystore'
    if (-not (Test-Path -LiteralPath $key)) {
        Invoke-BuildTool (Join-Path $env:JAVA_HOME 'bin/keytool.exe') @(
            '-genkeypair', '-storetype', 'PKCS12', '-keystore', $key,
            '-storepass', 'android', '-alias', 'androiddebugkey', '-keyalg', 'RSA', '-keysize', '2048',
            '-validity', '10000', '-dname', 'CN=Volyn Svitlo Local Debug, O=Android, C=UA'
        )
    }
    Invoke-BuildTool (Join-Path $BuildTools 'apksigner.bat') @(
        'sign', '--ks', $key, '--ks-pass', 'pass:android', '--ks-key-alias', 'androiddebugkey', '--out', $apk, $aligned
    )
    Invoke-BuildTool (Join-Path $BuildTools 'apksigner.bat') @('verify', '--verbose', $apk)
    # The instrumentation compiler only needs the current class archive.
    Copy-Item -LiteralPath $classesJar -Destination (Join-Path $BuildDir 'classes.jar') -Force
    Write-Output $apk
} finally {
    # Only remove this invocation's new directory. The signing key lives in its parent.
    $folder = Get-Item -LiteralPath $scratch -Force -ErrorAction SilentlyContinue
    if ($folder -and $folder.Parent.FullName -eq $BuildDir -and $folder.FullName -eq $scratch -and
        $folder.Name -match '^compile-[0-9a-f]{32}$' -and -not $folder.LinkType) {
        Remove-Item -LiteralPath $folder.FullName -Recurse -Force
    }
}
