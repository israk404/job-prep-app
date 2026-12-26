# Sets up the strong lock of Job Prep on the phone, or removes it. The two .bat files start this.
# Written for the PowerShell that is part of Windows 10 and 11. Only plain letters, because old consoles spoil others.
param([string]$What = 'start')

$Here = Split-Path -Parent $MyInvocation.MyCommand.Path
$Main = 'com.israk.jobprep'
$Lock = 'com.israk.jobprep.lock'
$Names = @{
  'com.google' = 'Google'; 'com.google.work' = 'Google'; 'com.whatsapp' = 'WhatsApp'; 'com.whatsapp.w4b' = 'WhatsApp Business'; 'com.facebook.auth.login' = 'Facebook'; 'com.facebook.lite' = 'Facebook Lite'
  'com.facebook.messenger' = 'Messenger'; 'www.instagram.com' = 'Instagram'; 'com.instagram.android' = 'Instagram'; 'org.telegram.messenger' = 'Telegram'; 'com.truecaller.account' = 'Truecaller'
  'com.heytap.usercenter' = 'realme (HeyTap)'; 'com.oppo.usercenter' = 'realme (HeyTap)'; 'com.realme.usercenter' = 'realme'; 'com.microsoft.workaccount' = 'Microsoft'; 'com.microsoft.skydrive' = 'OneDrive'
  'com.twitter.android.auth.login' = 'X (Twitter)'; 'com.linkedin.android' = 'LinkedIn'; 'com.viber.voip' = 'Viber'; 'com.imo.android.imoim' = 'imo'; 'com.zhiliaoapp.musically' = 'TikTok'; 'com.snapchat.android' = 'Snapchat'
}

function Say($text, $color) { if (-not $color) { $color = 'Gray' }; Write-Host $text -ForegroundColor $color }
function Step($text) { Write-Host ''; Write-Host $text -ForegroundColor Cyan }
function Again($text) { if (-not $text) { $text = 'When it is done, press Enter here' }; [void](Read-Host "  $text") }
function Stop-Here($text) { Write-Host ''; Write-Host $text -ForegroundColor Yellow; Write-Host ''; exit 1 }

# Runs adb and gives back everything it said, good or bad.
function Phone {
  $ErrorActionPreference = 'Continue'
  $said = & $script:Tool $args 2>&1 | ForEach-Object { "$_".TrimEnd() }
  return ($said -join "`n")
}

# The small program from Google that talks with phones. It is downloaded once if this PC does not have it.
function Find-Tool {
  $places = @((Join-Path (Join-Path $Here 'platform-tools') 'adb.exe'), 'C:\platform-tools\adb.exe', 'C:\adb\adb.exe')
  if ($env:LOCALAPPDATA) { $places += (Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe') }
  foreach ($p in $places) { if (Test-Path $p) { return $p } }
  $found = Get-Command 'adb' -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($found) { return $found.Source }
  Step 'This PC needs a small program from Google (platform-tools, about 8 MB). I download it now.'
  try {
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    $zip = Join-Path $Here 'platform-tools.zip'
    $ProgressPreference = 'SilentlyContinue'
    Invoke-WebRequest -UseBasicParsing -Uri 'https://dl.google.com/android/repository/platform-tools-latest-windows.zip' -OutFile $zip
    Expand-Archive -Path $zip -DestinationPath $Here -Force
    Remove-Item $zip
  } catch { Stop-Here "The download did not work. Check the internet of this PC and try again.`n$_" }
  return $places[0]
}

function Wait-Phone {
  $told = ''
  while ($true) {
    $lines = @((Phone devices) -split "`n" | Where-Object { $_ -match "\t" })
    $ready = @($lines | Where-Object { $_ -match "\tdevice\s*$" })
    if ($ready.Count -eq 1 -and $lines.Count -eq 1) { Say '  Your phone is connected.' 'Green'; return }
    if ($lines.Count -gt 1) { $now = 'many' } elseif ($lines.Count -eq 1) { $now = 'ask' } else { $now = 'none' }
    if ($now -ne $told) {
      if ($now -eq 'many') { Say '  More than one phone is connected. Leave only yours.' 'Yellow' }
      if ($now -eq 'ask') { Say '  Look at your phone. It asks "Allow USB debugging?" Tick "Always allow" and tap Allow.' 'Yellow' }
      if ($now -eq 'none') {
        Say '  Connect the phone with a USB cable. On the phone choose "File transfer".'
        Say '  If nothing happens, USB debugging is still off:'
        Say '    1. Settings, About device, Version: tap "Build number" 7 times.'
        Say '    2. Settings, Additional settings (or System), Developer options: switch on "USB debugging".'
        Say '  I wait here ...'
      }
      $told = $now
    }
    Start-Sleep -Seconds 2
  }
}

# The app that guards this phone now, or nothing.
function Get-Owner {
  $a = Phone shell dpm list-owners
  if ($a -match 'admin=([\w.]+)/\S*\s*,?\s*DeviceOwner') { return $Matches[1] }
  $b = Phone shell dumpsys device_policy
  if ($b -match 'Device Owner:[\s\S]{0,120}?ComponentInfo\{([\w.]+)/') { return $Matches[1] }
  return ''
}

# Android allows a guard only while the phone has one user and no account.
function Wait-OneUser {
  while ($true) {
    $more = @([regex]::Matches((Phone shell pm list users), 'UserInfo\{(\d+):([^:}]*)') | Where-Object { $_.Groups[1].Value -ne '0' })
    if ($more.Count -eq 0) { Say '  Only one user and no cloned apps. Good.' 'Green'; return }
    Say ('  The phone still has a second user: ' + (($more | ForEach-Object { $_.Groups[2].Value + ' (' + $_.Groups[1].Value + ')' }) -join ', ')) 'Yellow'
    Say '  Number 999 means cloned apps: Settings, Apps, App cloner. Switch every app off there.'
    Say '  Any other number: Settings, Users & accounts, Multiple users. Delete it there.'
    Again
  }
}

function Wait-NoAccounts {
  while ($true) {
    $all = @([regex]::Matches((Phone shell dumpsys account), 'Account \{name=(.*?), type=([^}]+)\}') | ForEach-Object { $_.Groups[2].Value } | Select-Object -Unique)
    if ($all.Count -eq 0) { Say '  No account is left on the phone. Good.' 'Green'; return }
    Say ('  These accounts are still on the phone: ' + (($all | ForEach-Object { if ($Names.ContainsKey($_)) { $Names[$_] } else { $_ } } | Select-Object -Unique) -join ', ')) 'Yellow'
    Say '  On the phone: Settings, Users & accounts. Tap each one and choose "Remove account".'
    if ($all -match 'whatsapp') { Say '  WhatsApp: first save your chats (WhatsApp, Settings, Chats, Chat backup). Do not open WhatsApp again before this is done.' }
    Say '  Your photos and files stay. In a few minutes you sign in again.'
    Again
  }
}

function Start-Lock {
  $apk = Join-Path $Here 'JobPrepLock.apk'
  Step 'Step 2: Job Prep on the phone'
  $about = Phone shell dumpsys package $Main
  if ($about -notmatch 'versionCode=(\d+)') { Stop-Here 'Job Prep is not on this phone. Install it first, then open this again.' }
  if ([int]$Matches[1] -lt 700) { Stop-Here 'Your Job Prep is too old. Install version 0.7 or newer first, then open this again.' }
  Say '  Found.' 'Green'
  $owner = Get-Owner; $had = $owner
  if ($owner -and $owner -ne $Lock) { Stop-Here "Another app already guards this phone: $owner. Android allows only one." }
  if (-not $owner) {
    Step 'Step 3: cloned apps and second users'
    Wait-OneUser
    Step 'Step 4: accounts (only for a few minutes)'
    Wait-NoAccounts
  }
  Step 'Step 5: install the small lock app'
  while ($true) {
    $r = Phone install -r $apk
    if ($r -match 'Success') { Say '  Installed.' 'Green'; break }
    Say "  The phone did not take it:`n$r" 'Yellow'
    Say '  Look at the phone. It may ask for your permission. In Developer options there may also be a switch "Install via USB".'
    Again 'Press Enter to try again'
  }
  while (-not $owner) {
    $r = Phone shell dpm set-device-owner "$Lock/.AdminReceiver"
    if ($r -match 'Success') { break }
    if ($r -match 'accounts on the device') { Say '  An account came back.' 'Yellow'; Wait-NoAccounts; continue }
    if ($r -match 'users on the device') { Wait-OneUser; continue }
    if ($r -match 'MANAGE_DEVICE_ADMINS|SecurityException') {
      Say '  The phone does not allow this yet. Settings, Additional settings, Developer options, near the end:' 'Yellow'
      Say '  switch on "Disable permission monitoring". Then restart the phone and connect it again.' 'Yellow'
      Again; Wait-Phone; continue
    }
    Say "  The phone answered:`n$r" 'Yellow'
    Say '  Take a photo of this window and send it to Claude.'
    Again 'Press Enter to try again, or close this window'
  }
  Step 'Step 6: permissions for Job Prep'
  [void](Phone shell appops set $Main GET_USAGE_STATS allow)
  [void](Phone shell appops set $Main SYSTEM_ALERT_WINDOW allow)
  [void](Phone shell pm grant $Main android.permission.POST_NOTIFICATIONS)
  foreach ($app in $Main, $Lock) { [void](Phone shell dumpsys deviceidle whitelist "+$app") }
  if ((Get-Owner) -ne $Lock) { Stop-Here 'The phone did not keep the setting. Open this again. If it happens twice, tell Claude.' }
  Say '  Done.' 'Green'
  if ($had) { Step 'The small lock app is up to date. The lock itself did not change.'; return }
  Step 'The strong lock is ready, but still OFF.'
  Say '  1. Sign in to Google and your other accounts again.'
  Say '  2. Open Job Prep, Rules, Strong lock, and start it there. The first time it lasts one day.'
  Say '  3. You can switch Developer options off again. bKash and bank apps often want that.'
  Say '  To remove it at any time, open REMOVE strong lock on this PC.'
}

function Remove-Lock {
  Step 'Step 2: free the phone'
  $owner = Get-Owner
  if ($owner -eq $Lock) {
    [void](Phone shell am broadcast -n "$Lock/.FreeReceiver" -a "$Lock.FREE")
    Start-Sleep -Seconds 2
    if ((Get-Owner) -eq $Lock) { [void](Phone shell dpm remove-active-admin "$Lock/.AdminReceiver") }
    if ((Get-Owner) -eq $Lock) { Stop-Here 'The phone did not let go. Open Job Prep Lock on the phone and tap "Switch off", or tell Claude what this window shows.' }
  } elseif ($owner) { Say "  Another app guards this phone: $owner. I leave it alone." 'Yellow' }
  Say '  Free. Nothing is locked any more.' 'Green'
  if ((Phone shell pm path $Lock) -match 'package:') { [void](Phone uninstall $Lock); Say '  The small lock app is removed.' 'Green' }
  Step 'Done. Job Prep, your questions and your progress are still on the phone.'
}

Step 'Step 1: connect the phone'
$script:Tool = Find-Tool
if ((Phone version) -notmatch 'Android Debug Bridge') { Stop-Here "The program that talks with the phone does not start: $script:Tool" }
Wait-Phone
if ($What -eq 'remove') { Remove-Lock } else { Start-Lock }
Write-Host ''
