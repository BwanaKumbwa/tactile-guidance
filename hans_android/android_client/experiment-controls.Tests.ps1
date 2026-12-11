. (Join-Path $PSScriptRoot 'experiment-controls.ps1')

Describe 'Experiment trial acknowledgements' {
    It 'accepts y with the success acknowledgement' {
        Get-HansExperimentTrialOutcome `
            -Command 'y' `
            -BroadcastOutput 'Broadcast completed: result=1, data="TRIAL_ENDED:success"' |
            Should Be 'success'
    }

    It 'accepts n with the participant_failure acknowledgement even when result code is zero' {
        Get-HansExperimentTrialOutcome `
            -Command 'n' `
            -BroadcastOutput 'Broadcast completed: result=0, data="TRIAL_ENDED:participant_failure"' |
            Should Be 'participant_failure'
    }

    It 'accepts f with the technical_failure acknowledgement' {
        Get-HansExperimentTrialOutcome `
            -Command 'f' `
            -BroadcastOutput 'Broadcast completed: result=1, data="TRIAL_ENDED:technical_failure"' |
            Should Be 'technical_failure'
    }

    It 'rejects a rejected y acknowledgement' {
        {
            Get-HansExperimentTrialOutcome `
                -Command 'y' `
                -BroadcastOutput 'Broadcast completed: result=0, data="REJECTED:y"'
        } | Should Throw
    }

    It 'rejects a rejected n acknowledgement' {
        {
            Get-HansExperimentTrialOutcome `
                -Command 'n' `
                -BroadcastOutput 'Broadcast completed: result=0, data="REJECTED:n"'
        } | Should Throw
    }

    It 'rejects a rejected f acknowledgement' {
        {
            Get-HansExperimentTrialOutcome `
                -Command 'f' `
                -BroadcastOutput 'Broadcast completed: result=0, data="REJECTED:f"'
        } | Should Throw
    }
}

$previousRAlias = $global:HansExperimentPreviousRAlias
$global:HansExperimentPreviousRAlias = $null
Remove-HansExperimentControls
if ($previousRAlias) {
    Set-Alias `
        -Name r `
        -Value $previousRAlias.Definition `
        -Scope Global `
        -Force `
        -Option $previousRAlias.Options
}
