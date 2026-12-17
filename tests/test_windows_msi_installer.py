"""What a Windows user sees after installing the MSI (public #920, #925).

The v0.2.0 MSI had no setup screens and no Start menu entry: it copied files
to a machine-wide folder and added bin\\ to PATH, so to a new user it looked like
nothing happened. The installer now shows the license, its progress and a
last page that names the install folder; Start menu entries start the brain
through a cmd launcher or open the voice check window; and Apps and features
lists Orbit. The CI and release msi jobs install the built MSI,
check all of that and remove it (check-msi.ps1). These tests read the files;
the MSI is built and installed on Windows in CI.
"""

import re
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PKG = ROOT / "clients/windows/packaging"
WXS_TEXT = (PKG / "Orbit.wxs").read_text(encoding="utf-8")
SCRIPT = (PKG / "build-msi.ps1").read_text(encoding="utf-8")
START = (PKG / "orbit.cmd").read_text(encoding="utf-8")
CHECK = (PKG / "check-msi.ps1").read_text(encoding="utf-8")
VOICE_PROJECT = (ROOT / "clients/windows/voice-ui/OrbitVoiceTest.csproj").read_text(encoding="utf-8")
WORKFLOWS = {
    name: (ROOT / ".github/workflows" / name).read_text(encoding="utf-8") for name in ("ci.yml", "release.yml")
}
W = "{http://wixtoolset.org/schemas/v4/wxs}"
UI = "{http://wixtoolset.org/schemas/v4/wxs/ui}"


def wxs() -> ET.Element:
    return ET.fromstring(WXS_TEXT)


def test_the_package_keeps_its_identity():
    pkg = wxs().find(f"{W}Package")
    # A distinct identity lets the Orbit fork coexist with Orbit.
    assert pkg.get("UpgradeCode") == "8D6C5AB6-8F37-48D5-A26A-382165881EF5"
    assert pkg.get("Scope") == "perUser" and pkg.get("Name") == pkg.get("Manufacturer") == "Orbit"
    assert pkg.find(f"{W}MajorUpgrade") is not None
    icon = pkg.find(f"{W}Icon")
    assert icon.get("Id") == "OrbitAppIcon" and icon.get("SourceFile") == "$(var.OrbitIcon)"


def test_a_start_menu_entry_runs_the_launcher():
    pkg = wxs().find(f"{W}Package")
    menu = [d for d in pkg.findall(f"{W}StandardDirectory") if d.get("Id") == "ProgramMenuFolder"]
    assert len(menu) == 1
    comp = next(
        comp
        for comp in menu[0].findall(f"{W}Component")
        if any(link.get("Name") == "Orbit" for link in comp.findall(f"{W}Shortcut"))
    )
    (link,) = comp.findall(f"{W}Shortcut")
    assert link.get("Name") == "Orbit" and link.get("Target") == "[INSTALLFOLDER]orbit.cmd"
    assert link.get("Icon") == "OrbitAppIcon"
    assert link.get("WorkingDirectory") == "INSTALLFOLDER"
    key = comp.find(f"{W}RegistryValue")
    assert key.get("KeyPath") == "yes" and key.get("Root") == "HKCU"  # ICE43
    feature = pkg.find(f"{W}Feature")
    assert comp.get("Id") in {r.get("Id") for r in feature.findall(f"{W}ComponentRef")}


def test_a_start_menu_voice_check_opens_the_gui():
    pkg = wxs().find(f"{W}Package")
    menu = next(d for d in pkg.findall(f"{W}StandardDirectory") if d.get("Id") == "ProgramMenuFolder")
    comp = next(
        comp
        for comp in menu.findall(f"{W}Component")
        if any(link.get("Name") == "Orbit Voice Check" for link in comp.findall(f"{W}Shortcut"))
    )
    (link,) = comp.findall(f"{W}Shortcut")
    assert link.get("Name") == "Orbit Voice Check"
    assert link.get("Target") == "[INSTALLFOLDER]bin\\OrbitVoiceTest.exe"
    assert link.get("Icon") == "OrbitAppIcon"
    key = comp.find(f"{W}RegistryValue")
    assert key.get("KeyPath") == "yes" and key.get("Root") == "HKCU"
    feature = pkg.find(f"{W}Feature")
    assert comp.get("Id") in {r.get("Id") for r in feature.findall(f"{W}ComponentRef")}


def test_the_installer_has_pages_and_says_where_orbit_went():
    pkg = wxs().find(f"{W}Package")
    assert pkg.find(f"{UI}WixUI").get("Id") == "WixUI_Minimal"
    rtf = [v for v in pkg.findall(f"{W}WixVariable") if v.get("Id") == "WixUILicenseRtf"]
    assert rtf and rtf[0].get("Value") == "$(var.LicenseRtf)"
    (last,) = [p for p in pkg.findall(f"{W}SetProperty") if p.get("Id") == "WIXUI_EXITDIALOGOPTIONALTEXT"]
    # Set at run time in the UI sequence, so [INSTALLFOLDER] is the real folder.
    assert last.get("Sequence") == "ui" and last.get("After") == "CostFinalize"
    assert "[INSTALLFOLDER]" in last.get("Value") and "Start menu" in last.get("Value")
    assert len(last.get("Value")) <= 120, "the last page has room for about three short lines"


def test_apps_and_features_lists_it_with_links_and_no_modify():
    pkg = wxs().find(f"{W}Package")
    props = {p.get("Id"): p.get("Value") for p in pkg.findall(f"{W}Property")}
    assert props["ARPURLINFOABOUT"].startswith("https://github.com/")
    assert props["ARPHELPLINK"].startswith("https://github.com/")
    assert props["ARPPRODUCTICON"] == "OrbitAppIcon"
    # No Modify button: WixUI_Minimal sets ARPNOMODIFY=1 (and so must not be
    # set here, see below); check-msi.ps1 sees the result on Windows.
    assert pkg.find(f"{UI}WixUI").get("Id") == "WixUI_Minimal"
    assert "ARPNOMODIFY" in WIXUI_MINIMAL_502["Property"]


def test_install_check_finds_the_apps_entry_in_either_registry_hive():
    assert r'"HKCU:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*"' in CHECK
    assert r'"HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*"' in CHECK


# What <ui:WixUI Id="WixUI_Minimal"/> links in from the WiX 5.0.2 UI extension
# (wixtoolset/wix tag v5.0.2, src/ext/UI/wixlib: WixUI_Minimal.wxs, Common.wxs,
# Common_Platform.wxi for x64, and the dialogs they reference). A symbol defined
# both there and in Orbit.wxs fails the link: public msi job on 3008523,
# "WIX0091: Duplicate Property with identifier ARPNOMODIFY". Taken from the
# sources by following UIRef, DialogRef, Publish and Show references; update it
# when build-msi.ps1 moves to another WiX version.
WIXUI_MINIMAL_VERSION = "5.0.2"
WIXUI_MINIMAL_502 = {
    "Property": {
        "ARPNOMODIFY",
        "BURNMSIMODIFY",
        "BURNMSIREPAIR",
        "BURNMSIUNINSTALL",
        "DefaultUIFont",
        "ErrorDialog",
        "WixUIRMOption",
    },
    "Dialog": {
        "CancelDlg",
        "ErrorDlg",
        "ExitDialog",
        "FatalError",
        "FilesInUse",
        "MaintenanceTypeDlg",
        "MaintenanceWelcomeDlg",
        "MsiRMFilesInUse",
        "OutOfDiskDlg",
        "OutOfRbDiskDlg",
        "PrepareDlg",
        "ProgressDlg",
        "ResumeDlg",
        "UserExit",
        "VerifyReadyDlg",
        "WaitForCostingDlg",
        "WelcomeDlg",
        "WelcomeEulaDlg",
    },
    "TextStyle": {"WixUI_Font_Bigger", "WixUI_Font_Normal", "WixUI_Font_Title"},
    "Binary": {
        "WixUI_Bmp_Banner",
        "WixUI_Bmp_Dialog",
        "WixUI_Bmp_New",
        "WixUI_Bmp_Up",
        "WixUI_Ico_Exclam",
        "WixUI_Ico_Info",
        "WixUiCa_X64",
    },
    "CustomAction": {"WixUIPrintEula_X64"},
    "UI": {"WixUI_Common", "WixUI_Minimal", "WixUI_Minimal_X64"},
}


def test_orbit_wxs_defines_nothing_wixui_minimal_defines():
    assert f'[string] $WixVersion = "{WIXUI_MINIMAL_VERSION}"' in SCRIPT, "re-read the UI wixlib for the new WiX"
    ours = {kind: set() for kind in WIXUI_MINIMAL_502}
    for el in wxs().iter():
        kind = el.tag.removeprefix(W)
        if kind in ours and el.get("Id"):
            ours[kind].add(el.get("Id").split()[-1])
    # SetProperty is a custom action named Set<Id>; the property it sets is not defined.
    clashes = {kind: ours[kind] & WIXUI_MINIMAL_502[kind] for kind in ours}
    assert not any(clashes.values()), clashes
    assert ours["Property"] == {"ARPURLINFOABOUT", "ARPHELPLINK", "ARPPRODUCTICON"}, "the check sees our properties"


def test_the_build_pins_the_ui_extension_and_passes_the_license():
    assert '$UiExt = "WixToolset.UI.wixext/$WixVersion"' in SCRIPT
    assert "& $Wix extension add $UiExt" in SCRIPT and "-ext $UiExt" in SCRIPT
    assert '-d "LicenseRtf=$LicenseRtf"' in SCRIPT
    assert "{\\rtf1\\ansi" in SCRIPT and ".Replace('{', '\\{').Replace('}', '\\}')" in SCRIPT


def test_build_publishes_the_voice_check_window():
    copied = re.findall(r"Copy-Item -LiteralPath \(Join-Path [^)]*\"([^\"]+\.exe)\"\)", SCRIPT)
    assert copied == ["clients\\target\\release\\orbit-windows.exe"]
    assert "voice-ui\\OrbitVoiceTest.csproj" in SCRIPT
    assert "dotnet publish" in SCRIPT and "--self-contained true" in SCRIPT
    assert "-p:PublishSingleFile=true" in SCRIPT
    assert "-p:DebugType=None" in SCRIPT and "-p:DebugSymbols=false" in SCRIPT
    assert '$PathMap = "-p:PathMap=$Root=orbit"' in SCRIPT
    assert 'foreach ($Launcher in @("orbit.cmd", "orbit-brain.cmd", "bin\\orbit-brain.cmd"))' in SCRIPT
    assert '($Text -replace "`r?`n", "`r`n")' in SCRIPT, "launchers are written with CRLF"


def test_voice_check_uses_the_orbit_logo():
    assert "<ApplicationIcon>orbit.ico</ApplicationIcon>" in VOICE_PROJECT
    assert 'LogicalName="OrbitVoiceTest.orbit-logo.png"' in VOICE_PROJECT
    assert (ROOT / "clients/windows/voice-ui/orbit-logo.svg").is_file()
    assert (ROOT / "clients/windows/voice-ui/orbit-logo.png").is_file()
    assert (ROOT / "clients/windows/voice-ui/orbit.ico").is_file()
    assert '$OrbitIcon = Join-Path $Root "clients\\windows\\voice-ui\\orbit.ico"' in SCRIPT
    assert '-d "OrbitIcon=$OrbitIcon"' in SCRIPT


def test_orbit_brain_cmd_works_by_name_from_path():
    """Public #1105: in a new CMD window, `orbit-brain.cmd` was "not
    recognized". The installer puts only bin\\ on PATH, and the brain launcher
    sits one folder up. bin\\orbit-brain.cmd runs it, and the install check
    finds both commands on the new PATH and starts the brain by name."""
    envs = [e for e in wxs().iter(f"{W}Environment") if e.get("Name") == "PATH"]
    assert [e.get("Value") for e in envs] == ["[INSTALLFOLDER]bin"], "PATH gets bin\\ and nothing else"
    # The user's PATH, taken away on uninstall (public #1131).
    assert envs[0].get("System") == "no" and envs[0].get("Permanent") == "no"
    shim = (PKG / "bin" / "orbit-brain.cmd").read_text(encoding="utf-8")
    assert shim.isascii()
    code = [ln.strip() for ln in shim.splitlines() if ln.strip() and not ln.strip().lower().startswith("rem")]
    # The real launcher, one folder up, with every argument (--port and the like).
    assert code == ["@echo off", '"%~dp0..\\orbit-brain.cmd" %*']
    brain = (PKG / "orbit-brain.cmd").read_text(encoding="utf-8")
    assert '"%~dp0brain\\python\\python.exe" -I -B -m' in brain, (
        "resolves from its own folder, wherever it is called from"
    )
    for needle in (
        '"bin\\orbit-brain.cmd"',
        '[Environment]::GetEnvironmentVariable("Path", "User")',
        "& where.exe $Name",
        '@("orbit-brain.cmd", "orbit-windows.exe")',
        'cmd.exe /d /c "orbit-brain.cmd --help"',
        "$env:Path = $OldPath",
        # Public #1131: bin\ is on the user's PATH and gone after uninstall;
        # by name, from a folder with no launcher, the installed copy answers.
        "user PATH is missing $BinDir",
        "user PATH still has $BinDir after uninstall",
        "Push-Location -LiteralPath $env:TEMP",
        "Pop-Location",
        "$Want = Join-Path $BinDir $Name",
    ):
        assert needle in CHECK, needle


def test_the_launcher_starts_the_brain_once_and_runs_tasks_in_dry_run():
    assert START.isascii()
    lines = [ln.strip() for ln in START.splitlines() if not ln.strip().lower().startswith(("rem", "echo"))]
    body = "\n".join(lines)
    # Start the brain only when no brain answers the connection check. The
    # check runs on fake backends: no input hooks, no screen frame, and no
    # sharing notice the user would never see (output goes to nul).
    assert '"%CLIENT%" --fake >nul 2>&1\nif not errorlevel 1 goto ready' in body
    assert '"%CLIENT%" --fake >nul 2>&1 && goto ready' in body
    probes = re.findall(r'"%CLIENT%"[^\n]*>nul', body)
    assert len(probes) == 2 and all("--fake" in p for p in probes), probes
    # Says plainly, before anything, that the Windows preview does not act yet.
    notice = START.index("It does not click or type yet.")
    assert notice < START.index('"%CLIENT%"') and "plans each task and shows what it would do" in START
    assert 'start "Orbit brain" /min "%HERE%orbit-brain.cmd"' in body
    # A typed task stays text: delayed expansion, quotes dropped, one argument.
    assert "setlocal EnableDelayedExpansion" in body and 'set "TASK=!TASK:"=!"' in body
    assert '"!CLIENT!" --text "!TASK!"' in body
    assert "--mode" not in body, "the Start menu entry runs in the client's default mode, dry-run"


def test_ci_and_release_install_check_and_remove_the_msi():
    for name, text in WORKFLOWS.items():
        job = re.search(r"(?ms)^  msi:\n(.*?)(?=^  [\w-]+:\n|\Z)", text).group(1)
        assert job.index("build-msi.ps1") < job.index("check-msi.ps1"), name
    for needle in (
        'DisplayName -ceq "Orbit"',
        "Start Menu\\Programs\\Orbit.lnk",
        "Start Menu\\Programs\\Orbit Voice Check.lnk",
        'Join-Path $InstallDir "orbit.cmd"',
        "bin\\OrbitVoiceTest.exe",
        "$VoiceShortcut",
        "/qn",
        "/l*v",
        "-notin @(0, 3010, 1641)",
        "still lists Orbit after uninstall",
        "is still there after uninstall",
        "import orbit.cli, sounddevice, pywintypes, win32api, win32con, win32job, mcp.os.win32.utilities",
    ):
        assert needle in CHECK, needle


def test_only_what_the_brain_runs_is_shipped():
    for name in ('"setuptools"', '"_distutils_hack"', '"distutils-precedence.pth"', '"pythonwin"', '"win32comext"'):
        assert name in SCRIPT, name
    assert '$Win32Keep = @("win32api.pyd", "win32job.pyd", "_win32sysloader.pyd")' in SCRIPT
    # The build proves the pruned pywin32 still loads what mcp imports.
    assert "import pywintypes, win32api, win32con, win32job, mcp.os.win32.utilities" in SCRIPT
    prune = SCRIPT.index("$Win32Keep")
    assert prune < SCRIPT.index("import pywintypes, win32api") and prune < SCRIPT.index("-m compileall")


def test_mcp_needs_no_more_of_pywin32_than_is_kept():
    import mcp

    utilities = Path(mcp.__file__).parent / "os" / "win32" / "utilities.py"
    imported = set(re.findall(r"^\s*import (\w+)", utilities.read_text(encoding="utf-8"), re.M))
    pywin32 = {m for m in imported if m.startswith(("win32", "pywin", "pythoncom"))}
    assert pywin32 == {"pywintypes", "win32api", "win32con", "win32job"}


def test_the_lock_tool_reads_and_writes_utf8():
    # The Windows build runs check-lock and check-report, where the default
    # encoding is the ANSI code page.
    tool = (ROOT / "scripts/dmg_brain.py").read_text(encoding="utf-8")
    calls = re.findall(r"\.(?:read|write)_text\((.*)", tool)
    assert len(calls) >= 8
    for call in calls:
        assert 'encoding="utf-8"' in call, call
