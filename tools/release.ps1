# Builds, tests and signs a release APK. Needs JAVA_HOME and ANDROID_HOME.
#
#   .\tools\release.ps1 -KeyStore C:\path\to\key.jks [-Alias name]
#
# The key store can be .jks, .keystore, .p12 or .pfx. apksigner asks for its password,
# which is not stored anywhere. To skip the question, set OPENBEAT_KEYSTORE_PASSWORD.
param(
    [Parameter(Mandatory = $true)][string]$KeyStore,
    [string]$Alias
)
$ErrorActionPreference = 'Stop'

if (-not (Test-Path -LiteralPath $KeyStore -PathType Leaf)) { throw "Key store not found: $KeyStore" }
$KeyStore = (Resolve-Path -LiteralPath $KeyStore).ProviderPath
foreach ($name in 'JAVA_HOME', 'ANDROID_HOME') {
    $value = [Environment]::GetEnvironmentVariable($name)
    if (-not $value -or -not (Test-Path -LiteralPath $value)) { throw "Set $name to an existing folder first." }
}
$tools = Get-ChildItem (Join-Path $env:ANDROID_HOME 'build-tools') -Directory |
    Where-Object { $_.Name -match '^\d+(\.\d+)+$' } | Sort-Object { [version]$_.Name } | Select-Object -Last 1
if (-not $tools) { throw 'No Android build tools found.' }
$apksigner = Join-Path $tools.FullName 'apksigner.bat'

$root = Split-Path $PSScriptRoot
Push-Location $root
try {
    & .\gradlew.bat testDebugUnitTest lintDebug assembleRelease --parallel --console=plain -q
    if ($LASTEXITCODE) { throw 'The build or a check failed.' }

    $built = Join-Path $root 'app\build\outputs\apk\release'
    $info = (Get-Content (Join-Path $built 'output-metadata.json') -Raw | ConvertFrom-Json).elements[0]
    $folder = Join-Path $root 'build\release'
    New-Item -ItemType Directory -Force $folder | Out-Null
    $apk = Join-Path $folder "OpenBeat-$($info.versionName).apk"
    if (Test-Path -LiteralPath $apk) { Remove-Item -LiteralPath $apk }

    $options = @('sign', '--ks', $KeyStore, '--v4-signing-enabled', 'false', '--out', $apk)
    if ($Alias) { $options += '--ks-key-alias', $Alias }
    if ($env:OPENBEAT_KEYSTORE_PASSWORD) { $options += '--ks-pass', 'env:OPENBEAT_KEYSTORE_PASSWORD' }
    & $apksigner @options (Join-Path $built $info.outputFile)
    if ($LASTEXITCODE) { throw 'Signing failed. If the key store holds several keys, choose one with -Alias.' }

    & $apksigner verify --print-certs $apk
    if ($LASTEXITCODE) { throw 'The signed APK did not pass verification.' }

    ''
    "Done:    $apk"
    "SHA-256: $((Get-FileHash -LiteralPath $apk).Hash.ToLower())"
} finally {
    Pop-Location
}
