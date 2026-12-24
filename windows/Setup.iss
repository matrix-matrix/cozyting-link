#define MyApp "CozyTing"
#define MyVersion "1.0.6"
#define Build "..\.local\published"
[Setup]
AppId=CozyTing.Windows
AppName=窝爱听·Link
AppVersion={#MyVersion}
AppVerName=窝爱听·Link {#MyVersion}
AppPublisher=CozyTing 本地构建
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
[Languages]
Name: "zhcn"; MessagesFile: "..\.local\zh.isl"
[Tasks]
Name: "desktop"; Description: "在桌面创建快捷方式"
Name: "vbcable"; Description: "一并安装 VB-CABLE（从原厂下载并确认安装，可能需要重启）"; GroupDescription: "未检测到虚拟声卡，跳过时可使用系统回环"; Flags: unchecked; Check: OfferDriver
Name: "rename"; Description: "将原名 CABLE Input 改为“小米妙播”，保留自定义名称"; GroupDescription: "虚拟声卡配置（已有或本次安装的设备）"
Name: "hide16"; Description: "隐藏 CABLE In 16ch，卸载时恢复原状态"; GroupDescription: "虚拟声卡配置（已有或本次安装的设备）"
[Files]
Source: "{#Build}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs
Source: "NAudio-LICENSE.txt"; DestDir: "{app}"
Source: "Network.ps1"; DestDir: "{app}"
Source: "使用说明.txt"; DestDir: "{app}"
[Icons]
Name: "{userprograms}\窝爱听·Link"; Filename: "{app}\CozyTing.exe"; WorkingDir: "{app}"
Name: "{userdesktop}\窝爱听·Link"; Filename: "{app}\CozyTing.exe"; WorkingDir: "{app}"; Check: NeedDesktopLink
[Run]
Filename: "{app}\CozyTing.exe"; Description: "打开窝爱听·Link"; Flags: nowait postinstall skipifsilent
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
  if not Result then SuppressibleMsgBox('请先安装微软 .NET 8 桌面运行时 x64，再重新运行安装程序。', mbError, MB_OK, IDOK);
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
function NeedDesktopLink: Boolean;
begin
  if IsLinkUpdate then
    Result := IsOldLinkShortcut(ExpandConstant('{userdesktop}\窝爱听 CozyTing.lnk'))
      and not FileExists(ExpandConstant('{userdesktop}\窝爱听·Link.lnk'))
  else
    Result := WizardIsTaskSelected('desktop');
end;
procedure RetireLinkShortcut(Folder: String);
var OldFile: String;
begin
  OldFile := Folder + '\窝爱听 CozyTing.lnk';
  if IsOldLinkShortcut(OldFile) and IsOldLinkShortcut(Folder + '\窝爱听·Link.lnk') then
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
    SuppressibleMsgBox('虚拟声卡安装或配置尚未完成。可使用系统回环，或重启后在「设置 → 高级设置」中检查。', mbInformation, MB_OK, IDOK);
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
      Result := '请退出正在运行的窝爱听·Link，再试一次。';
end;
