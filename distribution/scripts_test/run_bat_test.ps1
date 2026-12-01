# Tests the console log file of run.bat, the console charset of each .bat file and the Java check of the ECF and spike scripts, with a fake java.exe. No build and no product is necessary.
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
        if (Environment.GetEnvironmentVariable("FAKE_PROMPT") == "1") {
            Console.Write("PROMPT>");
            Console.WriteLine("GOT[" + Console.In.ReadLine() + "]");
            return 7;
        }
        string spec = Environment.GetEnvironmentVariable("FAKE_SPEC");
        if (args.Length > 0 && args[0] == "-XshowSettings:properties") {
            if (!String.IsNullOrEmpty(spec)) Console.Error.WriteLine("    java.specification.version = " + spec + "\r\n    java.vm.specification.version = 99");
            return 0;
        }
        foreach (string a in args) Console.WriteLine("ARG[" + a + "]");
        Console.WriteLine("CODE_FILE[" + Environment.GetEnvironmentVariable("CODE_FILE") + "]");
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
    Copy-Item "$scripts\*" $p
    return $p
}

# Runs $Script from the directory $From. Sets $script:out, $script:err and $script:code.
function Start-Bat([string]$Product, [string]$Arguments = '', [string]$From = $tmp, [string]$SearchPath = $path, [string]$Script = 'run.bat') {
    $psi = New-Object Diagnostics.ProcessStartInfo $env:ComSpec, "/d /s /c `"`"$Product\$Script`" $Arguments`""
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
Check 'no_unset_variable_in_arguments' ($out -contains 'ARG[-jar]' -and -not ($out -match '^ARG\[!'))
Check 'keeps_exit_code' ($l.Count -eq 1 -and $code -eq 7)

$p = New-Case 'args'; Start-Bat $p '"-Da=b c" "-Dq=x & y" "-Dr=100 % z"'
$a = @($out | Where-Object { $_ -match '^ARG\[-(Da|Dq|Dr|jar)' }) -join '|'
Check 'keeps_arguments' ($a -eq 'ARG[-Da=b c]|ARG[-Dq=x & y]|ARG[-Dr=100 % z]|ARG[-jar]')

$p = New-Case 'paren'; Start-Bat $p '-Da=b(c) "-Dq=x^y"'
Check 'keeps_unquoted_parentheses' ($out -contains 'ARG[-Da=b(c)]' -and $out -contains 'ARG[-Dq=x^y]' -and $code -eq 7)

$p = New-Case 'five'; New-Item -ItemType Directory "$p\logs" | Out-Null
1..7 | ForEach-Object { New-Item -ItemType File "$p\logs\console-2020010$_-000000.log" | Out-Null }
New-Item -ItemType File "$p\logs\console-notes.log" | Out-Null
Start-Bat $p
Check 'keeps_five_old_files' ((Get-Logs "$p\logs").Count -eq 6 -and (Test-Path "$p\logs\console-notes.log") -and -not (Test-Path "$p\logs\console-20200102-000000.log") -and (Test-Path "$p\logs\console-20200103-000000.log"))

$p = New-Case 'dir'; New-Item -ItemType Directory "$tmp\caller" | Out-Null
$name = 'my l' + [char]0xF6 + 'gs'
$env:CONSOLE_LOG_DIR = $name; Start-Bat $p -From "$tmp\caller"; $env:CONSOLE_LOG_DIR = ''
Check 'log_dir' ((Get-Logs "$tmp\caller\$name").Count -eq 1 -and -not (Test-Path "$p\logs"))

$env:CONSOLE_LOG_DIR = "`"$tmp\quoted logs`""; $p = New-Case 'quotes'; Start-Bat $p; $env:CONSOLE_LOG_DIR = ''
Check 'log_dir_with_quotes' ((Get-Logs "$tmp\quoted logs").Count -eq 1 -and $code -eq 7)

$env:CONSOLE_LOG_DIR = "$tmp\my!logs & (x)!"; $p = New-Case 'bang'; Start-Bat $p; $env:CONSOLE_LOG_DIR = ''
Check 'log_dir_with_special_characters' ((Get-Logs "$tmp\my!logs & (x)!").Count -eq 1 -and $code -eq 7)

$p = New-Case 'a & b'; Start-Bat $p
Check 'ampersand_in_script_path' ((Get-Logs "$p\logs").Count -eq 1 -and $out -contains 'OUT' -and $code -eq 7 -and -not $err)

# Two starts must not share the file for the exit code.
$p = New-Case 'codefile'
$names = 1..2 | ForEach-Object { Start-Bat $p; @($out | Where-Object { $_ -match '^CODE_FILE\[' }) -join '' }
Check "unique_code_file ($($names[0]))" ($names[0] -match 'console-tee-[0-9a-f]{32}\.tmp\]$' -and $names[0] -ne $names[1] -and -not (Test-Path -LiteralPath @($names | ForEach-Object { $_ -replace '^CODE_FILE\[|\]$' }) | Where-Object { $_ }))

# Ctrl+C and "Y" stop run.bat before it deletes its file. The next start deletes such files, but not
# a file that is newer than one day (it can belong to a running start) or has a different name form.
$id = [Guid]::NewGuid().ToString('N')
$files = "$env:TEMP\console-tee-$id.tmp", "$env:TEMP\console-tee-$([Guid]::NewGuid().ToString('N')).tmp", "$env:TEMP\console-tee-notes-$id.tmp"
$files | ForEach-Object { New-Item -ItemType File $_ | Out-Null }
foreach ($k in 0, 2) { (Get-Item -LiteralPath $files[$k]).LastWriteTime = (Get-Date).AddDays(-2) }
$p = New-Case 'oldcode'; Start-Bat $p
$stay = @($files | ForEach-Object { Test-Path -LiteralPath $_ }) -join ' '
Check "deletes_old_code_file ($stay)" ($stay -eq 'False True True' -and $code -eq 7 -and (Get-Logs "$p\logs").Count -eq 1)
$files | Remove-Item -ErrorAction SilentlyContinue

# Typed input reaches Java, and a prompt without a line end shows before the input comes.
$p = New-Case 'typed'
$psi = New-Object Diagnostics.ProcessStartInfo $env:ComSpec, "/d /s /c `"`"$p\run.bat`"`""
$psi.UseShellExecute = $false; $psi.RedirectStandardInput = $true; $psi.RedirectStandardOutput = $true
$psi.EnvironmentVariables['PATH'] = $path; $psi.EnvironmentVariables['FAKE_PROMPT'] = '1'
$run = [Diagnostics.Process]::Start($psi)
$early = ''
$watch = [Diagnostics.Stopwatch]::StartNew()
$buffer = New-Object char[] 1024
while ($watch.Elapsed.TotalSeconds -lt 30 -and -not $early.Contains('PROMPT>')) {
    $task = $run.StandardOutput.ReadAsync($buffer, 0, $buffer.Length)
    if (-not $task.Wait(30000)) { break }
    if ($task.Result -eq 0) { break }
    $early += New-Object string ($buffer, 0, $task.Result)
}
$shown = $early.Contains('PROMPT>') -and -not $early.Contains('GOT[')
$bytes = [Text.Encoding]::ASCII.GetBytes("hello`r`n")
$run.StandardInput.BaseStream.Write($bytes, 0, $bytes.Length); $run.StandardInput.BaseStream.Close()
if (-not $task.IsCompleted) { $run.Kill() }
$late = $run.StandardOutput.ReadToEnd(); $run.WaitForExit(); $script:code = $run.ExitCode
Check 'typed_input' ($shown -and $late -match 'GOT\[.*hello\]' -and $code -eq 7 -and ((Get-Content -Raw -LiteralPath (Get-Logs "$p\logs")[0].FullName) -match 'PROMPT>GOT\['))

$p = New-Case 'off'; $env:CONSOLE_LOG = 'off'; Start-Bat $p; $env:CONSOLE_LOG = ''
Check 'off' (-not (Test-Path "$p\logs") -and $err -contains 'ERR' -and $code -eq 7)

$p = New-Case 'offspace'; $env:CONSOLE_LOG = 'off '; Start-Bat $p; $env:CONSOLE_LOG = ''
Check 'off_with_space' (-not (Test-Path "$p\logs") -and $code -eq 7)

$p = New-Case 'open'; New-Item -ItemType Directory "$p\logs" | Out-Null
1..7 | ForEach-Object { New-Item -ItemType File "$p\logs\console-2020010$_-000000.log" | Out-Null }
$open = New-Object IO.FileStream("$p\logs\console-20200101-000000.log", [IO.FileMode]::Append, [IO.FileAccess]::Write, [IO.FileShare]::ReadWrite)
Start-Bat $p; $open.Dispose()
Check 'keeps_open_file' ((Test-Path "$p\logs\console-20200101-000000.log") -and -not (Test-Path "$p\logs\console-20200102-000000.log"))

# Two instances that write to the same file at the same time: each line of both must stay.
$env:CONSOLE_TEE_FILE = "$tmp\console-20200101-000000.log"
# On a UTF-8 console, .NET writes a byte order mark to the input of a child process. ASCII has none.
[Console]::InputEncoding = [Text.Encoding]::ASCII
$tees = 1..2 | ForEach-Object {
    $psi = New-Object Diagnostics.ProcessStartInfo 'powershell.exe', "-NoProfile -ExecutionPolicy Bypass -File `"$scripts\console-tee.ps1`""
    $psi.UseShellExecute = $false; $psi.RedirectStandardInput = $true; $psi.RedirectStandardOutput = $true
    [Diagnostics.Process]::Start($psi)
}
Start-Sleep 6
1..50 | ForEach-Object { foreach ($k in 0, 1) { $b = [Text.Encoding]::ASCII.GetBytes("$('AB'[$k])$_`r`n"); $s = $tees[$k].StandardInput.BaseStream; $s.Write($b, 0, $b.Length); $s.Flush() }; Start-Sleep -Milliseconds 20 }
$tees | ForEach-Object { $_.StandardInput.BaseStream.Close(); $_.WaitForExit() }
$lines = @(Get-Content -LiteralPath $env:CONSOLE_TEE_FILE)
Check "two_writers ($($lines.Count) lines)" (@($lines | Where-Object { $_ -match '^A\d+$' }).Count -eq 50 -and @($lines | Where-Object { $_ -match '^B\d+$' }).Count -eq 50)
if ($lines.Count -ne 100 -or ($lines -notmatch '^[AB]\d+$')) { "  other lines: $(@($lines -notmatch '^[AB]\d+$' | Select-Object -First 5) -join ' | ')" }

$p = New-Case 'cannot'; New-Item -ItemType File "$p\logs" | Out-Null; Start-Bat $p
Check 'cannot_write' (@($err | Where-Object { $_.Trim() -eq "WARNING: cannot write the console log in $p\logs" }).Count -eq 1 -and $out -contains 'OUT' -and $code -eq 7)

$p = New-Case 'nops'; Start-Bat $p -SearchPath $noPowerShell
Check 'no_powershell' (@($err | Where-Object { $_ -match '^WARNING: cannot write the console log' }).Count -eq 1 -and $out -contains 'OUT' -and $code -eq 7)

# Java gets the code page of the console. Java cannot load 932, 949 and 950 at its start: no flag.
$p = New-Case 'cp'
foreach ($cp in 437, 65001, 932) {
    chcp.com $cp | Out-Null; Start-Bat $p
    $flag = @($out | Where-Object { $_ -match '^ARG\[-Dstdout\.encoding=' }) -join ''
    $want = switch ($cp) { 437 { 'ARG[-Dstdout.encoding=cp437]' } 65001 { 'ARG[-Dstdout.encoding=UTF-8]' } 932 { '' } }
    Check "code_page_$cp ($flag)" ($flag -eq $want -and $out -contains 'ARG[-jar]' -and -not ($out -match '^ARG\[!'))
}

# Java cannot load these charsets at its start, but Logback and the Terminal page can load them later.
$p = New-Case 'cpasia'
foreach ($cp in 437, 932, 949, 950) {
    chcp.com $cp | Out-Null; Start-Bat $p
    $flag = @($out | Where-Object { $_ -match '^ARG\[-Dconsole\.charset=' }) -join ''
    $want = if ($cp -eq 437) { '' } else { "ARG[-Dconsole.charset=MS$cp]" }
    Check "console_charset_$cp ($flag)" ($flag -eq $want -and $out -contains 'ARG[-jar]' -and $code -eq 7)
}

# The same without the file, because Logback uses the property and Java 19+ does not set it.
$p = New-Case 'cpoff'; $env:CONSOLE_LOG = 'off'
foreach ($cp in 437, 932) {
    chcp.com $cp | Out-Null; Start-Bat $p
    $flag = @($out | Where-Object { $_ -match '^ARG\[-Dsun\.stdout\.encoding=' }) -join ''
    $want = switch ($cp) { 437 { 'ARG[-Dsun.stdout.encoding=cp437]' } 932 { '' } }
    Check "off_code_page_$cp ($flag)" ($flag -eq $want -and $out -contains 'ARG[-jar]' -and $code -eq 7 -and -not (Test-Path "$p\logs"))
}
$env:CONSOLE_LOG = ''

# The scripts of the ECF and spike products give the same properties. They have no console log file.
$p = New-Case 'other scripts'
foreach ($s in 'ecf-host', 'ecf-consumer', 'spike-master', 'spike-detail') {
    foreach ($cp in 437, 65001, 932, 949, 950) {
        chcp.com $cp | Out-Null; Start-Bat $p '"-Da=b c"' -Script "run-$s.bat"
        $flags = @($out | Where-Object { $_ -match '^ARG\[-D.*(encoding|charset)=' }) -join ' '
        $want = if ($cp -ge 932 -and $cp -le 950) { "ARG[-Dconsole.charset=MS$cp]" } else {
            $c = if ($cp -eq 437) { 'cp437' } else { 'UTF-8' }
            "ARG[-Dstdout.encoding=$c] ARG[-Dstderr.encoding=$c] ARG[-Dsun.stdout.encoding=$c] ARG[-Dsun.stderr.encoding=$c]"
        }
        Check "${s}_charset_$cp ($flags)" ($flags -eq $want -and $out -contains 'ARG[-Da=b c]' -and $out -contains 'ARG[-jar]' -and $code -eq 7 -and -not (Test-Path "$p\logs"))
    }
}
# The ECF and spike products need Java 17. FAKE_SPEC is the version that the fake java shows.
chcp.com 437 | Out-Null
foreach ($s in 'ecf-host', 'ecf-consumer', 'spike-master', 'spike-detail') {
    foreach ($v in '1.8', '9', '11', '16', '17', '21', '100', '') {
        $env:FAKE_SPEC = $v; Start-Bat $p '"-Da=b c"' -Script "run-$s.bat"; $env:FAKE_SPEC = ''
        if ($v -in '1.8', '9', '11', '16') {
            $ok = $code -eq 1 -and $out -contains "ERROR: This product needs Java 17 or newer. The java on your PATH is Java $v." -and -not ($out -match '^ARG')
        } else { $ok = $code -eq 7 -and $out -contains 'ARG[-Da=b c]' -and $out -contains 'ARG[-jar]' -and -not ($out -match 'ERROR') }
        Check "${s}_java_$v" $ok
    }
}
$p = New-Case 'a ^ b'; chcp.com 437 | Out-Null; Start-Bat $p
Check 'caret_in_script_path' ($out -contains 'ARG[-Dsun.stdout.encoding=cp437]' -and $code -eq 7 -and -not $err)
chcp.com 437 | Out-Null

Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
if ($script:failed) { exit 1 }
'ALL PASS'
