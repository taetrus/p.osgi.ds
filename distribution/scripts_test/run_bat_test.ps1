# Tests the console log file of run.bat with a fake java.exe. No build and no product is necessary.
# Run in Windows PowerShell 5.1: powershell -ExecutionPolicy Bypass -File distribution\scripts_test\run_bat_test.ps1
$scripts = (Resolve-Path "$PSScriptRoot\..\scripts").Path
$tmp = Join-Path $env:TEMP ('run bat test ' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force "$tmp\bin" | Out-Null
$env:CONSOLE_LOG = ''; $env:CONSOLE_LOG_DIR = ''
$script:failed = $false
Add-Type -OutputType ConsoleApplication -OutputAssembly "$tmp\bin\java.exe" -TypeDefinition @'
using System;
public static class FakeJava {
    public static int Main(string[] args) {
        foreach (string a in args) Console.WriteLine("ARG[" + a + "]");
        Console.WriteLine("OUT");
        Console.Error.WriteLine("ERR");
        return 7;
    }
}
'@
$path = "$tmp\bin;$env:PATH"
$noPowerShell = "$tmp\bin;$env:SystemRoot\System32"

# A new product directory (with a space in its name). Returns its path.
function New-Case([string]$Name) {
    $p = "$tmp\$Name\my product"
    New-Item -ItemType Directory -Force "$p\plugins" | Out-Null
    New-Item -ItemType File "$p\plugins\org.eclipse.osgi_1.jar" | Out-Null
    Copy-Item "$scripts\run.bat", "$scripts\console-tee.ps1" $p
    return $p
}

# Runs run.bat from the directory $From. Sets $script:out, $script:err and $script:code.
function Start-Bat([string]$Product, [string]$Arguments = '', [string]$From = $tmp, [string]$SearchPath = $path) {
    $psi = New-Object Diagnostics.ProcessStartInfo $env:ComSpec, "/d /s /c `"`"$Product\run.bat`" $Arguments`""
    $psi.UseShellExecute = $false
    $psi.RedirectStandardInput = $true; $psi.RedirectStandardOutput = $true; $psi.RedirectStandardError = $true
    $psi.WorkingDirectory = $From
    $psi.EnvironmentVariables['PATH'] = $SearchPath
    $p = [Diagnostics.Process]::Start($psi)
    $p.StandardInput.Close()
    $e = $p.StandardError.ReadToEndAsync()
    $script:out = $p.StandardOutput.ReadToEnd() -split "`r?`n"
    $p.WaitForExit()
    $script:err = $e.Result -split "`r?`n" | Where-Object { $_ }
    $script:code = $p.ExitCode
}

function Get-Logs([string]$Dir) {
    @(Get-ChildItem -LiteralPath $Dir -ErrorAction SilentlyContinue | Where-Object { $_.Name -match '^console-\d{8}-\d{6}\.log$' })
}

function Check([string]$Name, [bool]$Ok) {
    if ($Ok) { "PASS $Name" } else {
        $script:failed = $true
        "FAIL $Name code=$script:code"; "  out: $($script:out -join ' | ')"; "  err: $($script:err -join ' | ')"
    }
}

$p = New-Case 'writes'; Start-Bat $p; $l = Get-Logs "$p\logs"
$t = if ($l.Count) { @(Get-Content -LiteralPath $l[0].FullName) } else { @() }
Check 'writes_out_and_err' ($l.Count -eq 1 -and $t -contains 'OUT' -and $t -contains 'ERR' -and $out -contains 'OUT' -and $out -contains 'ERR')
Check 'keeps_exit_code' ($l.Count -eq 1 -and $code -eq 7)

$p = New-Case 'args'; Start-Bat $p '"-Da=b c" "-Dq=x & y" "-Dr=100 % z"'
$a = @($out | Where-Object { $_ -match '^ARG\[-(Da|Dq|Dr|jar)' }) -join '|'
Check 'keeps_arguments' ($a -eq 'ARG[-Da=b c]|ARG[-Dq=x & y]|ARG[-Dr=100 % z]|ARG[-jar]')

$p = New-Case 'five'; New-Item -ItemType Directory "$p\logs" | Out-Null
1..7 | ForEach-Object { New-Item -ItemType File "$p\logs\console-2020010$_-000000.log" | Out-Null }
New-Item -ItemType File "$p\logs\console-notes.log" | Out-Null
Start-Bat $p
Check 'keeps_five_old_files' ((Get-Logs "$p\logs").Count -eq 6 -and (Test-Path "$p\logs\console-notes.log") -and -not (Test-Path "$p\logs\console-20200102-000000.log") -and (Test-Path "$p\logs\console-20200103-000000.log"))

$p = New-Case 'dir'; New-Item -ItemType Directory "$tmp\caller" | Out-Null
$name = 'my l' + [char]0xF6 + 'gs'
$env:CONSOLE_LOG_DIR = $name; Start-Bat $p -From "$tmp\caller"; $env:CONSOLE_LOG_DIR = ''
Check 'log_dir' ((Get-Logs "$tmp\caller\$name").Count -eq 1 -and -not (Test-Path "$p\logs"))

$p = New-Case 'off'; $env:CONSOLE_LOG = 'off'; Start-Bat $p; $env:CONSOLE_LOG = ''
Check 'off' (-not (Test-Path "$p\logs") -and $err -contains 'ERR' -and $code -eq 7)

$p = New-Case 'cannot'; New-Item -ItemType File "$p\logs" | Out-Null; Start-Bat $p
Check 'cannot_write' (@($err | Where-Object { $_.Trim() -eq "WARNING: cannot write the console log in $p\logs" }).Count -eq 1 -and $out -contains 'OUT' -and $code -eq 7)

$p = New-Case 'nops'; Start-Bat $p -SearchPath $noPowerShell
Check 'no_powershell' (@($err | Where-Object { $_ -match '^WARNING: cannot write the console log' }).Count -eq 1 -and $out -contains 'OUT' -and $code -eq 7)

Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
if ($script:failed) { exit 1 }
'ALL PASS'
