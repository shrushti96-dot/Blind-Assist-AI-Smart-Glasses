param(
    [int]$OfflineDurationSeconds = 25,
    [string]$OutputLogPath = "stage51_offline_results.txt"
)

$ErrorActionPreference = "Stop"

Write-Output "=== NeuroEdge Stage 5.1 Safe Offline Verification Watchdog ==="
$initialData = (adb shell settings get global mobile_data).Trim()
$initialWifi = (adb shell settings get global wifi_on).Trim()
Write-Output "Initial Redmi state: mobile_data=$initialData wifi_on=$initialWifi"

try {
    if ($initialWifi -ne "1") {
        adb shell svc wifi enable | Out-Null
        Start-Sleep -Seconds 2
    }

    Write-Output "Disabling cellular mobile data while preserving ESP32 Wi-Fi..."
    adb shell svc data disable | Out-Null
    Start-Sleep -Seconds 2

    $pingOut = adb shell "ping -c 1 -W 2 1.1.1.1 2>&1"
    Write-Output "Phone offline probe: $pingOut"

    adb shell logcat -c
    Write-Output "Running offline tests window ($OfflineDurationSeconds s) - perform offline voice/Gemma/OCR/Obstacle actions on device now..."
    Start-Sleep -Seconds $OfflineDurationSeconds

    $logs = adb shell "logcat -d -v time -s NeuroEdgeGemma:V NeuroEdgeGemmaBench:V NeuroEdgeOcr:V NeuroEdgeObjectDetect:V NeuroEdgeEsp32Cam:V NeuroEdgeTts:V NeuroEdgeProf:V"
    $header = @(
        "=== Stage 5.1 Offline Log Capture ($(Get-Date -Format o)) ===",
        "OfflinePing=$pingOut",
        "InitialData=$initialData"
    )
    ($header + $logs) | Out-File -FilePath $OutputLogPath -Encoding UTF8
    Write-Output "Saved offline logs to $OutputLogPath"
}
finally {
    Write-Output "WATCHDOG RESTORE: Re-enabling mobile data..."
    adb shell svc data enable | Out-Null
    Start-Sleep -Seconds 2
    $restoredData = (adb shell settings get global mobile_data).Trim()
    Write-Output "Restored Redmi state: mobile_data=$restoredData"
}
