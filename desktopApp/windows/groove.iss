; Windows installer, built by .github/workflows/windows.yml

#ifndef AppVersion
  #define AppVersion "0.0.0"
#endif
#ifndef FileVersion
  #define FileVersion AppVersion
#endif
#ifndef AppDir
  #define AppDir "..\build\compose\binaries\main-release\app\Groove"
#endif
#ifndef OutDir
  #define OutDir "..\build\installer"
#endif

[Setup]
AppId={{F79BAD21-0C7A-4D78-92C1-2839C36CC127}
AppName=Groove
AppVersion={#AppVersion}
AppVerName=Groove {#AppVersion}
AppPublisher=Filippo
VersionInfoVersion={#FileVersion}
DefaultDirName={autopf}\Groove
DefaultGroupName=Groove
DisableDirPage=no
DisableProgramGroupPage=yes
DisableReadyPage=yes
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=dialog
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir={#OutDir}
OutputBaseFilename=Groove-{#AppVersion}-setup
SetupIconFile=..\..\icons\groove.ico
UninstallDisplayIcon={app}\Groove.exe
UninstallDisplayName=Groove
WizardStyle=modern dark windows11 includetitlebar
WizardImageFile=wizard-202.bmp,wizard-269.bmp,wizard-336.bmp,wizard-430.bmp
WizardSmallImageFile=small-58.bmp,small-73.bmp,small-87.bmp,small-116.bmp
WizardImageBackColor=#011131
Compression=lzma2/max
SolidCompression=yes
CloseApplications=no
RestartApplications=no

[Messages]
WelcomeLabel2=This will install Groove {#AppVersion}, your Navidrome library on Windows.
FinishedHeadingLabel=Groove is ready
FinishedLabelNoIcons=Groove is installed.
FinishedLabel=Groove is installed. Find it in the Start menu.

[Tasks]
Name: desktopicon; Description: "Add a desktop shortcut"; Flags: unchecked

[InstallDelete]
; The previous version's runtime and jars, so nothing stale is left behind
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"

[Files]
Source: "{#AppDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\Groove"; Filename: "{app}\Groove.exe"
Name: "{autodesktop}\Groove"; Filename: "{app}\Groove.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\Groove.exe"; Description: "Open Groove"; Flags: nowait postinstall skipifsilent

[Code]
// Windows' Restart Manager can't close a Java app, so close Groove ourselves: politely, then by force.
function GrooveRunning(): Boolean;
var
  Code: Integer;
begin
  Result := Exec(ExpandConstant('{cmd}'), '/C tasklist /NH /FI "IMAGENAME eq Groove.exe" | find /I "Groove.exe"', '', SW_HIDE, ewWaitUntilTerminated, Code) and (Code = 0);
end;

procedure CloseGroove();
var
  Code: Integer;
  I: Integer;
begin
  if not GrooveRunning() then Exit;
  // Closing the window only hides Groove to the tray, so ask it to quit; older versions get a window close.
  if FileExists(ExpandConstant('{app}\Groove.exe')) then
    Exec(ExpandConstant('{app}\Groove.exe'), '--quit', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Exec('taskkill.exe', '/IM Groove.exe', '', SW_HIDE, ewWaitUntilTerminated, Code);
  for I := 1 to 20 do
  begin
    Sleep(500);
    if not GrooveRunning() then Exit;
  end;
  Exec('taskkill.exe', '/F /T /IM Groove.exe', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Sleep(1000);
end;

// Installing to a different folder than last time: remove the old copy (settings live in the user folder, so they stay).
procedure RemoveOldCopy();
var
  Key, OldDir, Uninstaller: String;
  Code: Integer;
begin
  Key := 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{F79BAD21-0C7A-4D78-92C1-2839C36CC127}_is1';
  if not RegQueryStringValue(HKA, Key, 'InstallLocation', OldDir) then Exit;
  if CompareText(RemoveBackslashUnlessRoot(OldDir), RemoveBackslashUnlessRoot(ExpandConstant('{app}'))) = 0 then Exit;
  if RegQueryStringValue(HKA, Key, 'UninstallString', Uninstaller) then
    Exec(RemoveQuotes(Uninstaller), '/VERYSILENT /SUPPRESSMSGBOXES /NORESTART', '', SW_HIDE, ewWaitUntilTerminated, Code);
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
begin
  CloseGroove();
  RemoveOldCopy();
  Result := '';
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usUninstall then CloseGroove();
end;

// Versions up to 0.1.4 came as an MSI in Program Files; offer to remove it so there aren't two copies.
function OldMsiProduct(): String;
var
  Keys: TArrayOfString;
  I: Integer;
  Name: String;
  Msi: Cardinal;
  Root: String;
begin
  Result := '';
  Root := 'Software\Microsoft\Windows\CurrentVersion\Uninstall';
  if RegGetSubkeyNames(HKLM64, Root, Keys) then
    for I := 0 to GetArrayLength(Keys) - 1 do
      if RegQueryStringValue(HKLM64, Root + '\' + Keys[I], 'DisplayName', Name) and (Name = 'Groove')
        and RegQueryDWordValue(HKLM64, Root + '\' + Keys[I], 'WindowsInstaller', Msi) and (Msi = 1) then
      begin
        Result := Keys[I];
        Exit;
      end;
end;

procedure CurStepChanged(CurStep: TSetupStep);
var
  Product: String;
  Code: Integer;
begin
  if CurStep <> ssInstall then Exit;
  Product := OldMsiProduct();
  if Product = '' then Exit;
  if SuppressibleMsgBox('An older Groove installed for all users was found. Remove it? Windows will ask for permission. Your settings are kept.',
    mbConfirmation, MB_YESNO, IDYES) = IDYES then
    ShellExec('', 'msiexec.exe', '/x ' + Product + ' /passive', '', SW_SHOW, ewWaitUntilTerminated, Code);
end;
