#define MyApp "CozyTing"
#define MyVersion "1.0.16"
#define Build "..\.local\published"
[Setup]
AppId=CozyTing.Windows
AppName={cm:AppLabel}
AppVersion={#MyVersion}
AppVerName={cm:AppLabel} {#MyVersion}
AppPublisher=CozyTing Link
AppCopyright=CozyTing contributors, AGPL-3.0
DefaultDirName={localappdata}\Programs\CozyTing
DisableDirPage=yes
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0.19041
WizardStyle=modern
OutputDir=..\.local\setup
OutputBaseFilename=CozyTing-Windows-{#MyVersion}-x64-Setup
SetupIconFile=Cozy.ico
UninstallDisplayIcon={app}\CozyTing.exe
Compression=lzma2
SolidCompression=yes
CloseApplications=no
RestartApplications=no
UsePreviousTasks=yes
ChangesEnvironment=no
ChangesAssociations=yes
VersionInfoVersion={#MyVersion}.0
VersionInfoDescription=CozyTing Link Setup
VersionInfoProductName=CozyTing Link
VersionInfoProductVersion={#MyVersion}.0
VersionInfoProductTextVersion={#MyVersion}
VersionInfoCompany=CozyTing Link
LanguageDetectionMethod=uilanguage
[Languages]
Name: "en"; MessagesFile: "compiler:Default.isl"
Name: "zhcn"; MessagesFile: "..\.local\zh.isl"
[CustomMessages]
zhcn.AppLabel=窝爱听·Link
en.AppLabel=CozyTing Link
zhcn.DesktopLink=在桌面创建快捷方式
en.DesktopLink=Create a desktop shortcut
zhcn.InstallCable=一并安装 VB-CABLE（从原厂下载并确认安装，可能需要重启）
en.InstallCable=Install VB-CABLE from the vendor (confirmation and a restart may be required)
zhcn.MissingCable=未检测到虚拟声卡，跳过时可使用系统回环
en.MissingCable=No virtual audio device detected. You can skip this and use loopback.
zhcn.CableSettings=虚拟声卡配置（已有或本次安装的设备）
en.CableSettings=Virtual audio settings for existing or new installations
zhcn.HideDevice=隐藏 CABLE In 16ch，卸载时恢复原状态
en.HideDevice=Hide CABLE In 16ch and restore its previous state on uninstall
zhcn.RenameDevice=按应用语言将 CABLE Input 改为“小米妙播”或“Mi Play”，保留自定义名称
en.RenameDevice=Name CABLE Input by app language (Mi Play / 小米妙播). Keep custom names.
zhcn.OpenLink=打开窝爱听·Link
en.OpenLink=Open CozyTing Link
zhcn.NeedNet=请先安装微软 .NET 8 桌面运行时 x64，再重新运行安装程序。
en.NeedNet=Install the Microsoft .NET 8 Desktop Runtime (x64), then run Setup again.
zhcn.Partial=虚拟声卡安装或配置尚未完成。可使用系统回环，或重启后在「设置 → 高级设置」中检查。
en.Partial=Virtual audio setup is incomplete. Use loopback, or restart Windows and check Settings → Advanced.
zhcn.BusyLink=请退出正在运行的窝爱听·Link，再试一次。
en.BusyLink=Quit CozyTing Link and try again.
[Tasks]
Name: "desktop"; Description: "{cm:DesktopLink}"
Name: "vbcable"; Description: "{cm:InstallCable}"; GroupDescription: "{cm:MissingCable}"; Flags: unchecked; Check: OfferDriver
Name: "rename"; Description: "{cm:RenameDevice}"; GroupDescription: "{cm:CableSettings}"
Name: "hide16"; Description: "{cm:HideDevice}"; GroupDescription: "{cm:CableSettings}"
[Files]
Source: "{#Build}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs
Source: "COMPONENTS.md"; DestDir: "{app}"
Source: "NAudio-LICENSE.txt"; DestDir: "{app}"
Source: "QRCoder-LICENSE.txt"; DestDir: "{app}"
Source: "Network.ps1"; DestDir: "{app}"
Source: "使用说明.txt"; DestDir: "{app}"
Source: "UserGuide.txt"; DestDir: "{app}"
[Icons]
Name: "{userprograms}\{code:ShortcutLabel|userprograms}"; Filename: "{app}\CozyTing.exe"; WorkingDir: "{app}"
Name: "{userdesktop}\{code:ShortcutLabel|userdesktop}"; Filename: "{app}\CozyTing.exe"; WorkingDir: "{app}"; Check: NeedDesktopLink
[Run]
Filename: "{app}\CozyTing.exe"; Description: "{cm:OpenLink}"; Flags: nowait postinstall skipifsilent
Filename: "{app}\CozyTing.exe"; Flags: nowait; Check: IsLinkUpdate
[UninstallDelete]
Type: files; Name: "{localappdata}\CozyTing.Windows\updates\Link-*.exe"
Type: dirifempty; Name: "{localappdata}\CozyTing.Windows\updates"
Type: files; Name: "{localappdata}\CozyTing.Windows\host.bin"
Type: files; Name: "{localappdata}\CozyTing.Windows\host.bin.tmp"
Type: files; Name: "{localappdata}\CozyTing.Windows\peer.bin"
Type: files; Name: "{localappdata}\CozyTing.Windows\peer.bin.tmp"
Type: files; Name: "{localappdata}\CozyTing.Windows\options.json"
Type: files; Name: "{localappdata}\CozyTing.Windows\options.json.tmp"
Type: files; Name: "{localappdata}\CozyTing.Windows\check.log"
Type: files; Name: "{localappdata}\CozyTing.Windows\core.log"
Type: files; Name: "{localappdata}\CozyTing.Windows\playback.log"
Type: files; Name: "{localappdata}\CozyTing.Windows\input-gaps.log"
Type: dirifempty; Name: "{localappdata}\CozyTing.Windows"
Type: dirifempty; Name: "{app}"
[Registry]
Root: HKCU; Subkey: "Software\CozyTing.Windows"; ValueName: "RenamedEndpoint"; Flags: dontcreatekey uninsdeletevalue uninsdeletekeyifempty
Root: HKCU; Subkey: "Software\CozyTing.Windows"; ValueName: "HiddenCable16Endpoint"; Flags: dontcreatekey uninsdeletevalue uninsdeletekeyifempty
Root: HKCU; Subkey: "Software\CozyTing.Windows"; ValueName: "DriverTool"; Flags: dontcreatekey uninsdeletevalue uninsdeletekeyifempty
Root: HKCU; Subkey: "Software\CozyTing.Windows"; ValueName: "InstalledCableEndpoint"; Flags: dontcreatekey uninsdeletevalue uninsdeletekeyifempty
Root: HKCU; Subkey: "Software\CozyTing.Windows"; ValueName: "CableSetupPending"; Flags: dontcreatekey uninsdeletevalue uninsdeletekeyifempty
Root: HKCU; Subkey: "Software\CozyTing.Windows"; ValueName: "CableSetupTime"; Flags: dontcreatekey uninsdeletevalue uninsdeletekeyifempty
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueName: "CozyTing.Windows"; Flags: dontcreatekey uninsdeletevalue
[Code]
function IsLinkUpdate: Boolean;
begin
  Result := WizardSilent and (ExpandConstant('{param:LINKUPDATE|0}') = '1');
end;
var CablePrefsShown: Boolean;
procedure CurPageChanged(CurPageID: Integer);
begin
  if (CurPageID = wpSelectTasks) and not CablePrefsShown then begin
    CablePrefsShown := True;
    if RegValueExists(HKCU, 'Software\CozyTing.Windows', 'RenamedEndpoint') then
      WizardSelectTasks('rename');
  end;
end;
function RegisteredCable(Root: Integer): Boolean;
var Names: TArrayOfString;
    I: Integer;
begin
  Result := False;
  if RegGetSubkeyNames(Root, 'SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall', Names) then
    for I := 0 to GetArrayLength(Names)-1 do
      if Pos('VB:VBCABLE {', Uppercase(Names[I])) = 1 then begin
        Result := True;
        exit;
      end;
end;

function OfferDriver: Boolean;
var Root, Key, Driver: String;
    Names: TArrayOfString;
    I: Integer;
    State: Cardinal;
begin
  Result := False;
  if WizardSilent or RegisteredCable(HKLM64) or RegisteredCable(HKLM32) then exit;
  Root := 'SOFTWARE\Microsoft\Windows\CurrentVersion\MMDevices\Audio\Render';
  if RegGetSubkeyNames(HKLM64, Root, Names) then
    for I := 0 to GetArrayLength(Names)-1 do begin
      Key := Root + '\' + Names[I];
      if RegQueryDWordValue(HKLM64, Key, 'DeviceState', State) and ((State and 3) <> 0) and
        RegQueryStringValue(HKLM64, Key + '\Properties', '{b3f8fa53-0004-438e-9003-51a46e139bfc},6', Driver) and
        (CompareText(Driver, 'VB-Audio Virtual Cable') = 0) then exit;
    end;
  Result := True;
end;

function InitializeSetup: Boolean;
var Root: String;
    Search: TFindRec;
begin
  Result := False;
  Root := ExpandConstant('{commonpf64}\dotnet\shared\Microsoft.WindowsDesktop.App\');
  if FindFirst(Root + '8.0.*', Search) then
  begin
    try
      repeat
        if FileExists(Root + Search.Name + '\System.Windows.Forms.dll') then
          Result := True;
      until not FindNext(Search);
    finally
      FindClose(Search);
    end;
  end;
  if not Result then SuppressibleMsgBox(CustomMessage('NeedNet'), mbError, MB_OK, IDOK);
end;
{ Only remove shortcuts from earlier installers if their target is still this
  application and the replacement shortcut has been created successfully. }
function IsOldLinkShortcut(OldFile: String): Boolean;
var Target, Arguments: String;
    Shell, OldShortcut: Variant;
begin
  Result := False;
  if not FileExists(OldFile) then exit;
  try
    Shell := CreateOleObject('WScript.Shell');
    OldShortcut := Shell.CreateShortcut(OldFile);
    Target := OldShortcut.TargetPath;
    Arguments := OldShortcut.Arguments;
    Result := (CompareText(Target, ExpandConstant('{app}\CozyTing.exe')) = 0) and (Arguments = '');
  except
    Log('Unable to identify previous program shortcut. No shortcut removed.');
  end;
end;
function ShortcutLabel(Where: String): String;
var Folder: String;
begin
  Folder := ExpandConstant('{' + Where + '}');
  if IsOldLinkShortcut(Folder + '\窝爱听·Link.lnk') then Result := '窝爱听·Link'
  else if IsOldLinkShortcut(Folder + '\CozyTing Link.lnk') then Result := 'CozyTing Link'
  else Result := CustomMessage('AppLabel');
end;
function NeedDesktopLink: Boolean;
begin
  if IsLinkUpdate then
    Result := IsOldLinkShortcut(ExpandConstant('{userdesktop}\窝爱听 CozyTing.lnk'))
      and not FileExists(ExpandConstant('{userdesktop}\') + ShortcutLabel('userdesktop') + '.lnk')
  else
    Result := WizardIsTaskSelected('desktop');
end;
procedure RetireLinkShortcut(Folder: String);
var OldFile: String;
begin
  OldFile := Folder + '\窝爱听 CozyTing.lnk';
  if IsOldLinkShortcut(OldFile) and
     (IsOldLinkShortcut(Folder + '\窝爱听·Link.lnk') or IsOldLinkShortcut(Folder + '\CozyTing Link.lnk')) then
    if not DeleteFile(OldFile) then Log('Previous program shortcut retained');
end;
procedure CurStepChanged(CurStep: TSetupStep);
var Params: String;
    Code: Integer;
begin
  if CurStep <> ssPostInstall then exit;
  RetireLinkShortcut(ExpandConstant('{userprograms}'));
  RetireLinkShortcut(ExpandConstant('{userdesktop}'));
  if IsLinkUpdate then exit;
  Params := '--cable-setup';
  if (not WizardSilent) and WizardIsTaskSelected('vbcable') then
    Params := Params + ' --install-driver';
  if WizardIsTaskSelected('rename') then Params := Params + ' --rename';
  if WizardIsTaskSelected('hide16') then Params := Params + ' --hide16';
  Log('VB-CABLE options ' + Params);
  if not Exec(ExpandConstant('{app}\CozyTing.exe'), Params, '', SW_SHOWNORMAL, ewWaitUntilTerminated, Code)
      or (Code <> 0) then
    SuppressibleMsgBox(CustomMessage('Partial'), mbInformation, MB_OK, IDOK);
end;
procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
var Params, Exe: String;
    Code: Integer;
begin
  if CurUninstallStep <> usUninstall then exit;
  Exe := ExpandConstant('{app}\CozyTing.exe');
  Params := '--uninstall';
  if UninstallSilent then Params := Params + ' --quiet';
  if FileExists(Exe) then Exec(Exe, Params, '', SW_SHOWNORMAL, ewWaitUntilTerminated, Code);
end;
function PrepareToInstall(var NeedsRestart: Boolean): String;
var Exe: String;
    Code: Integer;
begin
  Result := '';
  Exe := ExpandConstant('{app}\CozyTing.exe');
  if FileExists(Exe) then
    if (not Exec(Exe, '--quit', '', SW_HIDE, ewWaitUntilTerminated, Code)) or (Code <> 0) then
      Result := CustomMessage('BusyLink');
end;
