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
    param(
        [Parameter(Mandatory = $true)][string]$Command,
        [string]$Note,
        [string]$ParticipantId,
        [string]$NoteToken
    )

    $arguments = @(
        'shell', 'am', 'broadcast',
        '-a', 'com.example.hans.EXPERIMENT_COMMAND',
        '-p', $global:HansExperimentPackage,
        '--es', 'command', $Command
    )
    if ($PSBoundParameters.ContainsKey('Note')) {
        $arguments += @('--es', 'note', $Note)
    }
    if ($PSBoundParameters.ContainsKey('ParticipantId')) {
        $arguments += @('--es', 'participant_id', $ParticipantId)
    }
    if ($PSBoundParameters.ContainsKey('NoteToken')) {
        $arguments += @('--es', 'note_token', $NoteToken)
    }

    $broadcastOutput = & $global:HansExperimentAdbPath @arguments 2>&1

    if ($LASTEXITCODE -ne 0) {
        throw "ADB failed to send experiment command '$Command' (exit code $LASTEXITCODE)."
    }

    return ($broadcastOutput -join "`n")
}

function global:ConvertTo-HansShellLiteral {
    param([Parameter(Mandatory = $true)][AllowEmptyString()][string]$Value)
    return "'" + $Value.Replace("'", "'\''") + "'"
}

function global:Get-HansExperimentFileCheckCommand {
    param([Parameter(Mandatory = $true)][string]$Filename)

    $remotePath = "files/experiment_logs/$Filename"
    $quotedPath = ConvertTo-HansShellLiteral $remotePath
    $checkScript = "if [ -f $quotedPath ]; then echo EXISTS; else echo MISSING; fi"
    return "run-as $(ConvertTo-HansShellLiteral $global:HansExperimentPackage) " +
        "sh -c $(ConvertTo-HansShellLiteral $checkScript)"
}

function global:Get-HansExperimentBroadcastResult {
    param([Parameter(Mandatory = $true)][string]$Output)

    $match = [regex]::Match($Output, 'result=(-?\d+),\s*data="([^"]*)"')
    if (-not $match.Success) {
        throw "Could not verify the Android experiment command response: $Output"
    }

    return [pscustomobject]@{
        ResultCode = [int]$match.Groups[1].Value
        Data = $match.Groups[2].Value
    }
}

function global:Save-HansExperimentNote {
    param([string]$NoteToken)

    $pendingResponse = Send-HansExperimentCommand -Command 'PENDING_NOTE'
    $pendingResult = Get-HansExperimentBroadcastResult -Output $pendingResponse
    if ($pendingResult.ResultCode -ne 1 -or
        -not $pendingResult.Data.StartsWith('PENDING_NOTE:')
    ) {
        Write-Host 'No completed trial is waiting for a note. Nothing was changed.'
        return
    }

    $currentToken = $pendingResult.Data.Substring('PENDING_NOTE:'.Length)
    if ($NoteToken -and $NoteToken -cne $currentToken) {
        throw "The pending note token changed before the prompt. Expected '$currentToken'; received '$NoteToken'. Nothing was changed."
    }
    $NoteToken = $currentToken

    $note = Read-Host 'Notes for completed trial (press Enter to leave empty)'
    $saveResponse = Send-HansExperimentCommand `
        -Command 'NOTE' -Note $note -NoteToken $NoteToken
    $saveResult = Get-HansExperimentBroadcastResult -Output $saveResponse
    if ($saveResult.ResultCode -ne 1 -or $saveResult.Data -ne 'NOTE_SAVED') {
        throw 'Android rejected the note because its completed trial is no longer waiting for this note.'
    }

    Write-Host 'Note saved.'
}

function global:resetparticipant {
    $participantId = Get-HansExperimentParticipantId
    $confirmation = Read-Host "Type $participantId to reset only this participant's experiment progress"
    if ($confirmation -cne $participantId) {
        Write-Host "Participant $participantId was not reset."
        return
    }

    Send-HansExperimentCommand -Command 'resetparticipant' -ParticipantId $participantId
}

function global:Complete-HansExperimentTrial {
    param([Parameter(Mandatory = $true)][string]$Command)
    $response = Send-HansExperimentCommand -Command $Command
    $result = Get-HansExperimentBroadcastResult -Output $response
    $match = [regex]::Match($result.Data, '^TRIAL_ENDED:(success|participant_failure|technical_failure):(.+)$')
    if ($result.ResultCode -ne 1 -or -not $match.Success) {
        throw "Android did not confirm that the trial ended. $($result.Data)"
    }

    Write-Host "Trial ended as $($match.Groups[1].Value)."
    Save-HansExperimentNote -NoteToken $match.Groups[2].Value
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
    param(
        [Parameter(Mandatory = $true)][string]$ParticipantId,
        [Parameter(Mandatory = $true)][string]$Filename
    )

    $remotePath = "files/experiment_logs/$Filename"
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
            throw "Could not start ADB to read $Filename."
        }

        $process.StandardOutput.BaseStream.CopyTo($content)
        $process.WaitForExit()
        $errorOutput = $process.StandardError.ReadToEnd()
        if ($process.ExitCode -ne 0) {
            throw ("Could not read $Filename from the phone. $errorOutput".Trim())
        }

        return ,$content.ToArray()
    } finally {
        $content.Dispose()
        $process.Dispose()
    }
}

function global:Test-HansExperimentRemoteFile {
    param([Parameter(Mandatory = $true)][string]$Filename)

    $remoteCommand = Get-HansExperimentFileCheckCommand -Filename $Filename
    $checkOutput = & $global:HansExperimentAdbPath shell $remoteCommand 2>&1
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0) {
        $details = ($checkOutput -join "`n").Trim()
        throw "ADB failed to check for $Filename on the phone (exit code $exitCode). $details"
    }

    $marker = ($checkOutput | Select-Object -Last 1).ToString().Trim()
    if ($marker -eq 'EXISTS') {
        return $true
    }
    if ($marker -eq 'MISSING') {
        return $false
    }

    throw "Could not determine whether $Filename exists on the phone. ADB returned: $($checkOutput -join ' ')"
}

function global:log {
    $participantId = Get-HansExperimentParticipantId
    $filenames = @(
        "participant_$participantId.csv",
        "participant_${participantId}_conversation.csv"
    )
    foreach ($filename in $filenames) {
        Write-Host "===== $filename ====="
        if (-not (Test-HansExperimentRemoteFile -Filename $filename)) {
            Write-Host "$filename does not exist on the phone."
            continue
        }

        $csvBytes = [byte[]](Get-HansExperimentCsvBytes `
            -ParticipantId $participantId -Filename $filename)
        Write-Output ([System.Text.Encoding]::UTF8.GetString($csvBytes))
    }
}

function global:exportlog {
    $participantId = Get-HansExperimentParticipantId
    $filenames = @(
        "participant_$participantId.csv",
        "participant_${participantId}_conversation.csv"
    )
    foreach ($filename in $filenames) {
        if (-not (Test-HansExperimentRemoteFile -Filename $filename)) {
            Write-Host "$filename does not exist on the phone; nothing was exported."
            continue
        }

        $destination = Join-Path (Get-Location).Path $filename
        $csvBytes = [byte[]](Get-HansExperimentCsvBytes `
            -ParticipantId $participantId -Filename $filename)
        [System.IO.File]::WriteAllBytes($destination, $csvBytes)
        Write-Host "Exported $filename to $destination."
    }
}

function global:clearlog {
    $participantId = Get-HansExperimentParticipantId
    $filenames = @(
        "participant_$participantId.csv",
        "participant_${participantId}_conversation.csv"
    )
    $confirmation = Read-Host "Type DELETE to remove both participant files for '$participantId' from the phone"
    if ($confirmation -cne 'DELETE') {
        Write-Host 'No participant files were deleted.'
        return
    }

    foreach ($filename in $filenames) {
        if (-not (Test-HansExperimentRemoteFile -Filename $filename)) {
            Write-Host "$filename does not exist on the phone; skipped."
            continue
        }

        $remotePath = "files/experiment_logs/$filename"
        & $global:HansExperimentAdbPath shell run-as `
            $global:HansExperimentPackage rm $remotePath
        if ($LASTEXITCODE -ne 0) {
            throw "ADB failed to delete $filename from the phone (exit code $LASTEXITCODE)."
        }
        Write-Host "Deleted $filename from the phone."
    }
}

function global:s { Send-HansExperimentCommand 's' }
function global:r { Send-HansExperimentCommand 'r' }
function global:t { Send-HansExperimentCommand 't' }
function global:o { Send-HansExperimentCommand 'o' }
function global:y { Complete-HansExperimentTrial 'y' }
function global:n { Complete-HansExperimentTrial 'n' }
function global:f { Complete-HansExperimentTrial 'f' }
function global:c { Send-HansExperimentCommand 'c' }
function global:notes { Save-HansExperimentNote }
$global:HansExperimentControlsLoaded = $true

function global:Remove-HansExperimentControls {
    foreach ($name in @(
        'Send-HansExperimentCommand', 'Get-HansExperimentParticipantId',
        'Get-HansExperimentCsvBytes', 'Test-HansExperimentRemoteFile',
        'ConvertTo-HansShellLiteral', 'Get-HansExperimentFileCheckCommand',
        'log', 'exportlog', 'clearlog',
        'Save-HansExperimentNote', 'Complete-HansExperimentTrial',
        'Get-HansExperimentBroadcastResult',
        's', 'r', 't', 'o', 'y', 'n', 'f', 'c', 'notes', 'resetparticipant',
        'Remove-HansExperimentControls'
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
Write-Host 'Type s, r, t, o, y, n, f, or c to send a command; y/n/f prompt for a trial note.'
Write-Host 'After a spoken automatic Y, use notes to enter the note before the next trial.'
Write-Host 'Use resetparticipant to reset the current participant after typing their ID to confirm.'
Write-Host 'Use log, exportlog, or clearlog for participant files.'
Write-Host 'Run Remove-HansExperimentControls to restore the original PowerShell r alias.'
