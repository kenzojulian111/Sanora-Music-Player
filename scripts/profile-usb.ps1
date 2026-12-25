<#
.SYNOPSIS
Measure the SONORA main process for two minutes without changing playback.
.DESCRIPTION
Check the active route in Raw before and after each run. Use the same file,
position, gain/DSP settings, screen state and warmup for each comparison.
Route is a user-supplied label. The script cannot verify audio routing.
LEPAS IEM sebelum tes pertama. Start playback yourself only when safe.
.EXAMPLE
.\scripts\profile-usb.ps1 -SelfTest
.EXAMPLE
$usb = .\scripts\profile-usb.ps1 -Route DirectUsb
# Select Oboe manually and start the same track again before the second run.
$oboe = .\scripts\profile-usb.ps1 -Route Oboe
$usb, $oboe | Format-Table
#>
[CmdletBinding()]
param(
    [ValidateSet('DirectUsb','Oboe','AudioTrack','NoDac')][string]$Route,
    [ValidateSet('com.sonora.streamingqa','com.sonora')][string]$Package = 'com.sonora.streamingqa',
    [ValidatePattern('^[a-zA-Z0-9._:\[\]-]+$')][string]$Serial,
    [string]$Adb = 'adb',
    [switch]$SelfTest
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

function ConvertFrom-SonoraProcessStat([string]$Raw, [int]$ProcessId) {
    # cat /proc/uptime /proc/PID/stat. The comm field can contain spaces and ')'.
    if ($Raw -notmatch '(?s)^([0-9]+(?:\.[0-9]+)?)\s+[\d.]+\s+(\d+) \(.*\) [A-Za-z] (.+)$' -or
        [int]$Matches[2] -ne $ProcessId) { throw 'UNAVAILABLE: cannot read process stat and uptime.' }
    $seconds = [double]::Parse($Matches[1], [cultureinfo]::InvariantCulture)
    $fields = $Matches[3].Trim() -split '\s+'
    # Starting at field 4. utime = 14, stime = 15, starttime = 22.
    if ($fields.Count -lt 19 -or ($fields[10,11,18] -join ' ') -notmatch '^\d+ \d+ \d+$') {
        throw 'UNAVAILABLE: truncated or invalid stat counters.'
    }
    [pscustomobject]@{ Seconds = $seconds; Ticks = [long]$fields[10] + [long]$fields[11]; Start = [long]$fields[18] }
}

function Get-SonoraCpuPercent($Before, $After, [int]$Hz) {
    $elapsed = $After.Seconds - $Before.Seconds
    if ($Hz -le 0 -or $elapsed -le 0 -or $Before.Start -ne $After.Start -or $Before.Ticks -gt $After.Ticks) {
        throw 'UNAVAILABLE: process restarted or clock counters invalid. Repeat both runs.'
    }
    100.0 * ($After.Ticks - $Before.Ticks) / ($Hz * $elapsed)
}

function ConvertFrom-SonoraPss([string]$Raw, [int]$ProcessId) {
    $headers = [regex]::Matches($Raw, 'MEMINFO in pid (\d+) \[([^\]]+)\]')
    if ($headers.Count -ne 1 -or [int]$headers[0].Groups[1].Value -ne $ProcessId -or
        $headers[0].Groups[2].Value -cne $Package) { throw 'UNAVAILABLE: unexpected meminfo process.' }
    # Current Android summary and the older TOTAL line with a swap column.
    $rows = [regex]::Matches($Raw, '(?m)^[ \t]*TOTAL(?: PSS)?:[ \t]+(\d+)[ \t]+TOTAL (?:RSS|SWAP)\b')
    if ($rows.Count -ne 1) { throw 'UNAVAILABLE: no unambiguous TOTAL PSS in meminfo.' }
    [long]$rows[0].Groups[1].Value
}

if ($SelfTest) {
    $sample = "800.00 1234.12`n42 (name ) with spaces) S 1 2 3 4 5 6 7 8 9 10 101 302 99 99 1 -19 24 0 777 1 2"
    $before = ConvertFrom-SonoraProcessStat $sample 42
    $after = ConvertFrom-SonoraProcessStat ($sample.Replace('800.00','810.50').Replace('101 302','1151 827')) 42
    if ($before.Ticks -ne 403 -or $before.Start -ne 777 -or (Get-SonoraCpuPercent $before $after 100) -ne 150) {
        throw 'Incorrect CPU calculation.'
    }
    $header = "** MEMINFO in pid 42 [$Package] **`n"
    foreach ($line in @(' TOTAL PSS:   12345 TOTAL RSS: 88888 TOTAL SWAP PSS: 456', 'TOTAL: 12345 TOTAL SWAP (KB): 0')) {
        if ((ConvertFrom-SonoraPss ($header + $line) 42) -ne 12345) { throw 'Incorrect PSS parsing.' }
    }
    $after.Start++
    foreach ($bad in @(
        { ConvertFrom-SonoraProcessStat '123 456' 42 },
        { ConvertFrom-SonoraProcessStat $sample 43 },
        { ConvertFrom-SonoraProcessStat ($sample.Substring(0,55)) 42 },
        { Get-SonoraCpuPercent $before $after 100 },
        { Get-SonoraCpuPercent $before $before 100 },
        { ConvertFrom-SonoraPss ($header + 'TOTAL RSS: 400 TOTAL SWAP PSS: 0') 42 },
        { ConvertFrom-SonoraPss ($header + $line) 43 },
        { ConvertFrom-SonoraPss ($header + $line + "`n" + $line) 42 }
    )) {
        try { & $bad | Out-Null } catch { continue }
        throw "Invalid sample accepted: $bad"
    }
    'PASS: CPU deltas, process identity, PSS formats and invalid samples (offline)'
    return
}

if (!$Route) { throw 'Provide -Route DirectUsb, Oboe, AudioTrack or NoDac after checking Raw.' }
$adbPath = (Get-Command $Adb -CommandType Application).Source
function Read-SonoraAdb([string]$Command) {
    # Only fixed diagnostic commands and validated identifiers enter argv.
    $process = New-Object System.Diagnostics.Process
    try {
        $process.StartInfo.FileName = $adbPath
        $target = if ($Serial) { "-s $Serial " } else { '' }
        $process.StartInfo.Arguments = $target + 'shell ' + $Command
        $process.StartInfo.UseShellExecute = $false
        $process.StartInfo.CreateNoWindow = $true
        $process.StartInfo.RedirectStandardOutput = $true
        $process.StartInfo.RedirectStandardError = $true
        [void]$process.Start()
        $stdout = $process.StandardOutput.ReadToEndAsync()
        $stderr = $process.StandardError.ReadToEndAsync()
        if (!$process.WaitForExit(10000)) {
            $process.Kill() # Local, single adb client only.
            throw 'UNAVAILABLE: adb read timed out.'
        }
        if ($process.ExitCode -ne 0) { throw "UNAVAILABLE: adb shell $Command failed. $($stderr.Result)" }
        $stdout.Result.Trim()
    } finally { $process.Dispose() }
}

$appId = Read-SonoraAdb "pidof $Package"
$clockHz = Read-SonoraAdb 'getconf CLK_TCK'
if ($appId -notmatch '^[1-9][0-9]*$' -or $clockHz -notmatch '^[1-9][0-9]*$') {
    throw 'UNAVAILABLE: need exactly one running main process and a valid CLK_TCK.'
}
$stat = "cat /proc/uptime /proc/$appId/stat"
$started = [DateTime]::UtcNow.ToString('o')
$timer = [Diagnostics.Stopwatch]::StartNew()
$first = ConvertFrom-SonoraProcessStat (Read-SonoraAdb $stat) $appId
$previous = $first
$rows = for ($i = 1; $i -le 12; ++$i) {
    $wait = 10000 * $i - $timer.ElapsedMilliseconds
    if ($wait -gt 0) { Start-Sleep -Milliseconds $wait }
    $now = ConvertFrom-SonoraProcessStat (Read-SonoraAdb $stat) $appId
    $cpu = Get-SonoraCpuPercent $previous $now $clockHz
    $pss = ConvertFrom-SonoraPss (Read-SonoraAdb "dumpsys -t 5 meminfo -s $appId") $appId
    Write-Verbose ('{0}/12 CPU {1:N2}% PSS {2} KiB' -f $i,$cpu,$pss)
    [pscustomobject]@{ Cpu = $cpu; Pss = $pss }
    $previous = $now
}
$memory = $rows | Measure-Object Pss -Average -Maximum
[pscustomobject]@{
    ReportedRouteLabel = $Route
    Package = $Package
    StartedUtc = $started
    ElapsedSeconds = [math]::Round($previous.Seconds - $first.Seconds,2)
    EstimatedCpuPercentOneCore = [math]::Round((Get-SonoraCpuPercent $first $previous $clockHz),2)
    EstimatedPeakIntervalCpuPercent = [math]::Round(($rows | Measure-Object Cpu -Maximum).Maximum,2)
    EstimatedMeanPssMiB = [math]::Round($memory.Average / 1024,2)
    ReportedPeakPssMiB = [math]::Round($memory.Maximum / 1024,2)
    Samples = $rows.Count
}
