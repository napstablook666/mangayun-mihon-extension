#requires -version 5.1
<#
Preflight for komikku agent work: verifies the toolchain the build,
record and release paths depend on, before any task starts.
Fails fast with a fix hint per broken check.
#>

$ErrorActionPreference = 'Stop'
$failures = @()

function Test-Check {
    param([string]$Name, [bool]$Ok, [string]$Hint)
    if ($Ok) {
        Write-Host ("pass  {0}" -f $Name)
    } else {
        Write-Host ("FAIL  {0} -- {1}" -f $Name, $Hint)
        $script:failures += $Name
    }
}

# JDK 21 (gradle toolchain) and a valid JAVA_HOME
$javaHome = $env:JAVA_HOME
if (-not $javaHome) {
    Test-Check 'JAVA_HOME' $false 'JAVA_HOME is not set'
} elseif (-not (Test-Path (Join-Path $javaHome 'bin\java.exe'))) {
    Test-Check 'JAVA_HOME' $false "JAVA_HOME points nowhere: $javaHome"
} else {
    $version = (& (Join-Path $javaHome 'bin\java.exe') -version 2>&1 | Select-Object -First 1) -replace '"', ''
    $ok = $version -match 'version "?21'
    Test-Check 'JDK 21' $ok "JAVA_HOME java is not 21 (got: $version)"
}

# kotlinc (record/diff behavior check needs it; shim at ~/bin-shim if absent)
$kotlinc = Get-Command kotlinc -ErrorAction SilentlyContinue
if ($kotlinc) {
    Test-Check 'kotlinc' $true ''
} else {
    $shim = Join-Path $env:USERPROFILE 'bin-shim\kotlinc.exe'
    if (Test-Path $shim) {
        Write-Host 'note  kotlinc not on PATH; shim exists at ~/bin-shim/kotlinc.exe (add to PATH or call directly)'
        Test-Check 'kotlinc' $false 'not on PATH'
    } else {
        Test-Check 'kotlinc' $false 'not on PATH and no shim; rust-anything record/diff behavior checks will fail'
    }
}

# cargo (Rust crate builds and gates)
$cargo = Get-Command cargo -ErrorAction SilentlyContinue
Test-Check 'cargo' ($null -ne $cargo) 'cargo not on PATH; crate gates will fail'

# gradlew at repo root
Test-Check 'gradlew' (Test-Path '.\gradlew') 'gradlew missing at repo root'

if ($failures.Count -gt 0) {
    Write-Host ''
    Write-Host ("{0} check(s) failed: {1}" -f $failures.Count, ($failures -join ', '))
    exit 1
}
Write-Host 'Preflight passed.'
exit 0
