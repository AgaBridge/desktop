Target amd64-unicode
Unicode true
!include "MUI2.nsh"

!define APP_NAME "AgaBridge"
!define APP_VERSION "0.1.3"
!define APP_PUBLISHER "AgaBridge"
!define UNINST_KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\${APP_NAME}"

Name "${APP_NAME} ${APP_VERSION}"
OutFile "${OUT_EXE}"
InstallDir "$LOCALAPPDATA\${APP_NAME}"
InstallDirRegKey HKCU "${UNINST_KEY}" "InstallLocation"
RequestExecutionLevel user
SetCompressor /SOLID lzma

!define MUI_ICON "${ICON_FILE}"
!define MUI_UNICON "${ICON_FILE}"
!define MUI_ABORTWARNING
!define MUI_FINISHPAGE_RUN
!define MUI_FINISHPAGE_RUN_FUNCTION LaunchApp
!define MUI_FINISHPAGE_RUN_TEXT "${APP_NAME} uygulamasını şimdi başlat"

Function LaunchApp
    Exec 'wscript.exe "$INSTDIR\AgaBridge.vbs"'
FunctionEnd

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH

!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES

!insertmacro MUI_LANGUAGE "Turkish"

Section "AgaBridge" SecMain
    SetOutPath "$INSTDIR"
    File /r "${STAGE_DIR}\*.*"

    CreateDirectory "$SMPROGRAMS\${APP_NAME}"
    CreateShortcut "$SMPROGRAMS\${APP_NAME}\${APP_NAME}.lnk" "wscript.exe" '"$INSTDIR\AgaBridge.vbs"' "$INSTDIR\agabridge.ico" 0
    CreateShortcut "$SMPROGRAMS\${APP_NAME}\${APP_NAME} Kaldır.lnk" "$INSTDIR\Uninstall.exe" "" "$INSTDIR\agabridge.ico" 0
    CreateShortcut "$DESKTOP\${APP_NAME}.lnk" "wscript.exe" '"$INSTDIR\AgaBridge.vbs"' "$INSTDIR\agabridge.ico" 0

    WriteUninstaller "$INSTDIR\Uninstall.exe"

    WriteRegStr HKCU "${UNINST_KEY}" "DisplayName" "${APP_NAME}"
    WriteRegStr HKCU "${UNINST_KEY}" "DisplayVersion" "${APP_VERSION}"
    WriteRegStr HKCU "${UNINST_KEY}" "Publisher" "${APP_PUBLISHER}"
    WriteRegStr HKCU "${UNINST_KEY}" "InstallLocation" "$INSTDIR"
    WriteRegStr HKCU "${UNINST_KEY}" "DisplayIcon" "$INSTDIR\agabridge.ico"
    WriteRegStr HKCU "${UNINST_KEY}" "UninstallString" '"$INSTDIR\Uninstall.exe"'
    WriteRegDWORD HKCU "${UNINST_KEY}" "NoModify" 1
    WriteRegDWORD HKCU "${UNINST_KEY}" "NoRepair" 1
SectionEnd

Section "Uninstall"
    Delete "$DESKTOP\${APP_NAME}.lnk"
    Delete "$SMPROGRAMS\${APP_NAME}\${APP_NAME}.lnk"
    Delete "$SMPROGRAMS\${APP_NAME}\${APP_NAME} Kaldır.lnk"
    RMDir "$SMPROGRAMS\${APP_NAME}"
    Delete "$APPDATA\Microsoft\Windows\Start Menu\Programs\Startup\AgaBridgeService.vbs"
    DeleteRegValue HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "AgaBridge"

    RMDir /r "$INSTDIR\assets"
    RMDir /r "$INSTDIR\bin"
    RMDir /r "$INSTDIR\lib"
    RMDir /r "$INSTDIR\scripts"
    Delete "$INSTDIR\AgaBridge.vbs"
    Delete "$INSTDIR\agabridge.ico"
    Delete "$INSTDIR\Uninstall.exe"
    RMDir "$INSTDIR"

    DeleteRegKey HKCU "${UNINST_KEY}"
SectionEnd
