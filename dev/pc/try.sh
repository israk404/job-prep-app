#!/bin/bash
# Runs the PC script of the strong lock against a pretend phone (the file adb beside this one). Needs PowerShell for Linux:
#   PWSH=/path/to/pwsh dev/pc/try.sh start|remove [state...]
# States: slow (the phone is connected late), clones, accounts, hard (Android refuses three times), usbblock, old (Android 11), no-app, app=600, owner=com.israk.jobprep.lock/.AdminReceiver, stuck, stuck2
set -u
HERE=$(cd "$(dirname "$0")" && pwd); S=$(mktemp -d); T=$(mktemp -d); W=$1; shift
echo 700 > "$S/app"
for f in "$@"; do case "$f" in no-app) rm "$S/app" ;; app=*) echo "${f#app=}" > "$S/app" ;; owner=*) echo "${f#owner=}" > "$S/owner"; touch "$S/lock" ;; *) touch "$S/$f" ;; esac; done
cp "$HERE/../../lock/pc/strong-lock.ps1" "$T/"; echo x > "$T/JobPrepLock.apk"
printf '\n%.0s' $(seq 30) | POWERSHELL_TELEMETRY_OPTOUT=1 FAKE=$S PATH=$HERE:$PATH DOTNET_SYSTEM_GLOBALIZATION_INVARIANT=1 timeout 60 "${PWSH:-pwsh}" -NoProfile -File "$T/strong-lock.ps1" "$W" 2>&1 | sed 's/\x1b\[[0-9;?]*[a-zA-Z]//g'
echo "exit ${PIPESTATUS[1]}"; echo "--- what the phone was told:"; grep -vE '^devices|^version|dumpsys (package|account|device_policy)|list-owners|list users' "$S/log"
