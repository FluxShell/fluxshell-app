; FluxShell Desktop 0.1.0-alpha.8.3 - Windows x64 installer (Inno Setup 7)
; Self-contained payload (bundled .NET 10 runtime), RU/EN UI, per-machine install.
; User settings live outside {app} and are intentionally preserved on update/uninstall.

#ifndef MyAppName
  #define MyAppName "FluxShell Desktop"
#endif
; Version/setup name/output dir can be overridden with ISCC /D switches for a future release.
#ifndef MyAppVersion
  #define MyAppVersion "0.1.0-alpha.8.3"
#endif
#ifndef MyVersionInfoVersion
  #define MyVersionInfoVersion "0.1.0.83"
#endif
#ifndef MyAppPublisher
  #define MyAppPublisher "FluxShell"
#endif
#ifndef MyAppExeName
  #define MyAppExeName "FluxShell.Desktop.exe"
#endif
; Stable application id: keep it unchanged in every release so updates replace the previous install in place.
#ifndef MyAppId
  #define MyAppId "{{4A61CAE0-C215-4D59-9DE5-7E9C45437E28}"
#endif
#ifndef MyAppSetupName
  #define MyAppSetupName "FluxShell-0.1.0-alpha.8.3-Setup-x64"
#endif
#ifndef MyAppOutputDir
  #define MyAppOutputDir "..\artifacts\0.1.0-alpha.8.3"
#endif

[Setup]
AppId={#MyAppId}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppVerName={#MyAppName} {#MyAppVersion}
AppPublisher={#MyAppPublisher}
VersionInfoVersion={#MyVersionInfoVersion}
VersionInfoTextVersion={#MyAppVersion}
VersionInfoProductVersion={#MyVersionInfoVersion}
VersionInfoProductTextVersion={#MyAppVersion}
VersionInfoProductName={#MyAppName}
VersionInfoCompany={#MyAppPublisher}
VersionInfoDescription={#MyAppName} {#MyAppVersion} Setup
VersionInfoOriginalFileName={#MyAppSetupName}.exe
DefaultDirName={autopf}\{#MyAppName}
DefaultGroupName={#MyAppName}
DisableProgramGroupPage=yes
PrivilegesRequired=admin
SetupArchitecture=x64
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir={#MyAppOutputDir}
OutputBaseFilename={#MyAppSetupName}
SetupIconFile=..\src\FluxShell.Desktop\Assets\fluxshell.ico
UninstallDisplayIcon={app}\{#MyAppExeName}
UninstallDisplayName={#MyAppName}
WizardStyle=modern dynamic
Compression=lzma2/max
SolidCompression=yes
CloseApplications=yes
RestartApplications=no
UsePreviousAppDir=yes
UsePreviousGroup=yes
UsePreviousTasks=yes
UsePreviousLanguage=yes
ShowLanguageDialog=yes
; Shortcuts intentionally target the desktop and Start menu of the user who launched Setup.
UsedUserAreasWarning=no

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"
Name: "russian"; MessagesFile: "compiler:Languages\Russian.isl"

[CustomMessages]
english.AppShortcutComment=FluxShell Desktop - terminal workspace with SSH, SFTP, sync and AI tools
english.LaunchAppDescription=Launch FluxShell Desktop
russian.AppShortcutComment=FluxShell Desktop — терминальное рабочее пространство с SSH, SFTP, синхронизацией и AI-инструментами
russian.LaunchAppDescription=Запустить FluxShell Desktop

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"

[Files]
Source: "build\payload\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
; Shortcuts are created for the user who launches Setup (also when Setup is elevated),
; so they always appear on that user's desktop and in that user's Start menu.
Name: "{userprograms}\{#MyAppName}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; WorkingDir: "{app}"; IconFilename: "{app}\{#MyAppExeName}"; IconIndex: 0; Comment: "{cm:AppShortcutComment}"
Name: "{userdesktop}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; WorkingDir: "{app}"; IconFilename: "{app}\{#MyAppExeName}"; IconIndex: 0; Comment: "{cm:AppShortcutComment}"; Tasks: desktopicon

[Registry]
; Standard "App Paths" registration so FluxShell.Desktop.exe can be started via Win+R / ShellExecute.
Root: HKLM; Subkey: "Software\Microsoft\Windows\CurrentVersion\App Paths\{#MyAppExeName}"; ValueType: string; ValueName: ""; ValueData: "{app}\{#MyAppExeName}"; Flags: uninsdeletekey
Root: HKLM; Subkey: "Software\Microsoft\Windows\CurrentVersion\App Paths\{#MyAppExeName}"; ValueType: string; ValueName: "Path"; ValueData: "{app}"; Flags: uninsdeletekey
; Small machine-readable install marker for future installers/updaters.
Root: HKLM; Subkey: "Software\FluxShell"; ValueType: string; ValueName: "InstallDir"; ValueData: "{app}"; Flags: uninsdeletekey
Root: HKLM; Subkey: "Software\FluxShell"; ValueType: string; ValueName: "Version"; ValueData: "{#MyAppVersion}"; Flags: uninsdeletekey

[Run]
Filename: "{app}\{#MyAppExeName}"; Description: "{cm:LaunchAppDescription}"; Flags: nowait postinstall skipifsilent runasoriginaluser

[Code]
{ FluxShell Desktop resolves its state directory from the drive root of the installation:
  <drive>:\FluxShell-Desktop\user-data\<user SID>\desktop.json
  The folder is never registered for removal and is not deleted by this installer, so
  user settings survive updates and uninstall.

  1. If the setup is started from a drive that contains settings of a previous portable
     build (<setup drive>:\FluxShell-Desktop\user-data), missing files are copied into the
     installation drive's state folder once. Existing/newer files at the destination are
     never overwritten.
  2. When installed under Program Files on C:, the drive root is not writable by a
     standard (non-elevated) user, so built-in Users get modify rights on the state root
     and the application can save its settings. }
procedure EnsureUserDataDirectory();
var
  DataRoot: string;
  LegacyRoot: string;
  Params: string;
  ResultCode: Integer;
begin
  DataRoot := AddBackslash(ExtractFileDrive(ExpandConstant('{app}'))) + 'FluxShell-Desktop\user-data';
  if not ForceDirectories(DataRoot) then
  begin
    Log('FluxShell: unable to create user-data directory: ' + DataRoot);
    Exit;
  end;

  LegacyRoot := AddBackslash(ExtractFileDrive(ExpandConstant('{srcexe}'))) + 'FluxShell-Desktop\user-data';
  if (CompareText(LegacyRoot, DataRoot) <> 0) and DirExists(LegacyRoot) then
  begin
    Params := '"' + LegacyRoot + '" "' + DataRoot + '" /E /COPY:DAT /DCOPY:T /XC /XN /XO /R:1 /W:1 /NFL /NDL /NJH /NJS /NP';
    if Exec(ExpandConstant('{sys}\robocopy.exe'), Params, '', SW_HIDE, ewWaitUntilTerminated, ResultCode) and (ResultCode < 8) then
      Log('FluxShell: legacy user data checked from ' + LegacyRoot + ' (robocopy code ' + IntToStr(ResultCode) + ')')
    else
      Log('FluxShell: legacy user-data migration skipped or failed (robocopy code ' + IntToStr(ResultCode) + ')');
  end;

  Params := '"' + DataRoot + '" /grant *S-1-5-32-545:(OI)(CI)M /T /C /Q';
  if not Exec(ExpandConstant('{sys}\icacls.exe'), Params, '', SW_HIDE, ewWaitUntilTerminated, ResultCode) or (ResultCode <> 0) then
    Log('FluxShell: icacls for user-data returned code ' + IntToStr(ResultCode) + ' (' + DataRoot + ')')
  else
    Log('FluxShell: user-data directory ready: ' + DataRoot);
end;

procedure CurStepChanged(CurStep: TSetupStep);
begin
  if CurStep = ssPostInstall then
    EnsureUserDataDirectory();
end;
