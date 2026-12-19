param(
    [string]$SetupPath = "",
    [string]$UpgradeSetupPath = "",
    [switch]$KeepInstalled,
    [switch]$KeepTestState
)

$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$sourceRoot = Split-Path $here -Parent
$desktopRoot = Split-Path $sourceRoot -Parent
$version = '0.1.0-alpha.7.2'
$upgradeVersion = '0.1.0-alpha.8-test'
$appName = 'FluxShell Desktop'
$exeName = 'FluxShell.Desktop.exe'
$appId = '{4A61CAE0-C215-4D59-9DE5-7E9C45437E28}'

if (-not $SetupPath) {
    $SetupPath = Join-Path $sourceRoot "artifacts\$version\FluxShell-$version-Setup-x64.exe"
}

$qaDir = Join-Path $here 'qa\final-qa'
New-Item -ItemType Directory -Path $qaDir -Force | Out-Null
$transcript = Join-Path $qaDir 'verify-transcript.log'
Start-Transcript -Path $transcript -Force | Out-Null

$script:passed = 0
$script:failed = 0
function Check([bool]$Condition, [string]$Name) {
    if ($Condition) {
        $script:passed++
        Write-Host ("PASS: " + $Name)
    } else {
        $script:failed++
        Write-Host ("FAIL: " + $Name)
    }
}
function Section([string]$Name) {
    Write-Host ""
    Write-Host ("=== " + $Name + " ===")
}
function Get-Sha256([string]$Path) {
    if (Test-Path -LiteralPath $Path) { return (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash }
    return $null
}
function Get-TreeHashes([string]$Root) {
    $map = @{}
    if (Test-Path -LiteralPath $Root) {
        $prefix = $Root.TrimEnd('\').Length + 1
        Get-ChildItem -LiteralPath $Root -Recurse -File | ForEach-Object {
            $map[$_.FullName.Substring($prefix)] = (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash
        }
    }
    return $map
}
function Test-TreeUnchanged([hashtable]$Before, [string]$Root, [string]$Label) {
    $after = Get-TreeHashes $Root
    $sameCount = ($Before.Count -eq $after.Count)
    $mismatch = @()
    foreach ($rel in $Before.Keys) {
        if (-not $after.ContainsKey($rel) -or $after[$rel] -ne $Before[$rel]) { $mismatch += $rel }
    }
    Check ($sameCount -and $mismatch.Count -eq 0) ("$Label (files=$($Before.Count), mismatches=$($mismatch.Count))")
}

$programFiles = [Environment]::GetFolderPath('ProgramFiles')
$appDir = Join-Path $programFiles $appName
$exePath = Join-Path $appDir $exeName
$uninstallKey = "HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\${appId}_is1"
$uninstallKeyWow = "HKLM:\Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\${appId}_is1"
$uninstallKeyHkcu = "HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\${appId}_is1"
$appPathsKey = "HKLM:\Software\Microsoft\Windows\CurrentVersion\App Paths\$exeName"
$markerKey = 'HKLM:\Software\FluxShell'
$desktopLnk = Join-Path ([Environment]::GetFolderPath('Desktop')) "$appName.lnk"
$startMenuDir = Join-Path ([Environment]::GetFolderPath('Programs')) $appName
$startMenuLnk = Join-Path $startMenuDir "$appName.lnk"
$installDriveRoot = [System.IO.Path]::GetPathRoot($appDir)
$stateBase = Join-Path $installDriveRoot 'FluxShell-Desktop'
$stateRoot = Join-Path $stateBase 'user-data'
$sid = [System.Security.Principal.WindowsIdentity]::GetCurrent().User.Value
$userState = Join-Path $stateRoot $sid
$userDesktopJson = Join-Path $userState 'desktop.json'
$userIdentity = Join-Path $userState 'sync\identity.dat'
$legacyState = Join-Path ([System.IO.Path]::GetPathRoot($SetupPath)) 'FluxShell-Desktop\user-data'
$legacyUserState = Join-Path $legacyState $sid
$payloadDir = Join-Path $here 'build\payload'

Write-Host "FluxShell installer verification"
Write-Host "Setup:        $SetupPath"
Write-Host "App dir:      $appDir"
Write-Host "State dir:    $stateRoot\$sid"
Write-Host "Legacy state: $legacyState"
Write-Host "User SID:     $sid"

function Stop-App {
    Get-Process -Name 'FluxShell.Desktop' -ErrorAction SilentlyContinue | ForEach-Object {
        try { if ($_.MainWindowHandle -ne 0) { [void]$_.CloseMainWindow() } } catch { }
        Start-Sleep -Milliseconds 300
        try { if (-not $_.HasExited) { $_.Kill() } } catch { }
    }
    Start-Sleep -Milliseconds 500
}

function Invoke-Setup([string]$Path, [string]$Language, [string]$LogName) {
    $log = Join-Path $qaDir $LogName
    if (Test-Path -LiteralPath $log) { Remove-Item -LiteralPath $log -Force }
    $arguments = @('/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART', "/LANG=$Language", "/LOG=$log")
    $p = Start-Process -FilePath $Path -ArgumentList $arguments -Wait -PassThru
    return $p.ExitCode
}

function Invoke-SilentUninstall([string]$LogName) {
    $unins = Join-Path $appDir 'unins000.exe'
    if (-not (Test-Path -LiteralPath $unins)) { return -1 }
    $log = Join-Path $qaDir $LogName
    if (Test-Path -LiteralPath $log) { Remove-Item -LiteralPath $log -Force }
    $p = Start-Process -FilePath $unins -ArgumentList @('/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART', "/LOG=$log") -Wait -PassThru
    $deadline = (Get-Date).AddSeconds(90)
    while ((Get-Date) -lt $deadline) {
        $exeGone = -not (Test-Path -LiteralPath $exePath)
        $keyGone = -not (Test-Path -LiteralPath $uninstallKey)
        $procGone = -not (Get-Process -Name 'FluxShell.Desktop' -ErrorAction SilentlyContinue)
        if ($exeGone -and $keyGone -and $procGone) { break }
        Start-Sleep -Milliseconds 400
    }
    Start-Sleep -Milliseconds 1500
    return $p.ExitCode
}

function Start-AppAndWait([int]$TimeoutSec = 25) {
    $savedPath = $env:PATH
    $savedDotnet = $env:DOTNET_ROOT
    $savedDotnetX64 = $env:DOTNET_ROOT_X64
    $savedDotnetX86 = $env:DOTNET_ROOT_X86
    $savedLookup = $env:DOTNET_MULTILEVEL_LOOKUP
    try {
        $env:DOTNET_ROOT = $null
        $env:DOTNET_ROOT_X64 = $null
        $env:DOTNET_ROOT_X86 = $null
        $env:DOTNET_MULTILEVEL_LOOKUP = '0'
        $env:PATH = "$env:SystemRoot\System32;$env:SystemRoot"
        $p = Start-Process -FilePath $exePath -WorkingDirectory $appDir -PassThru
    } finally {
        $env:PATH = $savedPath
        $env:DOTNET_ROOT = $savedDotnet
        $env:DOTNET_ROOT_X64 = $savedDotnetX64
        $env:DOTNET_ROOT_X86 = $savedDotnetX86
        $env:DOTNET_MULTILEVEL_LOOKUP = $savedLookup
    }
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    while ((Get-Date) -lt $deadline) {
        try { $p.Refresh() } catch { break }
        if ($p.HasExited) { break }
        if ($p.MainWindowHandle -ne 0 -and $p.MainWindowTitle) { break }
        Start-Sleep -Milliseconds 300
    }
    return $p
}

function Close-AppGracefully($Process) {
    try { $Process.Refresh() } catch { }
    if ($Process.HasExited) { return $Process.ExitCode }
    [void]$Process.CloseMainWindow()
    if (-not $Process.WaitForExit(10000)) {
        try { $Process.Kill() } catch { }
        return -999
    }
    return $Process.ExitCode
}

function Test-AppLaunch([string]$Label) {
    $p = Start-AppAndWait 25
    $running = $false
    try { $p.Refresh(); $running = -not $p.HasExited } catch { }
    Check $running "$Label`: installed app starts without external .NET"
    if (-not $running) { return }
    Check ($p.MainWindowHandle -ne 0) "$Label`: main window is created"
    Check ($p.MainWindowTitle -eq 'FluxShell Desktop') "$Label`: main window title is FluxShell Desktop (got '$($p.MainWindowTitle)')"
    Check ($p.Responding) "$Label`: UI thread responds"
    $mods = @($p.Modules | Where-Object { $_.ModuleName -match '^(coreclr|hostfxr|hostpolicy|PresentationFramework|wpfgfx_cor3)\.dll$' } | ForEach-Object { $_.FileName })
    $fromApp = @($mods | Where-Object { $_.StartsWith($appDir, [System.StringComparison]::OrdinalIgnoreCase) })
    Check ($mods.Count -ge 5 -and $fromApp.Count -eq $mods.Count) "$Label`: bundled .NET runtime modules loaded from app dir ($($fromApp.Count)/$($mods.Count))"
    $exitCode = Close-AppGracefully $p
    Check ($exitCode -eq 0) "$Label`: app closes cleanly (exit code $exitCode)"
}

function Get-LnkInfo([string]$Path) {
    $ws = New-Object -ComObject WScript.Shell
    $s = $ws.CreateShortcut($Path)
    return [pscustomobject]@{
        TargetPath       = $s.TargetPath
        WorkingDirectory = $s.WorkingDirectory
        IconLocation     = $s.IconLocation
        Description      = $s.Description
    }
}

function Test-Shortcut([string]$Path, [string]$Label, [string]$ExpectedDescriptionKind) {
    Check (Test-Path -LiteralPath $Path) "$Label exists ($Path)"
    if (-not (Test-Path -LiteralPath $Path)) { return $null }
    $info = Get-LnkInfo $Path
    Check ($info.TargetPath -ieq $exePath) "$Label points to installed exe"
    Check ($info.WorkingDirectory -ieq $appDir) "$Label working directory is app dir"
    Check ($info.IconLocation -ieq "$exePath,0") "$Label uses FluxShell exe icon"
    if ($ExpectedDescriptionKind -eq 'english') {
        Check ($info.Description -match 'terminal workspace') "$Label has English description"
    } elseif ($ExpectedDescriptionKind -eq 'russian') {
        Check (($info.Description -match '[^\x00-\x7F]') -and ($info.Description -notmatch 'terminal workspace')) "$Label has Russian (non-ASCII) localized description"
    }
    return $info
}

function Test-UninstallRegistration([string]$ExpectedVersion, [string]$ExpectedLanguage) {
    Check (Test-Path -LiteralPath $uninstallKey) "Uninstall registry key exists in HKLM 64-bit view"
    if (Test-Path -LiteralPath $uninstallKey) {
        $k = Get-ItemProperty -LiteralPath $uninstallKey
        Check ($k.DisplayName -eq $appName) "Installed apps DisplayName = $appName (got '$($k.DisplayName)')"
        Check ($k.DisplayVersion -eq $ExpectedVersion) "Installed apps DisplayVersion = $ExpectedVersion (got '$($k.DisplayVersion)')"
        Check ($k.Publisher -eq 'FluxShell') "Installed apps Publisher = FluxShell (got '$($k.Publisher)')"
        Check ($k.DisplayIcon -ieq $exePath) "Installed apps DisplayIcon = app exe (got '$($k.DisplayIcon)')"
        Check ($k.UninstallString -match 'unins000\.exe') "UninstallString points to unins000.exe (got '$($k.UninstallString)')"
        Check ($k.QuietUninstallString -match 'unins000\.exe') "QuietUninstallString is present"
        Check ($k.InstallLocation.TrimEnd('\') -ieq $appDir) "InstallLocation = $appDir (got '$($k.InstallLocation)')"
        Check (($k.NoModify -eq 1) -and ($k.NoRepair -eq 1)) "NoModify/NoRepair flags are set"
        Check ($k.EstimatedSize -gt 100000) "EstimatedSize is populated ($($k.EstimatedSize) KB)"
        Check ($k.'Inno Setup: Language' -eq $ExpectedLanguage) "Installer language recorded as $ExpectedLanguage (got '$($k.'Inno Setup: Language')')"
    }
    Check (-not (Test-Path -LiteralPath $uninstallKeyWow)) "No duplicate uninstall entry in WOW6432Node"
    Check (-not (Test-Path -LiteralPath $uninstallKeyHkcu)) "No duplicate uninstall entry in HKCU"
    Check (Test-Path -LiteralPath $appPathsKey) "App Paths registration exists"
    if (Test-Path -LiteralPath $appPathsKey) {
        $ap = Get-ItemProperty -LiteralPath $appPathsKey
        Check ($ap.'(default)' -ieq $exePath) "App Paths default = app exe"
        Check ($ap.Path -ieq $appDir) "App Paths Path = app dir"
    }
    Check (Test-Path -LiteralPath $markerKey) "Installer marker key HKLM\Software\FluxShell exists"
    if (Test-Path -LiteralPath $markerKey) {
        $m = Get-ItemProperty -LiteralPath $markerKey
        Check ($m.InstallDir -ieq $appDir) "Marker InstallDir is correct"
        Check ($m.Version -eq $ExpectedVersion) "Marker Version is $ExpectedVersion (got '$($m.Version)')"
    }
}

function Test-PayloadFiles([string]$Label) {
    $payloadFiles = @(Get-ChildItem -LiteralPath $payloadDir -Recurse -File)
    $installedFiles = @(Get-ChildItem -LiteralPath $appDir -Recurse -File -ErrorAction SilentlyContinue)
    Check ($installedFiles.Count -eq ($payloadFiles.Count + 2)) "$Label`: installed file count = payload + uninstaller ($($installedFiles.Count) vs $($payloadFiles.Count + 2))"
    $mismatches = 0
    $prefixLen = $payloadDir.TrimEnd('\').Length + 1
    foreach ($f in $payloadFiles) {
        $rel = $f.FullName.Substring($prefixLen)
        $dest = Join-Path $appDir $rel
        if (-not (Test-Path -LiteralPath $dest)) { $mismatches++; continue }
        if ((Get-FileHash -LiteralPath $dest -Algorithm SHA256).Hash -ne (Get-FileHash -LiteralPath $f.FullName -Algorithm SHA256).Hash) { $mismatches++ }
    }
    Check ($mismatches -eq 0) "$Label`: all $($payloadFiles.Count) installed files are byte-identical to the published payload (mismatches=$mismatches)"
    $rc = Get-Content -LiteralPath (Join-Path $appDir 'FluxShell.Desktop.runtimeconfig.json') -Raw
    Check ($rc -match 'includedFrameworks' -and $rc -match 'Microsoft\.WindowsDesktop\.App') "$Label`: runtimeconfig declares bundled .NET frameworks (self-contained)"
    foreach ($dll in @('hostfxr.dll', 'hostpolicy.dll', 'coreclr.dll', 'PresentationFramework.dll', 'wpfgfx_cor3.dll', 'D3DCompiler_47_cor3.dll')) {
        Check (Test-Path -LiteralPath (Join-Path $appDir $dll)) "$Label`: bundled runtime file present: $dll"
    }
}

function Set-StateMarker([string]$ProjectValue) {
    $state = Get-Content -LiteralPath $userDesktopJson -Raw -Encoding UTF8 | ConvertFrom-Json
    $state.FontSize = 22
    $state.AiProject = $ProjectValue
    $state.DeviceName = 'QA-KEEP-STATE'
    $state.Russian = $true
    $json = $state | ConvertTo-Json -Depth 12
    [System.IO.File]::WriteAllText($userDesktopJson, $json, (New-Object System.Text.UTF8Encoding($false)))
}
function Test-StateMarker([string]$ExpectedProject, [string]$Label) {
    if (-not (Test-Path -LiteralPath $userDesktopJson)) { Check $false "$Label`: desktop.json exists"; return }
    $s = Get-Content -LiteralPath $userDesktopJson -Raw -Encoding UTF8 | ConvertFrom-Json
    Check (($s.FontSize -eq 22) -and ($s.AiProject -eq $ExpectedProject) -and ($s.DeviceName -eq 'QA-KEEP-STATE')) "$Label`: user settings values intact (FontSize=$($s.FontSize), AiProject=$($s.AiProject), DeviceName=$($s.DeviceName))"
}

Add-Type -AssemblyName System.Drawing
function Save-AssociatedIcon([string]$Exe, [string]$OutPng) {
    $icon = [System.Drawing.Icon]::ExtractAssociatedIcon($Exe)
    $bmp = $icon.ToBitmap()
    $bmp.Save($OutPng, [System.Drawing.Imaging.ImageFormat]::Png)
    $hasDark = $false
    $hasGreen = $false
    for ($y = 0; $y -lt $bmp.Height; $y += 2) {
        for ($x = 0; $x -lt $bmp.Width; $x += 2) {
            $c = $bmp.GetPixel($x, $y)
            if ($c.A -gt 0 -and $c.R -lt 40 -and $c.G -lt 40 -and $c.B -lt 50) { $hasDark = $true }
            if ($c.A -gt 0 -and $c.G -gt 170 -and $c.R -lt 140 -and $c.B -lt 170) { $hasGreen = $true }
        }
    }
    $w = $bmp.Width
    $h = $bmp.Height
    $bmp.Dispose()
    $icon.Dispose()
    return [pscustomobject]@{ Dark = $hasDark; Green = $hasGreen; Width = $w; Height = $h }
}

$legacyBefore = Get-TreeHashes $legacyState
$previousArtifactsManifest = Join-Path $here 'qa\reference-alpha7.1-win-x64.sha256'
$oldArtifactsManifest = Join-Path $here 'qa\reference-alpha7-win-x64.sha256'
$currentArtifactsManifest = Join-Path $here 'qa\reference-alpha7.2-win-x64.sha256'
$backupRoot = Join-Path $sourceRoot 'backups'
$previousBuildsManifest = ''
if (Test-Path -LiteralPath $backupRoot) {
    $bk = Get-ChildItem -LiteralPath $backupRoot -Directory -Filter 'alpha7-before-installer-installer-*' | Sort-Object Name | Select-Object -Last 1
    if ($bk) { $previousBuildsManifest = Join-Path $bk.FullName 'previous-builds.sha256' }
}

try {
    Section 'Preconditions and clean start'
    Stop-App
    if (Test-Path -LiteralPath (Join-Path $appDir 'unins000.exe')) {
        [void](Invoke-SilentUninstall 'preclean-uninstall.log')
    }
    if (Test-Path -LiteralPath $appDir) { Remove-Item -LiteralPath $appDir -Recurse -Force }
    if (Test-Path -LiteralPath $desktopLnk) { Remove-Item -LiteralPath $desktopLnk -Force }
    if (Test-Path -LiteralPath $startMenuDir) { Remove-Item -LiteralPath $startMenuDir -Recurse -Force }
    if (Test-Path -LiteralPath $stateBase) { Remove-Item -LiteralPath $stateBase -Recurse -Force }
    Check (-not (Test-Path -LiteralPath $appDir)) 'Clean start: app is not installed'
    Check (-not (Test-Path -LiteralPath $uninstallKey)) 'Clean start: no uninstall registry key'
    Check ($legacyBefore.Count -gt 0) "Legacy user settings on setup drive are available for migration ($($legacyBefore.Count) files)"
    Write-Host ("Legacy state files: " + (($legacyBefore.Keys | Sort-Object) -join ', '))

    Section 'Setup file checks'
    Check (Test-Path -LiteralPath $SetupPath) "Setup file exists ($SetupPath)"
    $setupItem = Get-Item -LiteralPath $SetupPath
    Check ($setupItem.Length -gt 40000000) "Setup size is plausible ($('{0:N0}' -f $setupItem.Length) bytes)"
    $fs = [System.IO.File]::OpenRead($SetupPath)
    try {
        $br = New-Object System.IO.BinaryReader($fs)
        $mz = $br.ReadUInt16()
        $fs.Position = 0x3C
        $peOffset = $br.ReadInt32()
        $fs.Position = $peOffset
        $peSig = $br.ReadUInt32()
        $machine = $br.ReadUInt16()
        $br.Close()
    } finally { $fs.Dispose() }
    Check (($mz -eq 0x5A4D) -and ($peSig -eq 0x00004550) -and ($machine -eq 0x8664)) "Setup executable is a 64-bit PE32+ image (machine=0x$('{0:X4}' -f $machine))"
    $vi = $setupItem.VersionInfo
    Check ($vi.ProductName.Trim() -eq $appName) "Setup VersionInfo ProductName = $appName"
    Check ($vi.CompanyName.Trim() -eq 'FluxShell') "Setup VersionInfo CompanyName = FluxShell"
    Check ($vi.FileDescription.Trim() -eq "$appName $version Setup") "Setup VersionInfo FileDescription = $appName $version Setup"
    Check ($vi.OriginalFilename.Trim() -eq "FluxShell-$version-Setup-x64.exe") "Setup VersionInfo OriginalFilename is correct"
    Check ($vi.ProductVersion.Trim() -eq $version) "Setup VersionInfo ProductVersion = $version (got '$($vi.ProductVersion.Trim())')"
    $setupHash = (Get-FileHash -LiteralPath $SetupPath -Algorithm SHA256).Hash
    Write-Host "Setup SHA-256: $setupHash"
    $setupIcon = Save-AssociatedIcon $SetupPath (Join-Path $qaDir 'setup-icon.png')
    Check ($setupIcon.Dark -and $setupIcon.Green) "Setup executable carries the branded FluxShell icon (dark=$($setupIcon.Dark), green=$($setupIcon.Green), $($setupIcon.Width)x$($setupIcon.Height))"

    Section 'Fresh install (English, silent)'
    $code = Invoke-Setup $SetupPath 'english' 'install-en.log'
    Check ($code -eq 0) "Setup exit code is 0 (got $code)"
    Check (Test-Path -LiteralPath $exePath) "Application installed at $exePath"
    Test-PayloadFiles 'Install'
    $appIcon = Save-AssociatedIcon $exePath (Join-Path $qaDir 'app-icon.png')
    Check ($appIcon.Dark -and $appIcon.Green) "Installed app carries the branded FluxShell icon"
    Check ((Get-Sha256 (Join-Path $qaDir 'setup-icon.png')) -eq (Get-Sha256 (Join-Path $qaDir 'app-icon.png'))) "Setup icon matches application icon"
    $exeVi = (Get-Item -LiteralPath $exePath).VersionInfo
    Check ($exeVi.ProductVersion -eq $version) "Installed app ProductVersion = $version (got '$($exeVi.ProductVersion)')"
    $enShortcut = Test-Shortcut $desktopLnk 'Desktop shortcut' 'english'
    [void](Test-Shortcut $startMenuLnk 'Start menu shortcut' 'english')
    Check (Test-Path -LiteralPath $startMenuDir) "Start menu group folder exists ($startMenuDir)"
    Test-UninstallRegistration $version 'english'
    Check (Test-Path -LiteralPath $stateRoot) "User-data directory created on install drive ($stateRoot)"
    $usersModify = $false
    if (Test-Path -LiteralPath $stateRoot) {
        $acl = Get-Acl -LiteralPath $stateRoot
        foreach ($rule in $acl.Access) {
            $ruleSid = ''
            try { $ruleSid = $rule.IdentityReference.Translate([System.Security.Principal.SecurityIdentifier]).Value } catch { }
            if ($ruleSid -eq 'S-1-5-32-545' -and $rule.AccessControlType -eq 'Allow' -and $rule.FileSystemRights.ToString() -match 'Modify') { $usersModify = $true }
        }
    }
    Check $usersModify "State directory grants built-in Users modify rights (works for non-elevated users)"
    $migratedCount = 0
    foreach ($rel in $legacyBefore.Keys) {
        $dest = Join-Path $stateRoot $rel
        $ok = (Test-Path -LiteralPath $dest) -and ((Get-Sha256 $dest) -eq $legacyBefore[$rel])
        if ($ok) { $migratedCount++ } else { Write-Host "  migration mismatch: $rel" }
    }
    Check ($migratedCount -eq $legacyBefore.Count) "Existing user settings migrated to install drive without changes ($migratedCount/$($legacyBefore.Count) files)"
    Test-TreeUnchanged $legacyBefore $legacyState 'Legacy user settings on setup drive remain untouched'

    Section 'Launch installed application (self-contained, no external .NET)'
    Test-AppLaunch 'Launch #1'
    $migratedAfterLaunch = 0
    foreach ($rel in $legacyBefore.Keys) {
        if ((Get-Sha256 (Join-Path $stateRoot $rel)) -eq $legacyBefore[$rel]) { $migratedAfterLaunch++ }
    }
    Check ($migratedAfterLaunch -eq $legacyBefore.Count) "Migrated user settings unchanged after first app launch ($migratedAfterLaunch/$($legacyBefore.Count) files)"
    Test-TreeUnchanged $legacyBefore $legacyState 'Legacy user settings remain untouched after launch'

    Section 'Update in place (Russian UI) with user settings preserved'
    Set-StateMarker 'C:\QA\update-preserved'
    $markerHash = Get-Sha256 $userDesktopJson
    $identityHashBefore = Get-Sha256 $userIdentity
    Check ($markerHash -ne $null) "Prepared user settings marker in desktop.json (SHA-256 $markerHash)"
    $code = Invoke-Setup $SetupPath 'russian' 'update-ru.log'
    Check ($code -eq 0) "Update setup exit code is 0 (got $code)"
    Test-StateMarker 'C:\QA\update-preserved' 'After update'
    Check ((Get-Sha256 $userDesktopJson) -eq $markerHash) "User desktop.json is byte-identical after update"
    Check ((Get-Sha256 $userIdentity) -eq $identityHashBefore) "User sync identity is byte-identical after update"
    Test-PayloadFiles 'Update'
    Test-UninstallRegistration $version 'russian'
    [void](Test-Shortcut $desktopLnk 'Desktop shortcut after update' 'russian')
    [void](Test-Shortcut $startMenuLnk 'Start menu shortcut after update' 'russian')
    Test-TreeUnchanged $legacyBefore $legacyState 'Legacy user settings remain untouched after update'

    Section 'Update over a running application (English UI)'
    $running = Start-AppAndWait 25
    $runningOk = $false
    try { $running.Refresh(); $runningOk = -not $running.HasExited -and $running.MainWindowHandle -ne 0 } catch { }
    Check $runningOk "Application is running before update"
    $code = Invoke-Setup $SetupPath 'english' 'update-running-en.log'
    Check ($code -eq 0) "Update over running app exit code is 0 (got $code)"
    Start-Sleep -Seconds 2
    $stillRunning = @(Get-Process -Name 'FluxShell.Desktop' -ErrorAction SilentlyContinue).Count -gt 0
    Check (-not $stillRunning) "Running application was closed by setup during update"
    if ($stillRunning) { Stop-App }
    Test-StateMarker 'C:\QA\update-preserved' 'After update over running app'
    Check ((Get-Sha256 $userDesktopJson) -eq $markerHash) "User desktop.json is byte-identical after update over running app"
    Test-UninstallRegistration $version 'english'
    [void](Test-Shortcut $desktopLnk 'Desktop shortcut after running update' 'english')

    Section 'Launch updated application'
    Test-AppLaunch 'Launch #2'
    Test-StateMarker 'C:\QA\update-preserved' 'After launch of updated app'
    Check ((Get-Sha256 $userDesktopJson) -eq $markerHash) "User desktop.json is byte-identical after launching updated app"

    if ($UpgradeSetupPath) {
        Section "Version upgrade to $upgradeVersion with user settings preserved"
        Check (Test-Path -LiteralPath $UpgradeSetupPath) "Upgrade test setup exists ($UpgradeSetupPath)"
        $code = Invoke-Setup $UpgradeSetupPath 'russian' 'upgrade-ru.log'
        Check ($code -eq 0) "Upgrade setup exit code is 0 (got $code)"
        Test-UninstallRegistration $upgradeVersion 'russian'
        Test-StateMarker 'C:\QA\update-preserved' 'After version upgrade'
        Check ((Get-Sha256 $userDesktopJson) -eq $markerHash) "User desktop.json is byte-identical after version upgrade"
        Check ((Get-Sha256 $userIdentity) -eq $identityHashBefore) "User sync identity is byte-identical after version upgrade"
        [void](Test-Shortcut $desktopLnk 'Desktop shortcut after version upgrade' 'russian')
        Test-PayloadFiles 'Version upgrade'
        Test-AppLaunch 'Launch #3 (upgraded version)'
        Test-StateMarker 'C:\QA\update-preserved' 'After launching upgraded version'
        Test-TreeUnchanged $legacyBefore $legacyState 'Legacy user settings remain untouched after version upgrade'
    }

    Section 'Uninstall with user settings preserved'
    $code = Invoke-SilentUninstall 'uninstall.log'
    Check ($code -eq 0) "Uninstaller exit code is 0 (got $code)"
    Check (-not (Test-Path -LiteralPath $appDir)) "Application directory removed ($appDir)"
    Check (-not (Test-Path -LiteralPath $desktopLnk)) "Desktop shortcut removed"
    Check (-not (Test-Path -LiteralPath $startMenuLnk)) "Start menu shortcut removed"
    Check (-not (Test-Path -LiteralPath $startMenuDir)) "Start menu group folder removed"
    Check (-not (Test-Path -LiteralPath $uninstallKey)) "Uninstall registry key removed"
    Check (-not (Test-Path -LiteralPath $appPathsKey)) "App Paths registration removed"
    Check (-not (Test-Path -LiteralPath $markerKey)) "Installer marker key removed"
    Check ((@(Get-Process -Name 'FluxShell.Desktop' -ErrorAction SilentlyContinue).Count -eq 0)) "No FluxShell process remains"
    Check (Test-Path -LiteralPath $userDesktopJson) "User desktop.json preserved after uninstall"
    Check ((Get-Sha256 $userDesktopJson) -eq $markerHash) "User desktop.json is byte-identical after uninstall"
    Check ((Get-Sha256 $userIdentity) -eq $identityHashBefore) "User sync identity is byte-identical after uninstall"
    Test-StateMarker 'C:\QA\update-preserved' 'After uninstall'
    Test-TreeUnchanged $legacyBefore $legacyState 'Legacy user settings remain untouched after uninstall'

    Section 'Reinstall after uninstall restores preserved settings (not overwritten by legacy copy)'
    $code = Invoke-Setup $SetupPath 'english' 'reinstall-en.log'
    Check ($code -eq 0) "Reinstall exit code is 0 (got $code)"
    Test-StateMarker 'C:\QA\update-preserved' 'After reinstall'
    Check ((Get-Sha256 $userDesktopJson) -eq $markerHash) "Newer user desktop.json was not overwritten by legacy data on reinstall"
    Test-UninstallRegistration $version 'english'
    Test-AppLaunch 'Launch #4 (after reinstall)'
    Test-StateMarker 'C:\QA\update-preserved' 'After launching reinstalled app'
    if (-not $KeepInstalled) {
        $code = Invoke-SilentUninstall 'final-uninstall.log'
        Check ($code -eq 0) "Final uninstall exit code is 0 (got $code)"
    }

    Section 'Cleanup and preservation checks'
    if ($KeepInstalled) {
        Write-Host "Keeping final installation in place (-KeepInstalled)."
    } else {
        Check (-not (Test-Path -LiteralPath $appDir)) "Final state: app directory absent"
        Check (-not (Test-Path -LiteralPath $desktopLnk)) "Final state: desktop shortcut absent"
        Check (-not (Test-Path -LiteralPath $startMenuLnk)) "Final state: start menu shortcut absent"
        Check (-not (Test-Path -LiteralPath $uninstallKey)) "Final state: uninstall registry key absent"
    }
    if (-not $KeepTestState -and -not $KeepInstalled) {
        if (Test-Path -LiteralPath $stateBase) { Remove-Item -LiteralPath $stateBase -Recurse -Force }
        Check (-not (Test-Path -LiteralPath $stateBase)) "QA test state on install drive cleaned ($stateBase)"
    }
    Test-TreeUnchanged $legacyBefore $legacyState 'Legacy user settings on setup drive remain untouched at the end'

    if ($previousBuildsManifest -and (Test-Path -LiteralPath $previousBuildsManifest)) {
        $lines = Get-Content -LiteralPath $previousBuildsManifest | Where-Object { $_.Trim() }
        $bad = 0
        foreach ($line in $lines) {
            if ($line -match '^([0-9a-fA-F]{64})\s+\*?(.+)$') {
                $expected = $Matches[1].ToUpperInvariant()
                $rel = $Matches[2].Trim()
                $file = Join-Path (Join-Path $sourceRoot 'artifacts') $rel
                if (-not (Test-Path -LiteralPath $file) -or ((Get-Sha256 $file) -ne $expected)) { $bad++; Write-Host "  changed/missing: $rel" }
            } else { $bad++ }
        }
        Check ($lines.Count -eq 33 -and $bad -eq 0) "Previous builds (alpha.2-alpha.6, alpha3-before-alpha4) preserved: $($lines.Count) files match original hashes"
    } else {
        Check $false "Previous builds hash manifest found ($previousBuildsManifest)"
    }
    if (Test-Path -LiteralPath $previousArtifactsManifest) {
        $lines = Get-Content -LiteralPath $previousArtifactsManifest | Where-Object { $_.Trim() }
        $bad = 0
        foreach ($line in $lines) {
            if ($line -match '^([0-9a-fA-F]{64})\s+\*?(.+)$') {
                $expected = $Matches[1].ToUpperInvariant()
                $rel = $Matches[2].Trim()
                $file = Join-Path (Join-Path $sourceRoot 'artifacts') $rel
                if (-not (Test-Path -LiteralPath $file) -or ((Get-Sha256 $file) -ne $expected)) { $bad++; Write-Host "  changed/missing: $rel" }
            } else { $bad++ }
        }
        Check ($lines.Count -eq 5 -and $bad -eq 0) "Ready 0.1.0-alpha.7.1 win-x64 build preserved: $($lines.Count) files match original hashes"
    } else {
        Check $false "alpha.7.1 win-x64 reference manifest found"
    }
    if (Test-Path -LiteralPath $currentArtifactsManifest) {
        $lines = Get-Content -LiteralPath $currentArtifactsManifest | Where-Object { $_.Trim() }
        $bad = 0
        foreach ($line in $lines) {
            if ($line -match '^([0-9a-fA-F]{64})\s+\*?(.+)$') {
                $expected = $Matches[1].ToUpperInvariant()
                $rel = $Matches[2].Trim()
                $file = Join-Path (Join-Path $sourceRoot 'artifacts') $rel
                if (-not (Test-Path -LiteralPath $file) -or ((Get-Sha256 $file) -ne $expected)) { $bad++; Write-Host "  changed/missing: $rel" }
            } else { $bad++ }
        }
        Check ($lines.Count -eq 5 -and $bad -eq 0) "Ready 0.1.0-alpha.7.2 win-x64 build preserved: $($lines.Count) files match original hashes"
    } else {
        Check $false "alpha.7.2 win-x64 reference manifest found"
    }
    if (Test-Path -LiteralPath $oldArtifactsManifest) {
        $lines = Get-Content -LiteralPath $oldArtifactsManifest | Where-Object { $_.Trim() }
        $bad = 0
        foreach ($line in $lines) {
            if ($line -match '^([0-9a-fA-F]{64})\s+\*?(.+)$') {
                $expected = $Matches[1].ToUpperInvariant()
                $rel = $Matches[2].Trim()
                $file = Join-Path (Join-Path $sourceRoot 'artifacts') $rel
                if (-not (Test-Path -LiteralPath $file) -or ((Get-Sha256 $file) -ne $expected)) { $bad++; Write-Host "  changed/missing: $rel" }
            } else { $bad++ }
        }
        Check ($lines.Count -eq 5 -and $bad -eq 0) "Previous 0.1.0-alpha.7 win-x64 build preserved: $($lines.Count) files match original hashes"
    } else {
        Check $false "alpha.7 win-x64 reference manifest found"
    }
    Check (Test-Path -LiteralPath (Join-Path $sourceRoot "artifacts\$version\FluxShell-$version-Setup-x64.exe")) "Final setup file exists in artifacts\$version"
    Check ($script:failed -eq 0) "Overall result: $($script:passed) passed, $($script:failed) failed"
} catch {
    $script:failed++
    Write-Host ("FAIL: unexpected error: " + $_.Exception.Message)
    Write-Host $_.ScriptStackTrace
} finally {
    Stop-Transcript | Out-Null
}

if ($script:failed -gt 0) { exit 1 }
exit 0
