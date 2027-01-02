$ErrorActionPreference = 'Stop'
$serial = '127.0.0.1:16384'
adb connect $serial
if ((adb -s $serial get-state) -ne 'device') { throw 'Start MuMu 0 first' }
$server = Join-Path $PSScriptRoot 'v10.cjs'
$listener = Get-NetTCPConnection -State Listen -LocalPort 18092 -ErrorAction SilentlyContinue
if ($listener) {
  $proc = Get-CimInstance Win32_Process -Filter "ProcessId = $($listener[0].OwningProcess)"
  if ($proc.CommandLine -notmatch 'testing[\\/]v10\.cjs') { throw 'Port 18092 is in use' }
} else {
  Start-Process -WindowStyle Hidden -FilePath node.exe -ArgumentList @('"' + $server + '"')
}
adb -s $serial reverse tcp:18092 tcp:18092
adb -s $serial shell am start -n tv.flowlight.android/.MainActivity
