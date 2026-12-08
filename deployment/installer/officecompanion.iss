; officecompanion.iss - Setup für OfficeCompanion (Inno Setup 6), gebaut von deployment\build.ps1:
;   ISCC.exe /DAppVersion=1.0.0 /DAppDir=...\build\OfficeCompanion /DOutputDir=...\dist /DIconFile=...\icon.ico
;            [/DBundleDir=...\cache\bundle] officecompanion.iss
;
; Installiert für den aktuellen Benutzer (keine Administratorrechte) nach %LOCALAPPDATA%\Programs\OfficeCompanion.
; Mit BundleDir bringt das Setup Spracherkennung, Sprachausgabe und Gesichtsmodelle gleich mit – sie landen
; im Datenordner %LOCALAPPDATA%\OfficeCompanion (tools\, models\), so dass beim ersten Start nichts aus
; dem Internet geladen werden muss. Sprachmodelle (LLM) sind nie enthalten.
; Die Oberfläche des Setups ist Englisch (wie die App).

#ifndef AppVersion
  #define AppVersion "0.0.0"
#endif
#ifndef AppDir
  #define AppDir "..\build\OfficeCompanion"
#endif
#ifndef OutputDir
  #define OutputDir "..\dist"
#endif
#ifndef IconFile
  #define IconFile "..\build\icon.ico"
#endif

[Setup]
; Die AppId nie ändern: Windows erkennt die Installation daran (Updates, Deinstallation).
AppId={{B3F2A7D4-5C1E-4E8A-9F6B-2D7C8E1A4B90}
AppName=OfficeCompanion
AppVersion={#AppVersion}
AppVerName=OfficeCompanion {#AppVersion}
VersionInfoVersion={#AppVersion}
VersionInfoProductName=OfficeCompanion
PrivilegesRequired=lowest
DefaultDirName={autopf}\OfficeCompanion
DisableProgramGroupPage=yes
UsePreviousAppDir=yes
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir={#OutputDir}
OutputBaseFilename=OfficeCompanion-Setup-{#AppVersion}
SetupIconFile={#IconFile}
UninstallDisplayIcon={app}\OfficeCompanion.exe
UninstallDisplayName=OfficeCompanion
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes
RestartApplications=no
#ifdef BundleDir
; Mit Modellen ist das Setup mehrere GB groß: Inno Setup teilt es dann in Setup.exe + .bin-Dateien
; (alle Dateien zusammen weitergeben).
DiskSpanning=yes
DiskSliceSize=max
#endif

[Languages]
Name: "en"; MessagesFile: "compiler:Default.isl"

[CustomMessages]
en.AutoStart=Start with Windows
en.RemoveData=Also delete all OfficeCompanion data?%n%n%1%n%nThis includes the configuration, the downloaded models and tools, and all stored people and memories.%n%n"No" keeps them for a later installation.
#ifdef BundleDir
en.FirstStart=Speech recognition, speech output and face recognition are included. The language model is not: choose one of the models installed in Ollama in the app under Settings.
#else
en.FirstStart=On first start OfficeCompanion downloads speech recognition, speech output and face recognition (several GB). The language model is not downloaded: choose one of the models installed in Ollama in the app under Settings.
#endif

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"
Name: "autostart"; Description: "{cm:AutoStart}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked

[InstallDelete]
; Programmdateien der vorherigen Version (Daten liegen woanders).
Type: filesandordirs; Name: "{app}\resources"
Type: filesandordirs; Name: "{app}\locales"

[Files]
Source: "{#AppDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs
#ifdef BundleDir
; Werkzeuge und Modelle direkt in den Datenordner (unkomprimiert: Modelle lassen sich kaum packen, der Build bleibt schnell)
Source: "{#BundleDir}\tools\*"; DestDir: "{localappdata}\OfficeCompanion\tools"; Excludes: "uv-cache\*,*.part,.selftest-ok,.cuda-failed"; Flags: ignoreversion recursesubdirs createallsubdirs nocompression
Source: "{#BundleDir}\models\*"; DestDir: "{localappdata}\OfficeCompanion\models"; Excludes: "*.part"; Flags: ignoreversion recursesubdirs createallsubdirs nocompression
#endif

[Icons]
Name: "{userprograms}\OfficeCompanion"; Filename: "{app}\OfficeCompanion.exe"; IconFilename: "{app}\OfficeCompanion.ico"
Name: "{userdesktop}\OfficeCompanion"; Filename: "{app}\OfficeCompanion.exe"; IconFilename: "{app}\OfficeCompanion.ico"; Tasks: desktopicon

[Registry]
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "OfficeCompanion"; ValueData: """{app}\OfficeCompanion.exe"""; Flags: uninsdeletevalue; Tasks: autostart

[Run]
Filename: "{app}\OfficeCompanion.exe"; Description: "{cm:LaunchProgram,OfficeCompanion}"; Flags: nowait postinstall skipifsilent

[UninstallDelete]
Type: filesandordirs; Name: "{app}"

[Code]
procedure InitializeWizard;
begin
  WizardForm.WelcomeLabel2.Caption := WizardForm.WelcomeLabel2.Caption + #13#10#13#10 + CustomMessage('FirstStart');
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
var
  Data: String;
begin
  if CurUninstallStep = usPostUninstall then
  begin
    Data := ExpandConstant('{localappdata}\OfficeCompanion');
    if (not UninstallSilent) and DirExists(Data)
      and (MsgBox(FmtMessage(CustomMessage('RemoveData'), [Data]), mbConfirmation, MB_YESNO or MB_DEFBUTTON2) = IDYES) then
      DelTree(Data, True, True, True);
  end;
end;
