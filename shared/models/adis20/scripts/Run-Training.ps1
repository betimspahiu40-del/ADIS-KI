param(
    [ValidateSet('Plan','Meta','Validate','Smoke','Pilot','RecipeSmoke','Evaluate','Export')]
    [string]$Task = 'Plan',
    [string]$Python = 'python',
    [string]$Data = '',
    [string]$Output = '',
    [string]$Adapter = '',
    [ValidateRange(1,1000000)][int]$Steps = 20,
    [switch]$AllowDownload,
    [switch]$Cpu
)
$ErrorActionPreference = 'Stop'
$modelRoot = Split-Path -Parent $PSScriptRoot
$entry = Join-Path $modelRoot 'train.py'
$arguments = @()
switch ($Task) {
    'Plan' { $arguments = @('plan') }
    'Meta' { $arguments = @('meta') }
    'Validate' {
        if (-not $Data) { throw 'Set -Data to an explicitly selected dataset folder.' }
        $arguments = @('validate-data','--train',(Join-Path $Data 'train.jsonl'),'--eval',(Join-Path $Data 'eval.jsonl'))
    }
    'Smoke' {
        if (-not $Output) { throw 'Set -Output to a new empty output folder.' }
        $arguments = @('smoke','--output',$Output,'--steps',$Steps)
    }
    { $_ -in @('Pilot','RecipeSmoke') } {
        if (-not $Data -or -not $Output) { throw 'Set -Data and a new -Output folder.' }
        $verb = if ($Task -eq 'Pilot') { 'train-pilot' } else { 'train-target' }
        $arguments = @($verb,'--train',(Join-Path $Data 'train.jsonl'),'--eval',(Join-Path $Data 'eval.jsonl'),'--output',$Output,'--steps',$Steps,'--max-length','256')
        if ($Task -eq 'RecipeSmoke') { $arguments += @('--config',(Join-Path $modelRoot 'configs/recipe_smoke.json')) }
        if ($AllowDownload) { $arguments += '--allow-download' }
        if ($Cpu) { $arguments += '--cpu' }
    }
    'Evaluate' {
        if (-not $Data -or -not $Adapter) { throw 'Set -Data and -Adapter.' }
        $arguments = @('evaluate','--adapter',$Adapter,'--eval',(Join-Path $Data 'eval.jsonl'))
        if ($Cpu) { $arguments += '--cpu' }
        if ($AllowDownload) { $arguments += '--allow-download' }
    }
    'Export' {
        if (-not $Output -or -not $Adapter) { throw 'Set -Adapter and a new -Output folder.' }
        $arguments = @('export','--adapter',$Adapter,'--output',$Output)
        if ($AllowDownload) { $arguments += '--allow-download' }
    }
}
& $Python $entry @arguments
if ($LASTEXITCODE -ne 0) { throw "Training command failed with exit code $LASTEXITCODE" }
