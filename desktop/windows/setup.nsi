; SPDX-License-Identifier: GPL-3.0-or-later
Unicode true
Target amd64-unicode
!include "MUI2.nsh"
!include "WinVer.nsh"
!define RUN "Software\Microsoft\Windows\CurrentVersion\Run"
!define ARP "Software\Microsoft\Windows\CurrentVersion\Uninstall\TinyFlow"
Name "TinyFlow"
OutFile "TinyFlow-Setup.exe"
InstallDir "$LOCALAPPDATA\Programs\TinyFlow"
RequestExecutionLevel user
SetCompressor zlib
ManifestSupportedOS all
VIProductVersion "0.14.0.14"
VIAddVersionKey "ProductName" "TinyFlow"
VIAddVersionKey "FileDescription" "TinyFlow Setup"
VIAddVersionKey "FileVersion" "0.14.0.14"
VIAddVersionKey "ProductVersion" "0.14.0"
VIAddVersionKey "LegalCopyright" "TinyFlow contributors · GPL-3.0-or-later"
!define MUI_ICON "tinyflow.ico"
!define MUI_UNICON "tinyflow.ico"
!define MUI_WELCOMEPAGE_TEXT "Install offline dictation for your Windows account. English is included. Additional languages can be downloaded from the Control Center.$\r$\n$\r$\nTinyFlow starts in the notification area at sign-in. You can turn this off in the Control Center."
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_INSTFILES
!define MUI_FINISHPAGE_RUN "$INSTDIR\TinyFlow.exe"
!define MUI_FINISHPAGE_RUN_TEXT "Open TinyFlow Control Center"
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "English"

!macro CheckClosed
  loop:
  FindWindow $0 "TinyFlowDesktopOwner"
  StrCmp $0 0 ready
  MessageBox MB_RETRYCANCEL|MB_ICONEXCLAMATION "Please quit TinyFlow from its tray menu first." /SD IDCANCEL IDRETRY loop
  Abort
  ready:
!macroend
Function .onInit
  ${IfNot} ${AtLeastBuild} 14393
    MessageBox MB_ICONSTOP "TinyFlow requires Windows 10 version 1607 or later, or Windows 11 (x64)." /SD IDOK
    Abort
  ${EndIf}
  !insertmacro CheckClosed
FunctionEnd
Function un.onInit
  !insertmacro CheckClosed
FunctionEnd
Section "TinyFlow"
  SetShellVarContext current
  SetOutPath "$INSTDIR"
  File "target\x86_64-pc-windows-gnu\release\TinyFlow.exe"
  File /oname=LICENSE.txt "..\..\LICENSE"
  File /oname=TinyASR-LICENSE.txt "..\..\build\tinyasr\LICENSE"
  File "NOTICE.txt"
  File "target\dependency-licenses.txt"
  SetOutPath "$INSTDIR\models"
  File "target\bundle\en-ru-uk.tzf"
  File "target\bundle\silero_vad.onnx"
  File "target\bundle\tinypar.tpar"
  SetOutPath "$INSTDIR"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  CreateShortcut "$SMPROGRAMS\TinyFlow.lnk" "$INSTDIR\TinyFlow.exe"
  ReadRegStr $0 HKCU "${ARP}" "DisplayName"
  ${If} $0 == ""
    WriteRegStr HKCU "${RUN}" "TinyFlow" '"$INSTDIR\TinyFlow.exe" --tray'
  ${EndIf}
  WriteRegStr HKCU "${ARP}" "DisplayName" "TinyFlow"
  WriteRegStr HKCU "${ARP}" "DisplayVersion" "0.14.0"
  WriteRegStr HKCU "${ARP}" "DisplayIcon" "$INSTDIR\TinyFlow.exe"
  WriteRegStr HKCU "${ARP}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "${ARP}" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegDWORD HKCU "${ARP}" "NoModify" 1
  WriteRegDWORD HKCU "${ARP}" "NoRepair" 1
SectionEnd
Section "Uninstall"
  SetShellVarContext current
  DeleteRegValue HKCU "${RUN}" "TinyFlow"
  DeleteRegKey HKCU "${ARP}"
  Delete "$SMPROGRAMS\TinyFlow.lnk"
  Delete "$INSTDIR\models\en-ru-uk.tzf"
  Delete "$INSTDIR\models\silero_vad.onnx"
  Delete "$INSTDIR\models\tinypar.tpar"
  RMDir "$INSTDIR\models"
  Delete "$INSTDIR\TinyFlow.exe"
  Delete "$INSTDIR\LICENSE.txt"
  Delete "$INSTDIR\TinyASR-LICENSE.txt"
  Delete "$INSTDIR\NOTICE.txt"
  Delete "$INSTDIR\dependency-licenses.txt"
  Delete "$INSTDIR\Uninstall.exe"
  RMDir "$INSTDIR"
SectionEnd
