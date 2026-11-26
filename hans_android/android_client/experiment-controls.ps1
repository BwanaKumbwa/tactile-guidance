if ($global:HansExperimentControlsLoaded) {
    Write-Host 'Experiment controls are already loaded in this terminal.'
    return
}

$global:HansExperimentPreviousRAlias = Get-Alias -Name r -ErrorAction SilentlyContinue

$adbCommand = Get-Command adb -ErrorAction SilentlyContinue
if ($adbCommand) {
    $global:HansExperimentAdbPath = $adbCommand.Source
} else {
    $sdkRoots = @(
        $env:ANDROID_SDK_ROOT,
        $env:ANDROID_HOME,
        (Join-Path $env:LOCALAPPDATA 'Android\Sdk')
    ) | Where-Object { $_ }

    $adbPath = $sdkRoots |
        ForEach-Object { Join-Path $_ 'platform-tools\adb.exe' } |
        Where-Object { Test-Path $_ } |
        Select-Object -First 1

    $global:HansExperimentAdbPath = if ($adbPath) { $adbPath } else { 'adb' }
}

$global:HansExperimentPackage = if ($env:HANS_PACKAGE) {
    $env:HANS_PACKAGE
} else {
    'com.example.hans.arcore'
}

if ($global:HansExperimentPreviousRAlias) {
    Remove-Item Alias:\r -Force
}

function global:Send-HansExperimentCommand {
    param([Parameter(Mandatory = $true)][string]$Command)

    & $global:HansExperimentAdbPath shell am broadcast `
        -a com.example.hans.EXPERIMENT_COMMAND `
        -p $global:HansExperimentPackage `
        --es command $Command

    if ($LASTEXITCODE -ne 0) {
        throw "ADB failed to send experiment command '$Command' (exit code $LASTEXITCODE)."
    }
}

function global:Get-HansExperimentParticipantId {
    $sessionXmlText = & $global:HansExperimentAdbPath shell run-as `
        $global:HansExperimentPackage cat shared_prefs/experiment_session.xml 2>$null
    if ($LASTEXITCODE -ne 0 -or -not $sessionXmlText) {
        throw "No Experiment participant is available. Connect the phone and start an Experiment session in $global:HansExperimentPackage."
    }

    try {
        [xml]$sessionXml = ($sessionXmlText -join "`n")
    } catch {
        throw "Could not read the Experiment session from $global:HansExperimentPackage."
    }

    $mode = $sessionXml.SelectSingleNode('/map/string[@name="mode"]')
    $participant = $sessionXml.SelectSingleNode('/map/string[@name="participant_id"]')
    if (-not $mode -or $mode.InnerText -ne 'EXPERIMENT' -or
        -not $participant -or [string]::IsNullOrWhiteSpace($participant.InnerText)
    ) {
        throw 'No Experiment participant is available. Start an Experiment session in the app first.'
    }

    return [regex]::Replace($participant.InnerText, '[^A-Za-z0-9_-]', '_')
}

function global:Get-HansExperimentCsvBytes {
    param([Parameter(Mandatory = $true)][string]$ParticipantId)

    $filename = "participant_$ParticipantId.csv"
    $remotePath = "files/experiment_logs/$filename"
    $startInfo = New-Object System.Diagnostics.ProcessStartInfo
    $startInfo.FileName = $global:HansExperimentAdbPath
    $startInfo.Arguments = "exec-out run-as $global:HansExperimentPackage cat $remotePath"
    $startInfo.UseShellExecute = $false
    $startInfo.CreateNoWindow = $true
    $startInfo.RedirectStandardOutput = $true
    $startInfo.RedirectStandardError = $true

    $process = New-Object System.Diagnostics.Process
    $content = New-Object System.IO.MemoryStream
    try {
        $process.StartInfo = $startInfo
        if (-not $process.Start()) {
            throw "Could not start ADB to read $filename."
        }

        $process.StandardOutput.BaseStream.CopyTo($content)
        $process.WaitForExit()
        $errorOutput = $process.StandardError.ReadToEnd()
        if ($process.ExitCode -ne 0) {
            throw ("Could not read $filename from the phone. $errorOutput".Trim())
        }

        return ,$content.ToArray()
    } finally {
        $content.Dispose()
        $process.Dispose()
    }
}

function global:log {
    $participantId = Get-HansExperimentParticipantId
    $filename = "participant_$participantId.csv"
    $csvBytes = [byte[]](Get-HansExperimentCsvBytes -ParticipantId $participantId)
    Write-Host "Reading $filename from the phone."
    Write-Output ([System.Text.Encoding]::UTF8.GetString($csvBytes))
}

function global:exportlog {
    $participantId = Get-HansExperimentParticipantId
    $filename = "participant_$participantId.csv"
    $destination = Join-Path (Get-Location).Path $filename
    $csvBytes = [byte[]](Get-HansExperimentCsvBytes -ParticipantId $participantId)
    [System.IO.File]::WriteAllBytes($destination, $csvBytes)
    Write-Host "Exported $filename to $destination."
}

function global:s { Send-HansExperimentCommand 's' }
function global:r { Send-HansExperimentCommand 'r' }
function global:t { Send-HansExperimentCommand 't' }
function global:o { Send-HansExperimentCommand 'o' }
function global:y { Send-HansExperimentCommand 'y' }
function global:n { Send-HansExperimentCommand 'n' }
function global:f { Send-HansExperimentCommand 'f' }
function global:c { Send-HansExperimentCommand 'c' }
$global:HansExperimentControlsLoaded = $true

function global:Remove-HansExperimentControls {
    foreach ($name in @(
        'Send-HansExperimentCommand', 'Get-HansExperimentParticipantId',
        'Get-HansExperimentCsvBytes', 'log', 'exportlog',
        's', 'r', 't', 'o', 'y', 'n', 'f', 'c', 'Remove-HansExperimentControls'
    )) {
        Remove-Item "Function:\$name" -ErrorAction SilentlyContinue
    }

    if ($global:HansExperimentPreviousRAlias) {
        Set-Alias -Name r -Value $global:HansExperimentPreviousRAlias.Definition -Scope Global -Force
    }

    Remove-Variable HansExperimentAdbPath, HansExperimentPackage, HansExperimentPreviousRAlias, `
        HansExperimentControlsLoaded `
        -Scope Global -ErrorAction SilentlyContinue
}

Write-Host "Experiment controls loaded for $global:HansExperimentPackage."
Write-Host 'Type s, r, t, o, y, n, f, or c to send a command; use log or exportlog for the participant CSV.'
Write-Host 'Run Remove-HansExperimentControls to restore the original PowerShell r alias.'
