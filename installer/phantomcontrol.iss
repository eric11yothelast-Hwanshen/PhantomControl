; 幻控 PhantomControl Windows 安裝程式腳本（Inno Setup 6）

#ifndef APP_VERSION
  #define APP_VERSION "0.0.0"
#endif

[Setup]
; 永久沿用，跨版本升級識別用，不得更換
AppId={{E149CE92-DACA-4C70-ACF3-A0D9D0D45837}
AppName=PhantomControl
AppVersion={#APP_VERSION}
AppPublisher=PhantomControl
AppPublisherURL=https://github.com/eric11yothelast-Hwanshen/PhantomControl
AppSupportURL=https://github.com/eric11yothelast-Hwanshen/PhantomControl/issues
DefaultDirName={autopf}\PhantomControl
DefaultGroupName=PhantomControl
LicenseFile=..\LICENSE
OutputDir=output
OutputBaseFilename=PhantomControl-Setup-{#APP_VERSION}
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
PrivilegesRequiredOverridesAllowed=dialog
SetupIconFile=..\desktop\app\src\main\resources\icons\phantomcontrol.ico

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"

[Files]
Source: "..\desktop\app\build\compose\binaries\main\app\PhantomControl\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\PhantomControl"; Filename: "{app}\PhantomControl.exe"
Name: "{autodesktop}\PhantomControl"; Filename: "{app}\PhantomControl.exe"; Tasks: desktopicon

[Run]
Filename: "netsh"; Parameters: "advfirewall firewall add rule name=""PhantomControl WS"" dir=in action=allow protocol=TCP localport=48071"; Flags: runhidden; StatusMsg: "Configuring Windows Firewall..."
Filename: "{app}\PhantomControl.exe"; Description: "{cm:LaunchProgram,PhantomControl}"; Flags: nowait postinstall skipifsilent

[UninstallRun]
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""PhantomControl WS"""; Flags: runhidden; RunOnceId: "RemovePhantomControlFirewallRule"
