; Tauri NSIS hooks. The installer is per-machine and elevated, so it can add the firewall rule.
; Inbound allow for Kon.exe on the Private profile only (home Wi-Fi). Public networks stay blocked.
; Scoped to our exe, so it covers the Wi-Fi TCP listener and the mDNS (UDP 5353) replies.
; The app checks this rule (crates/core/src/firewall.rs) and offers the same fix if it is missing.
!macro NSIS_HOOK_POSTINSTALL
  nsExec::Exec 'netsh advfirewall firewall delete rule name="Kon" program="$INSTDIR\Kon.exe"'
  nsExec::Exec 'netsh advfirewall firewall add rule name="Kon" description="Kon phone link over Wi-Fi (LAN)" dir=in action=allow program="$INSTDIR\Kon.exe" profile=private enable=yes'
!macroend

!macro NSIS_HOOK_PREUNINSTALL
  nsExec::Exec 'netsh advfirewall firewall delete rule name="Kon" program="$INSTDIR\Kon.exe"'
!macroend
