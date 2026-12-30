# Starts the emulator that the engine runs in for the laptop checks, on this laptop's AMD chip: its programs work in
# groups of 64, like the phone's. With -App the whole of Android runs, to try Antar itself; without it only the part that
# the checks need, which leaves more memory. Stop it with: adb -s emulator-5554 emu kill (always before a Gradle build).
# With -Phone it is another one: Android 17, which also runs files made for the phone's processor, by translating them. It
# is made at its first start and can be deleted at any time (avdmanager delete avd -n Antar_Check). It gives no root.
param([switch]$App, [switch]$Phone, [int]$Memory = 0)
. "$PSScriptRoot\..\..\..\tools\env.ps1"
$env:ANDROID_EMU_VK_SELECT_GPU = 'AMD'
$name = 'KD_LowEnd_Phone'
if ($Phone) {
    $name = 'Antar_Check'
    if (-not (Test-Path "$env:USERPROFILE\.android\avd\$name.ini")) {
        'no' | & "$env:ANDROID_HOME\cmdline-tools\latest\bin\avdmanager.bat" create avd -n $name -k 'system-images;android-37.0;google_apis_playstore_ps16k;x86_64' -d pixel_10_pro | Out-Null
    }
}
if (-not $Memory) { $Memory = if ($Phone) { 4096 } else { 2048 } }
$options = '-avd', $name, '-gpu', 'host', '-no-window', '-no-snapshot', '-no-audio', '-no-boot-anim', '-cores', '6', '-memory', "$Memory"
$emulator = Start-Process "$env:ANDROID_HOME\emulator\emulator.exe" $options -PassThru -WindowStyle Hidden
"Started, process $($emulator.Id)"
adb -s emulator-5554 wait-for-device
while ((adb -s emulator-5554 shell getprop sys.boot_completed).Trim() -ne '1') { Start-Sleep 2 }
if (-not $Phone) {
    adb -s emulator-5554 root | Out-Null
    adb -s emulator-5554 wait-for-device
    if (-not $App) { adb -s emulator-5554 shell stop }
}
'Ready'
