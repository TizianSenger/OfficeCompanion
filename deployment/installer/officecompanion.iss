; officecompanion.iss - Setup für OfficeCompanion (Inno Setup 6), gebaut von deployment\build.ps1:
;   ISCC.exe /DAppVersion=0.2.0 /DAppDir=...\build\OfficeCompanion /DOutputDir=...\dist /DIconFile=...\icon.ico officecompanion.iss
;
; Installiert für den aktuellen Benutzer (keine Administratorrechte) nach %LOCALAPPDATA%\Programs\OfficeCompanion.
; Werkzeuge, Modelle und Daten liegen getrennt in %LOCALAPPDATA%\OfficeCompanion und werden beim
; Deinstallieren nur auf Nachfrage gelöscht.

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

[Languages]
Name: "de"; MessagesFile: "compiler:Languages\German.isl"

[CustomMessages]
de.AutoStart=Mit Windows starten
de.RemoveData=Auch alle Daten von OfficeCompanion löschen?%n%n%1%n%nDazu gehören die Konfiguration, die heruntergeladenen Modelle und Werkzeuge sowie (ab späteren Versionen) die gespeicherten Personen und Erinnerungen.%n%n"Nein" behält sie für eine spätere Installation.
de.FirstStart=Beim ersten Start lädt OfficeCompanion die Spracherkennung, die Sprachausgabe und die Modelle herunter (einige GB). Das dauert einmalig ein paar Minuten.

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"
Name: "autostart"; Description: "{cm:AutoStart}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked

[InstallDelete]
; Programmdateien der vorherigen Version (Daten liegen woanders).
Type: filesandordirs; Name: "{app}\resources"
Type: filesandordirs; Name: "{app}\locales"

[Files]
Source: "{#AppDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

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
