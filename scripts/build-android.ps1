param(
    [switch]$Install,
    [switch]$Clean
)

$argsList = @()
if ($Install) { $argsList += "--install" }
if ($Clean) { $argsList += "--clean" }

$scriptPath = Join-Path $PSScriptRoot "build_android.py"
python $scriptPath @argsList
exit $LASTEXITCODE
