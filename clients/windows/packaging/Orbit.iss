; The Windows installer, built by build-setup.ps1. Windows asks for administrator
; rights when it starts. Everything goes to Program Files; Claude Code is fetched
; from Anthropic during the install, because its licence does not allow packing it.

#define TaskName "Orbit (administrator)"
#define ClaudeUrl "https://downloads.claude.ai/claude-code-releases/2.1.346/win32-x64/claude.exe"
#define ClaudeHash "04bb534359956e47bd24441143fa86687b55054b6fc4ed7951ae7428589a655a"

[Setup]
#ifdef Trial
; build-setup.ps1 does not use this: a copy that installs without administrator rights, to try the setup itself.
AppId=OrbitSetupTrial
AppName=Orbit (setup trial)
PrivilegesRequired=lowest
#else
AppId={{7E0B6D3B-2C0F-4B0E-9E55-6B1F0A3C7D21}
AppName=Orbit
PrivilegesRequired=admin
#endif
AppVersion={#Version}
AppPublisher=Orbit
DefaultDirName={autopf}\Orbit
; Always Program Files: the administrator task below must start a program that
; only an administrator can replace.
DisableDirPage=yes
UsePreviousAppDir=no
DisableProgramGroupPage=yes
DisableWelcomePage=no
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0.19041
AppMutex=OrbitDesktopApp
SetupIconFile=..\voice-ui\orbit.ico
UninstallDisplayIcon={app}\Orbit.exe
WizardStyle=modern
Compression=lzma2/normal
LZMANumBlockThreads=4
SolidCompression=yes
OutputBaseFilename=OrbitSetup-{#Version}

[Messages]
WelcomeLabel2=This installs Orbit, a voice assistant that uses your mouse and keyboard to do what you say.%n%nEverything it needs is included. Claude Code, the program that signs in to Claude, is downloaded from Anthropic while this runs (about 300 MB), so stay online.%n%nAfter this, Orbit opens and helps you sign in and choose a voice.

[Tasks]
Name: admin; Description: "Give Orbit administrator rights, without asking at every start"; GroupDescription: "Lets it work in windows such as Task Manager. What Orbit does by mistake, or is tricked into by text on your screen, can then affect all of Windows. You can turn this off in Orbit's settings."
Name: startup; Description: "Start Orbit when I sign in to Windows"; GroupDescription: "Other:"; Flags: unchecked
Name: desktopicon; Description: "Put Orbit on the desktop"; GroupDescription: "Other:"

[InstallDelete]
; Files an older version had and this one does not.
Type: filesandordirs; Name: "{app}\brain"

[Files]
Source: "{#Stage}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "{tmp}\claude.exe"; DestDir: "{app}\tools\claude"; Flags: external ignoreversion skipifsourcedoesntexist

[Icons]
Name: "{autoprograms}\Orbit"; Filename: "{app}\Orbit.exe"
Name: "{autodesktop}\Orbit"; Filename: "{app}\Orbit.exe"; Tasks: desktopicon

[Registry]
Root: HKLM; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "Orbit"; ValueData: """{app}\Orbit.exe"""; Tasks: startup; Flags: uninsdeletevalue
Root: HKLM; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueName: "Orbit"; ValueType: none; Tasks: not startup; Flags: deletevalue

[Run]
Filename: "{app}\Orbit.exe"; Description: "Open Orbit and set it up"; Flags: postinstall nowait runasoriginaluser skipifsilent

[UninstallRun]
Filename: "{sys}\schtasks.exe"; Parameters: "/delete /f /tn ""{#TaskName}"""; Flags: runhidden; RunOnceId: "AdminTask"

[UninstallDelete]
Type: filesandordirs; Name: "{app}\tools"

[Code]
var
  Page: TDownloadWizardPage;

procedure InitializeWizard;
begin
  Page := CreateDownloadPage('Claude Code', 'Downloading from Anthropic. This is what signs in to Claude.', nil);
end;

function HasClaude: Boolean;
var
  Path: String;
begin
  Path := ExpandConstant('{app}\tools\claude\claude.exe');
  Result := FileExists(Path) and (CompareText(GetSHA256OfFile(Path), '{#ClaudeHash}') = 0);
end;

function NextButtonClick(CurPageID: Integer): Boolean;
begin
  Result := True;
  if (CurPageID <> wpReady) or HasClaude then
    Exit;
  Page.Clear;
  Page.Add('{#ClaudeUrl}', 'claude.exe', '{#ClaudeHash}');
  Page.Show;
  try
    try
      Page.Download;
    except
      Log('Claude Code: ' + GetExceptionMessage);
      { Everything else works without it, and Orbit can install it later. }
      Result := SuppressibleMsgBox('Claude Code was not downloaded:' + #13#10 + GetExceptionMessage + #13#10#13#10
        + 'Install Orbit without it? ChatGPT, Gemini and DeepSeek work without it, and Orbit''s "Sign in with Claude" button can fetch it later.',
        mbConfirmation, MB_YESNO, IDYES) = IDYES;
    end;
  finally
    Page.Hide;
  end;
end;

{ Letters and digits stay; everything else becomes a character number, so the
  file is plain ASCII whatever the user is called. }
function Xml(S: String): String;
var
  I: Integer;
begin
  Result := '';
  for I := 1 to Length(S) do
    if ((S[I] >= 'a') and (S[I] <= 'z')) or ((S[I] >= 'A') and (S[I] <= 'Z')) or ((S[I] >= '0') and (S[I] <= '9')) then
      Result := Result + S[I]
    else
      Result := Result + '&#' + IntToStr(Ord(S[I])) + ';';
end;

{ A task is how Windows lets a program start with administrator rights without
  a question each time. It runs only when Orbit is opened. }
procedure MakeAdminTask;
var
  Path: String;
  Code: Integer;
begin
  Path := ExpandConstant('{tmp}\task.xml');
  SaveStringToFile(Path,
    '<?xml version="1.0"?>' +
    '<Task version="1.2" xmlns="http://schemas.microsoft.com/windows/2004/02/mit/task"><Triggers/>' +
    '<Principals><Principal id="Author"><UserId>' + Xml(GetEnv('USERDOMAIN') + '\' + ExpandConstant('{username}')) + '</UserId><LogonType>InteractiveToken</LogonType>' +
    '<RunLevel>HighestAvailable</RunLevel></Principal></Principals>' +
    '<Settings><MultipleInstancesPolicy>Parallel</MultipleInstancesPolicy>' +
    '<DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries><StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>' +
    '<AllowStartOnDemand>true</AllowStartOnDemand><ExecutionTimeLimit>PT0S</ExecutionTimeLimit><Priority>4</Priority></Settings>' +
    '<Actions Context="Author"><Exec><Command>' + Xml(ExpandConstant('{app}\Orbit.exe')) + '</Command><Arguments>--admin</Arguments></Exec></Actions></Task>', False);
  if not Exec(ExpandConstant('{sys}\schtasks.exe'), '/create /f /tn "{#TaskName}" /xml "' + Path + '"', '',
    SW_HIDE, ewWaitUntilTerminated, Code) or (Code <> 0) then
    SuppressibleMsgBox('Orbit is installed, but Windows did not let it have administrator rights by itself (' + IntToStr(Code)
      + '). Turn on "Run as administrator" in Orbit''s settings instead: Windows then asks at each start.', mbInformation, MB_OK, IDOK);
end;

procedure CurStepChanged(CurStep: TSetupStep);
var
  Code: Integer;
begin
  if CurStep <> ssPostInstall then
    Exit;
  if WizardIsTaskSelected('admin') then
    MakeAdminTask
  else
    Exec(ExpandConstant('{sys}\schtasks.exe'), '/delete /f /tn "{#TaskName}"', '', SW_HIDE, ewWaitUntilTerminated, Code);
end;
