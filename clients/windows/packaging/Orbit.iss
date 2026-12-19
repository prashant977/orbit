; The Windows installer, built by build-setup.ps1. Windows asks for administrator
; rights when it starts. Everything goes to Program Files. The app and its engine
; are in the file; the speech model, voice and bundled sign-in programs chosen
; in the setup are downloaded while it runs (out\downloads.iss has the pinned list).
; Gemini CLI is installed on demand by Orbit, using Node.js already on the PC.

#ifdef Trial
  #define Shown "Orbit setup trial"
  #define Folder "Orbit setup trial"
  #define UninstallId "OrbitSetupTrial"
#else
  #define Shown "Orbit"
  #define Folder "Orbit"
  #define UninstallId "{7E0B6D3B-2C0F-4B0E-9E55-6B1F0A3C7D21}"
#endif
#define TaskName Shown + " (administrator)"
#define Frames 36

[Setup]
#ifdef Trial
; build-setup.ps1 -TrialSetup: a copy that installs without administrator rights, to try the setup itself.
AppId=OrbitSetupTrial
AppName=Orbit (setup trial)
PrivilegesRequired=lowest
#else
AppId={{7E0B6D3B-2C0F-4B0E-9E55-6B1F0A3C7D21}
AppName=Orbit
PrivilegesRequired=admin
AppMutex=OrbitDesktopApp
#endif
AppVersion={#Version}
AppPublisher=Orbit
; The trial gets its own folder and shortcuts: the MSI also installs to a user's Programs\Orbit.
#ifdef Trial
DefaultDirName={autopf}\Orbit setup trial
#else
DefaultDirName={autopf}\Orbit
#endif
; Always Program Files: the administrator task below must start a program that
; only an administrator can replace.
DisableDirPage=yes
UsePreviousAppDir=no
DisableProgramGroupPage=yes
DisableWelcomePage=no
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0.19041
SetupIconFile=..\voice-ui\orbit.ico
; Windows keeps old icons until it is told that something changed.
ChangesAssociations=yes
UninstallDisplayIcon={app}\Orbit.exe
; The app's own look: dark, with its orb.
WizardStyle=modern dark hidebevels
WizardBackColor=#181B22
WizardSizePercent=120
WizardImageFile=pictures\orb-00.png
WizardImageBackColor=#181B22
WizardSmallImageFile=..\voice-ui\orbit-logo.png
WizardSmallImageBackColor=#181B22
Compression=lzma2/normal
LZMANumBlockThreads=4
SolidCompression=yes
#ifdef Trial
OutputBaseFilename=OrbitTrial-{#Version}
#else
OutputBaseFilename=OrbitSetup-{#Version}
#endif

[Messages]
WelcomeLabel1=Meet Orbit
WelcomeLabel2=Say what you want, and Orbit does it on this PC with the mouse and keyboard.%n%nThis takes a few minutes: a quick look around, two questions, and a download. Stay online until it is done.
FinishedHeadingLabel=Orbit is ready
FinishedLabel=Orbit opens as a glass ball at the corner of your screen. It helps you sign in, and then you can just say “Hey Orbit”.
FinishedLabelNoIcons=Orbit opens as a glass ball at the corner of your screen. It helps you sign in, and then you can just say “Hey Orbit”.

[Tasks]
Name: admin; Description: "Give Orbit administrator rights without asking at every start"; GroupDescription: "Lets it work in windows such as Task Manager. What Orbit does by mistake, or is tricked into by text on your screen, can then affect all of Windows. You can turn this off in Orbit's settings."
Name: startup; Description: "Start Orbit when I sign in to Windows"; GroupDescription: "Other:"; Flags: unchecked
Name: desktopicon; Description: "Put Orbit on the desktop"; GroupDescription: "Other:"
Name: updates; Description: "Tell me when a new version of Orbit is out"; GroupDescription: "Other:"

[InstallDelete]
; Files an older version had and this one does not.
Type: filesandordirs; Name: "{app}\brain"

[Files]
Source: "{#Stage}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "pictures\*.png"; Flags: dontcopy
; Under a name of its own: for Orbit.exe Windows may go on showing the icon of an older version.
Source: "..\voice-ui\orbit.ico"; DestDir: "{app}"; DestName: "orbit-orb.ico"; Flags: ignoreversion

[Icons]
Name: "{autoprograms}\{#Shown}"; Filename: "{app}\Orbit.exe"; IconFilename: "{app}\orbit-orb.ico"
Name: "{autodesktop}\{#Shown}"; Filename: "{app}\Orbit.exe"; IconFilename: "{app}\orbit-orb.ico"; Tasks: desktopicon

[Registry]
Root: HKA; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "{#Shown}"; ValueData: """{app}\Orbit.exe"""; Tasks: startup; Flags: uninsdeletevalue
Root: HKA; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueName: "{#Shown}"; ValueType: none; Tasks: not startup; Flags: deletevalue

[Run]
Filename: "{app}\Orbit.exe"; Description: "Open Orbit and set it up"; Flags: postinstall nowait runasoriginaluser skipifsilent
; The app's own "Update now" closed it: open it again.
Filename: "{app}\Orbit.exe"; Flags: nowait runasoriginaluser; Check: FromApp

[UninstallRun]
Filename: "{sys}\schtasks.exe"; Parameters: "/delete /f /tn ""{#TaskName}"""; Flags: runhidden; RunOnceId: "AdminTask"

[UninstallDelete]
Type: filesandordirs; Name: "{app}\tools"
Type: filesandordirs; Name: "{app}\models"
Type: files; Name: "{app}\setup.json"

[Code]
var
  Page: TDownloadWizardPage;

{ Used by the generated list: this file is wanted, unless the installed one is the same. }
procedure Want(const Name, Dest, Url, Hash: String);
var
  Have: String;
  Mark: AnsiString;
begin
  if Name = 'codex.tgz' then begin
    if LoadStringFromFile(ExpandConstant('{app}\tools\codex\version.txt'), Mark) and (CompareText(Trim(String(Mark)), Hash) = 0) then
      Exit;
  end else begin
    Have := ExpandConstant('{app}\') + Dest;
    if FileExists(Have) and (CompareText(GetSHA256OfFile(Have), Hash) = 0) then
      Exit;
  end;
  Page.Add(Url, Name, Hash);
end;

function Fetched(const Name: String): Boolean;
begin
  Result := FileExists(ExpandConstant('{tmp}\') + Name);
end;

#include Downloads

[Code]
const
  CodexHash = '{#CodexHash}';

type
  TShot = record
    Title, Text, Picture: String;
  end;

var
  Tour, VoicePage, AiPage, UpdatePage: TWizardPage;
  UpdateIt, ChangeIt: TNewRadioButton;
  Had: String; { the version that is installed, or empty }
  Frames: array of TBitmapImage;
  Orbs: array of TBitmapImage;
  OrbPages: array of Integer;
  Frame, Step: Integer;
  Shots: array of TShot;
  ShotButtons: array of TNewButton;
  ShotImages: array of TBitmapImage;
  ShotText: TNewStaticText;
  Languages, Ais: array of TNewRadioButton;
  Natural: TNewCheckBox;
  VoiceSize, AiSize: TNewStaticText;

function SetTimer(Wnd: HWND; Id: UINT_PTR; Ms: UINT; Proc: NativeInt): UINT_PTR;
external 'SetTimer@user32.dll stdcall';
function GetWindowLong(Wnd: HWND; Index: Integer): Longint;
external 'GetWindowLongW@user32.dll stdcall';
function SetWindowLong(Wnd: HWND; Index: Integer; Value: Longint): Longint;
external 'SetWindowLongW@user32.dll stdcall';

procedure Turn(Wnd: HWND; Msg: UINT; Id: UINT_PTR; Time: DWORD);
var
  I: Integer;
begin
  { There and back again, so the ball never jumps. }
  Frame := Frame + Step;
  if (Frame = {#Frames} - 1) or (Frame = 0) then
    Step := -Step;
  for I := 0 to GetArrayLength(Orbs) - 1 do
    if Orbs[I].Parent.Showing then
      Orbs[I].PngImage := Frames[Frame].PngImage;
end;

procedure AddOrb(Parent: TWinControl; Left, Top, Side: Integer);
var
  N: Integer;
begin
  { Draw off screen first (WS_EX_COMPOSITED): else the ball flashes, as its background is wiped before each picture. }
  SetWindowLong(Parent.Handle, -20, GetWindowLong(Parent.Handle, -20) or $02000000);
  N := GetArrayLength(Orbs);
  SetArrayLength(Orbs, N + 1);
  Orbs[N] := TBitmapImage.Create(WizardForm);
  Orbs[N].Parent := Parent;
  Orbs[N].SetBounds(Left, Top, Side, Side);
  Orbs[N].Stretch := True;
  Orbs[N].PngImage := Frames[0].PngImage;
end;

function AddText(Parent: TWinControl; const Text: String; Top, Left: Integer): TNewStaticText;
begin
  Result := TNewStaticText.Create(WizardForm);
  Result.Parent := Parent;
  Result.AutoSize := False;
  Result.WordWrap := True;
  Result.SetBounds(Left, Top, Parent.Width - Left, ScaleY(34));
  Result.Caption := Text;
end;

procedure ShowShot(N: Integer);
var
  I: Integer;
begin
  for I := 0 to GetArrayLength(Shots) - 1 do begin
    ShotImages[I].Visible := I = N;
    if I = N then
      ShotButtons[I].Font.Style := [fsBold]
    else
      ShotButtons[I].Font.Style := [];
  end;
  ShotText.Caption := Shots[N].Text;
end;

procedure ShotClick(Sender: TObject);
begin
  ShowShot(TNewButton(Sender).Tag);
end;

procedure AddShot(const Title, Text, Picture: String);
var
  N, Left, W, H, Room: Integer;
begin
  N := GetArrayLength(Shots);
  SetArrayLength(Shots, N + 1);
  SetArrayLength(ShotButtons, N + 1);
  SetArrayLength(ShotImages, N + 1);
  Shots[N].Title := Title;
  Shots[N].Text := Text;
  ShotButtons[N] := TNewButton.Create(WizardForm);
  ShotButtons[N].Parent := Tour.Surface;
  ShotButtons[N].SetBounds(0, N * ScaleY(38), ScaleX(140), ScaleY(31));
  ShotButtons[N].Caption := Title;
  ShotButtons[N].Tag := N;
  ShotButtons[N].OnClick := @ShotClick;
  ExtractTemporaryFile(Picture);
  Left := ScaleX(156);
  Room := Tour.SurfaceHeight - ScaleY(46);
  ShotImages[N] := TBitmapImage.Create(WizardForm);
  ShotImages[N].Parent := Tour.Surface;
  ShotImages[N].PngImage.LoadFromFile(ExpandConstant('{tmp}\') + Picture);
  W := Tour.SurfaceWidth - Left;
  H := W * ShotImages[N].PngImage.Height div ShotImages[N].PngImage.Width;
  if H > Room then begin
    H := Room;
    W := H * ShotImages[N].PngImage.Width div ShotImages[N].PngImage.Height;
  end;
  ShotImages[N].SetBounds(Left + (Tour.SurfaceWidth - Left - W) div 2, 0, W, H);
  ShotImages[N].Stretch := True;
end;

function Chosen(const Buttons: array of TNewRadioButton): Integer;
begin
  for Result := 0 to GetArrayLength(Buttons) - 1 do
    if Buttons[Result].Checked then
      Exit;
  Result := 0;
end;

{ An installed Orbit: its version, and what was chosen for it. }
function Installed(var Version, Choices: String): Boolean;
var
  Folder: String;
  Text: AnsiString;
begin
  Folder := ExpandConstant('{autopf}\{#Folder}\');
  Result := FileExists(Folder + 'Orbit.exe') and LoadStringFromFile(Folder + 'setup.json', Text);
  if not Result then
    Exit;
  Choices := String(Text);
  if not RegQueryStringValue(HKA, 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{#UninstallId}_is1', 'DisplayVersion', Version) then
    Version := 'an earlier version';
end;

function Updating: Boolean;
begin
  Result := (Had <> '') and UpdateIt.Checked;
end;

function FromApp: Boolean;
begin
  Result := WizardSilent and (ExpandConstant('{param:update|0}') = '1');
end;

function ShouldSkipPage(PageID: Integer): Boolean;
begin
  Result := False;
  if PageID = UpdatePage.ID then
    Result := Had = ''
  else if (PageID = Tour.ID) or (PageID = VoicePage.ID) or (PageID = AiPage.ID) or (PageID = wpSelectTasks) then
    Result := Updating;
end;

function Language: String;
begin
  case Chosen(Languages) of
    1: Result := 'en';
    2: Result := 'other';
  else
    Result := 'auto';
  end;
end;

function Ai: String;
begin
  case Chosen(Ais) of
    1: Result := 'chatgpt';
    2: Result := 'gemini-cli';
    3: Result := 'gemini';
  else
    Result := 'claude-code';
  end;
end;

procedure Sizes(Sender: TObject);
var
  Mb: Integer;
  Text: String;
begin
  Mb := 868;
  if Language = 'en' then Mb := 671;
  if Language = 'other' then Mb := 250;
  if Natural.Checked then Mb := Mb + 354;
  if Ai = 'claude-code' then Mb := Mb + 300;
  if Ai = 'chatgpt' then Mb := Mb + 170;
  if Mb >= 1000 then
    Text := Format('%d.%d GB', [Mb div 1000, (Mb mod 1000) div 100])
  else
    Text := IntToStr(Mb) + ' MB';
  Text := 'To download: about ' + Text + '. Parts this PC already has are skipped.';
  if VoiceSize = nil then
    Exit; { the pages are still being made }
  VoiceSize.Caption := Text;
  AiSize.Caption := Text;
end;

function AddChoice(Parent: TWizardPage; const Title, Note: String; Top: Integer; Checked: Boolean): TNewRadioButton;
begin
  Result := TNewRadioButton.Create(WizardForm);
  Result.Parent := Parent.Surface;
  Result.SetBounds(0, Top, Parent.SurfaceWidth, ScaleY(21));
  Result.Caption := Title;
  Result.Font.Style := [fsBold];
  Result.Checked := Checked;
  Result.OnClick := @Sizes;
  AddText(Parent.Surface, Note, Top + ScaleY(22), ScaleX(19));
end;

procedure InitializeWizard;
var
  I, Side: Integer;
  Name, Speak, Use, Old, Kokoro: String;
begin
  SetArrayLength(Frames, {#Frames});
  for I := 0 to {#Frames} - 1 do begin
    Name := Format('orb-%.2d.png', [I]);
    ExtractTemporaryFile(Name);
    Frames[I] := TBitmapImage.Create(WizardForm);
    Frames[I].PngImage.LoadFromFile(ExpandConstant('{tmp}\') + Name);
  end;
  Step := 1;
  Frame := 0;

  Page := CreateDownloadPage('Getting your parts', 'Downloading what you chose. Orbit checks every file before it uses it.', nil);
  Page.ShowBaseNameInsteadOfUrl := True;

  Had := '';
  if not Installed(Had, Old) then
    Old := '';
  UpdatePage := CreateCustomPage(wpWelcome, 'Orbit is already on this PC', 'You have ' + Had + '. This setup brings {#Version}.');
  UpdateIt := AddChoice(UpdatePage, 'Update Orbit', 'Keeps your settings, sign-in, memory and choices. Downloads only what is new.', 0, True);
  ChangeIt := AddChoice(UpdatePage, 'Update and change my choices', 'Asks again which languages you speak, which voice and which AI to use.', ScaleY(54), False);

  Tour := CreateCustomPage(UpdatePage.ID, 'What Orbit looks like', 'Pick one to see it.');
  ShotText := AddText(Tour.Surface, '', Tour.SurfaceHeight - ScaleY(40), ScaleX(156));
  ShotText.Height := ScaleY(40);
  AddShot('It listens', 'Say “Orbit” and what you want. The ball moves with your voice, which is turned into text on this PC.', 'tour-listen.png');
  AddShot('It thinks', 'Harder requests go to the AI you choose, with a picture of your screen.', 'tour-think.png');
  AddShot('It answers', 'Orbit talks back, and you can talk over it. Say “stop” or press Esc twice to stop everything.', 'tour-answer.png');
  AddShot('It asks first', 'Before it sends, deletes or pays for something, Orbit asks you.', 'panel-ask.png');
  AddShot('The panel', 'Double tap the ball to type instead, or to open the settings.', 'panel-ready.png');
  ShowShot(0);

  { What was chosen the last time is chosen again. }
  Speak := 'auto';
  if Pos('"language": "en"', Old) > 0 then Speak := 'en';
  if Pos('"language": "other"', Old) > 0 then Speak := 'other';
  Speak := ExpandConstant('{param:speak|' + Speak + '}');
  Kokoro := '1';
  if (Old <> '') and not DirExists(ExpandConstant('{autopf}\{#Folder}\models\kokoro')) then Kokoro := '0';
  VoicePage := CreateCustomPage(Tour.ID, 'How do you speak to it?', 'This picks the speech model. You can change it later in Orbit’s settings.');
  SetArrayLength(Languages, 3);
  Languages[0] := AddChoice(VoicePage, 'Hindi and English', 'Speak either one, or both mixed: Orbit understands and answers in the same language. 868 MB.', 0, (Speak <> 'en') and (Speak <> 'other'));
  Languages[1] := AddChoice(VoicePage, 'English', 'Understood in under a second on most PCs. 671 MB.', ScaleY(54), Speak = 'en');
  Languages[2] := AddChoice(VoicePage, 'Another language', 'Orbit works out which one you speak. Takes a few seconds for each request. 250 MB.', ScaleY(108), Speak = 'other');
  Natural := TNewCheckBox.Create(WizardForm);
  Natural.Parent := VoicePage.Surface;
  Natural.SetBounds(0, ScaleY(170), VoicePage.SurfaceWidth, ScaleY(21));
  Natural.Caption := 'A natural voice for its answers';
  Natural.Font.Style := [fsBold];
  Natural.Checked := ExpandConstant('{param:voice|' + Kokoro + '}') = '1';
  Natural.OnClick := @Sizes;
  AddText(VoicePage.Surface, 'Eight voices that run on this PC. 354 MB. Without it, Orbit uses the voice that comes with Windows.', ScaleY(192), ScaleX(19));
  VoiceSize := AddText(VoicePage.Surface, '', VoicePage.SurfaceHeight - ScaleY(20), 0);

  Use := 'claude';
  if Pos('"ai": "chatgpt"', Old) > 0 then Use := 'chatgpt';
  if Pos('"ai": "gemini-cli"', Old) > 0 then Use := 'gemini-cli';
  if Pos('"ai": "gemini"', Old) > 0 then Use := 'key';
  Use := ExpandConstant('{param:ai|' + Use + '}');
  AiPage := CreateCustomPage(VoicePage.ID, 'Which AI should it use?', 'Orbit helps you connect it after the installation. You can change it later.');
  SetArrayLength(Ais, 4);
  Ais[0] := AddChoice(AiPage, 'Claude', 'Sign in with your own Claude plan. Downloads Claude Code from Anthropic, about 300 MB.', 0, Use = 'claude');
  Ais[1] := AddChoice(AiPage, 'ChatGPT', 'Sign in with your own ChatGPT account. Downloads Codex by OpenAI, 170 MB.', ScaleY(54), Use = 'chatgpt');
  Ais[2] := AddChoice(AiPage, 'Gemini with Google sign-in', 'Uses the official Gemini CLI and your Google account, no API key. Node.js 20 or later is needed.', ScaleY(108), Use = 'gemini-cli');
  Ais[3] := AddChoice(AiPage, 'Gemini API, DeepSeek, OpenRouter, Ollama or another', 'With a key from that service, which you paste into Orbit. Nothing to download.', ScaleY(162), Use = 'key');
  AiSize := AddText(AiPage.Surface, '', AiPage.SurfaceHeight - ScaleY(20), 0);
  Sizes(nil);

  { The turning ball: on the first, the two busy and the last page. }
  Side := WizardForm.WizardBitmapImage.Width;
  AddOrb(WizardForm.WelcomePage, 0, (WizardForm.WelcomePage.Height - Side) div 2, Side);
  AddOrb(WizardForm.FinishedPage, 0, (WizardForm.FinishedPage.Height - Side) div 2, Side);
  WizardForm.WizardBitmapImage.Visible := False;
  WizardForm.WizardBitmapImage2.Visible := False;
  Side := ScaleY(170);
  AddOrb(Page.Surface, (Page.SurfaceWidth - Side) div 2, Page.SurfaceHeight - Side, Side);
  AddOrb(WizardForm.InstallingPage, (Page.SurfaceWidth - Side) div 2, Page.SurfaceHeight - Side, Side);
  if not WizardSilent then
    SetTimer(0, 0, 60, CreateCallback(@Turn));
end;

function NextButtonClick(CurPageID: Integer): Boolean;
var
  Again: Boolean;
begin
  Result := True;
  if CurPageID <> wpReady then
    Exit;
  Page.Clear;
  if Language = 'other' then AddPart('whisper') else AddPart('parakeet');
  if Language = 'auto' then AddPart('hindi');
  AddPart('speaker');
  if Natural.Checked then AddPart('voice');
  if Ai = 'claude-code' then AddPart('claude');
  if Ai = 'chatgpt' then AddPart('codex');
  Page.Show;
  try
    repeat
      Again := False;
      try
        Page.Download; { files that already arrived are kept }
      except
        Log('Download: ' + GetExceptionMessage);
        { Orbit gets its speech model by itself later, has Windows' voice, and its sign-in button fetches the AI's program. }
        case SuppressibleTaskDialogMsgBox('The download did not finish', GetExceptionMessage, mbError, MB_YESNOCANCEL, ['Try again', 'Install now'#13#10'Orbit downloads its speech model when it starts. Run this setup again for anything else.'], 0, IDNO) of
          IDYES: Again := True;
          IDCANCEL: Result := False;
        end;
      end;
    until not Again;
  finally
    Page.Hide;
  end;
end;

function UpdateReadyMemo(Space, NewLine, MemoUserInfoInfo, MemoDirInfo, MemoTypeInfo, MemoComponentsInfo, MemoGroupInfo, MemoTasksInfo: String): String;
var
  Tasks: String;
begin
  Result := 'Speech:' + NewLine + Space + Languages[Chosen(Languages)].Caption + NewLine + NewLine
    + 'AI:' + NewLine + Space + Ais[Chosen(Ais)].Caption + NewLine + NewLine + AiSize.Caption + NewLine + NewLine
    + 'Needed on this PC:' + NewLine + Space + 'Nothing. Python and .NET come with Orbit, in its own folder.';
  Tasks := WizardSelectedTasks(True);
  if Tasks <> '' then begin
    StringChangeEx(Tasks, '","', NewLine + Space, True);
    StringChangeEx(Tasks, '"', '', True);
    Result := Result + NewLine + NewLine + 'Also:' + NewLine + Space + Tasks;
  end;
end;

{ Codex comes as a .tgz, which Windows' own tar unpacks. }
procedure UnpackCodex;
var
  Code: Integer;
  Temp, Dest: String;
begin
  Temp := ExpandConstant('{tmp}\codex');
  Dest := ExpandConstant('{app}\tools\codex');
  if not (ForceDirectories(Temp) and ForceDirectories(Dest)
      and Exec(ExpandConstant('{sys}\tar.exe'), '-xf "' + Temp + '.tgz" -C "' + Temp + '" package/vendor/x86_64-pc-windows-msvc/bin/codex.exe',
        '', SW_HIDE, ewWaitUntilTerminated, Code) and (Code = 0)
      and CopyFile(Temp + '\package\vendor\x86_64-pc-windows-msvc\bin\codex.exe', Dest + '\codex.exe', False)
      and SaveStringToFile(Dest + '\version.txt', CodexHash, False)) then
    SuppressibleMsgBox('Orbit is installed, but the ChatGPT sign-in program could not be unpacked. Orbit''s "Sign in with ChatGPT" button can fetch it.',
      mbInformation, MB_OK, IDOK);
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

{ Python and .NET are part of Orbit. This makes sure that they start on this PC:
  a virus scanner may have taken a file away. }
function PartsWork: String;
var
  Code: Integer;
begin
  Result := '';
  if not (FileExists(ExpandConstant('{app}\coreclr.dll')) and FileExists(ExpandConstant('{app}\hostfxr.dll'))) then
    Result := '.NET'
  else if not Exec(ExpandConstant('{app}\brain\python\python.exe'), '-I -B -c "import orbit.desktop, numpy, onnxruntime, sounddevice"',
      ExpandConstant('{app}'), SW_HIDE, ewWaitUntilTerminated, Code) or (Code <> 0) then
    Result := 'Python';
  if Result = '' then Log('Python and .NET work') else Log(Result + ' does not work');
end;

var
  PartsOk: Boolean;

procedure CheckParts;
var
  Broken: String;
begin
  repeat
    WizardForm.StatusLabel.Caption := 'Checking that Python and .NET work on this PC...';
    Broken := PartsWork;
  until (Broken = '') or (SuppressibleTaskDialogMsgBox(Broken + ' did not start',
      'Orbit brings its own ' + Broken + ', but it does not start on this PC. A virus scanner may have removed a file. Allow Orbit there and check again, or go on and run this setup once more later.',
      mbError, MB_YESNO, ['Check again', 'Go on'], 0, IDNO) <> IDYES);
  PartsOk := Broken = '';
end;

procedure CurPageChanged(CurPageID: Integer);
begin
  if (CurPageID = wpFinished) and PartsOk then
    WizardForm.FinishedLabel.Caption := 'Python and .NET were checked: both work on this PC.' + #13#10#13#10
      + 'Orbit opens as a glass ball at the corner of your screen. It asks you to read a few sentences, so that it knows your voice. Then just say “Hey Orbit”.';
end;

procedure CurStepChanged(CurStep: TSetupStep);
var
  Code: Integer;
  Updates: String;
begin
  if CurStep <> ssPostInstall then
    Exit;
  CheckParts;
  if WizardIsTaskSelected('updates') then Updates := 'true' else Updates := 'false';
  { The app's first start begins with these choices. }
  SaveStringToFile(ExpandConstant('{app}\setup.json'), '{"language": "' + Language + '", "ai": "' + Ai + '", "updates": ' + Updates + '}', False);
  if Fetched('codex.tgz') then
    UnpackCodex;
  if WizardIsTaskSelected('admin') then
    MakeAdminTask
  else
    Exec(ExpandConstant('{sys}\schtasks.exe'), '/delete /f /tn "{#TaskName}"', '', SW_HIDE, ewWaitUntilTerminated, Code);
end;
