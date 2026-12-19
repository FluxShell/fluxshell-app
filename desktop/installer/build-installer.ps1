param(
    [string]$InnoSetupDir = "",
    [switch]$SkipPublish,
    [switch]$SkipAppHashCheck
)

$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$sourceRoot = Split-Path $here -Parent
$desktopRoot = Split-Path $sourceRoot -Parent
$version = '0.1.0-alpha.8.3'
$setupName = "FluxShell-$version-Setup-x64"
$payloadDir = Join-Path $here 'build\payload'
$artifactDir = Join-Path $sourceRoot "artifacts\$version"
$setupPath = Join-Path $artifactDir "$setupName.exe"
$issPath = Join-Path $here 'FluxShell.Setup.iss'

if (-not $InnoSetupDir) {
    $InnoSetupDir = Join-Path $desktopRoot 'tools\inno-setup-7.1.1'
}
$iscc = Join-Path $InnoSetupDir 'ISCC.exe'
$dotnet = Join-Path $desktopRoot '.dotnet\dotnet.exe'

if (-not (Test-Path $dotnet)) { throw "Windows .NET SDK not found: $dotnet" }
if (-not (Test-Path $iscc)) { throw "Inno Setup 7 compiler not found: $iscc" }

# Keep compiler scratch/cache paths on D: as the rest of the project does.
$env:DOTNET_CLI_HOME = Join-Path $desktopRoot '.cli-home'
$env:NUGET_PACKAGES = Join-Path $desktopRoot '.nuget\packages'
$env:DOTNET_CLI_TELEMETRY_OPTOUT = '1'
$scratch = Join-Path $desktopRoot 'temp'
New-Item -ItemType Directory -Path $scratch -Force | Out-Null
$env:TEMP = $scratch
$env:TMP = $scratch

if (-not $SkipPublish) {
    Write-Host "[1/3] Publishing self-contained win-x64 payload (bundled .NET 10 runtime)..."
    if (Test-Path $payloadDir) { Remove-Item $payloadDir -Recurse -Force }
    New-Item -ItemType Directory -Path $payloadDir -Force | Out-Null
    Push-Location $sourceRoot
    try {
        & $dotnet publish 'src/FluxShell.Desktop/FluxShell.Desktop.csproj' `
            -c Release -r win-x64 --self-contained true -o $payloadDir `
            --disable-build-servers -p:NuGetAudit=true
        if ($LASTEXITCODE -ne 0) { throw "dotnet publish failed with exit code $LASTEXITCODE" }
    } finally {
        Pop-Location
    }
}

$runtimeConfig = Join-Path $payloadDir 'FluxShell.Desktop.runtimeconfig.json'
if (-not (Test-Path $runtimeConfig)) { throw "Payload is missing: $payloadDir" }
if (-not (Select-String -Path $runtimeConfig -Pattern 'includedFrameworks' -Quiet)) {
    throw 'Payload is not self-contained (includedFrameworks not found in runtimeconfig.json)'
}

if (-not $SkipAppHashCheck) {
    Write-Host '[2/3] Sanity-checking the published application binaries...'
    foreach ($name in @('FluxShell.Desktop.dll', 'FluxShell.Desktop.exe')) {
        $b = Join-Path $payloadDir $name
        if (-not (Test-Path $b)) { throw "Published file not found: $b" }
        if ((Get-Item $b).Length -lt 1024) { throw "Published file looks truncated: $b" }
    }
}

# Preserve an already built installer of the same version before overwriting it.
if (Test-Path $setupPath) {
    $backupDir = Join-Path $here ("backups\before-rebuild-" + (Get-Date -Format 'yyyyMMdd-HHmmss'))
    New-Item -ItemType Directory -Path $backupDir -Force | Out-Null
    Copy-Item $setupPath (Join-Path $backupDir "$setupName.exe")
    Write-Host "      Previous setup backed up to $backupDir"
}

Write-Host '[3/3] Compiling Inno Setup installer...'
New-Item -ItemType Directory -Path $artifactDir -Force | Out-Null
Push-Location $here
try {
    & $iscc $issPath
    if ($LASTEXITCODE -ne 0) { throw "ISCC failed with exit code $LASTEXITCODE" }
} finally {
    Pop-Location
}

if (-not (Test-Path $setupPath)) { throw "Setup was not produced: $setupPath" }
$hash = (Get-FileHash $setupPath -Algorithm SHA256).Hash
$size = (Get-Item $setupPath).Length
Write-Host ("DONE: {0} ({1:N0} bytes, SHA-256 {2})" -f $setupPath, $size, $hash)
