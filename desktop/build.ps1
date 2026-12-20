$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$root = Split-Path $PSScriptRoot
$env:DOTNET_CLI_HOME = "$root\.cli-home"
$env:NUGET_PACKAGES = "$root\.nuget\packages"
$env:TEMP = "$root\temp"
$env:TMP = $env:TEMP
$env:DOTNET_CLI_TELEMETRY_OPTOUT = '1'
$sdk = "$root\.dotnet\dotnet.exe"
& $sdk build src/FluxShell.Desktop -o artifacts/0.1.0-alpha.8.8/win-x64 -c Release -r win-x64 --self-contained false --disable-build-servers -p:NuGetAudit=true
if ($LASTEXITCODE) { exit $LASTEXITCODE }
& $sdk build tests -c Release --disable-build-servers -p:NuGetAudit=true
if ($LASTEXITCODE) { exit $LASTEXITCODE }
$log = Join-Path $env:TEMP 'fluxshell-checks.log'
$proc = Start-Process -FilePath $sdk -ArgumentList @('tests/bin/Release/net10.0/Checks.dll', $log) -WindowStyle Hidden -Wait -PassThru
Get-Content $log -Encoding UTF8
exit $proc.ExitCode
