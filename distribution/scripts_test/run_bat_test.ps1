# Tests the console log file of run.bat, the scripts of the ECF and spike products, and the console charset, with a fake java.exe. No build and no product is necessary.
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
        Console.WriteLine("DIR[" + Environment.CurrentDirectory + "]");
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

# The scripts of the ECF and spike products. FAKE_SPEC is the version that the fake java shows.
chcp.com 437 | Out-Null
$cp437 = '-Dstdout.encoding=cp437', '-Dstderr.encoding=cp437', '-Dsun.stdout.encoding=cp437', '-Dsun.stderr.encoding=cp437'

# The scripts in a product folder ($product) and in a source tree ($source). Each path has spaces and a caret.
function New-ProductCase([string]$Name) {
    $script:product = New-Case "$Name ^ box"
    $script:source = "$tmp\$Name ^ source\distribution"
    New-Item -ItemType Directory -Force "$source\scripts" | Out-Null
    Copy-Item "$scripts\*" "$source\scripts"
}

function Start-On([string]$Java, [string]$Dir, [string]$Script, [string]$Arguments = '') {
    $env:FAKE_SPEC = $Java; Start-Bat $Dir $Arguments -Script $Script; $env:FAKE_SPEC = ''
}

# All lines of the output, without the two last lines of the fake java. cmd can show the long form of a
# short path (RUNNER~1). Thus TMP replaces the path of the temporary folder.
function Get-Text {
    $lines = @($out | Where-Object { $_ -and $_ -ne 'OUT' -and $_ -notmatch '^CODE_FILE\[' })
    ($lines -replace ('[A-Za-z]:\\.*?' + [regex]::Escape((Split-Path -Leaf $tmp))), 'TMP') -join '|'
}

# True if the output is the label, and then a start of Java in the folder $Dir with the given arguments.
function Test-Start([string]$Label, [string]$Dir, [string[]]$Arguments = @()) {
    $folder = $Dir.Replace($tmp, 'TMP')
    $jar = "$folder\plugins\org.eclipse.osgi_1.jar"
    $want = @("Starting ${Label}: $jar", "DIR[$folder]")
    foreach ($a in $cp437 + $Arguments + @('-jar', $jar, '-configuration', 'configuration', '-console', '-consoleLog')) { $want += "ARG[$a]" }
    (Get-Text) -ceq ($want -join '|') -and $code -eq 7 -and ($err -join '|') -eq 'ERR'
}

# Each script starts its own product with its own label, and has its own minimum Java version.
New-ProductCase 'named'
foreach ($row in @(
        @('ecf-host', 'com.kk.pde.ds.ecf.host.product', 'ECF HOST', '17', '16'),
        @('ecf-consumer', 'com.kk.pde.ds.ecf.consumer.product', 'ECF CONSUMER', '17', '16'),
        @('spike-master', 'com.kk.pde.ds.spike.master.product', 'spike MASTER (App-1)', '17', '16'),
        @('spike-detail', 'com.kk.pde.ds.spike.detail.product', 'spike DETAIL (App-2)', '17', '16'))) {
    $s, $uid, $label, $java, $tooOld = $row
    $built = "$source\target\products\$uid\win32\win32\x86_64"
    New-Item -ItemType Directory -Force "$built\plugins" | Out-Null
    New-Item -ItemType File "$built\plugins\org.eclipse.osgi_1.jar" | Out-Null
    Start-On $java $product "run-$s.bat" '"-Da=b c"'
    Check "${s}_product_folder" (Test-Start $label $product @('-Da=b c'))
    Start-On $java "$source\scripts" "run-$s.bat" '"-Da=b c"'
    Check "${s}_source_tree" (Test-Start $label $built @('-Da=b c'))
    Start-On $tooOld $product "run-$s.bat"
    Check "${s}_java_$tooOld" ($code -eq 1 -and (Get-Text) -ceq "ERROR: This product needs Java $java or newer. The java on your PATH is Java $tooOld.")
}

# The Java check of launch-product.bat, with a script that is not one of the four.
New-ProductCase 'java check'
foreach ($java in '8', '17') {
    Set-Content -Encoding ASCII -LiteralPath "$product\run-test-$java.bat" -Value '@echo off', 'setlocal disabledelayedexpansion',
        'set "PRODUCT_UID=test.product"', 'set "PRODUCT_LABEL=TEST"', "set `"MIN_JAVA=$java`"",
        'set RUN_ARGS=%*', 'cd /d "%~dp0"', 'call .\launch-product.bat'
}
foreach ($row in @(
        @('17', 'stops', @('1.8', '9', '11', '16')),
        @('17', 'starts', @('17', '21', '100', '')),
        @('8', 'stops', @('1.7')),
        @('8', 'starts', @('1.8', '9', '17')))) {
    $java, $result, $specs = $row
    foreach ($v in $specs) {
        Start-On $v $product "run-test-$java.bat"
        $ok = if ($result -eq 'starts') { Test-Start 'TEST' $product } else {
            $code -eq 1 -and (Get-Text) -ceq "ERROR: This product needs Java $java or newer. The java on your PATH is Java $v."
        }
        Check "java_check_${java}_${result}_$v" $ok
    }
}

# Each argument reaches Java unchanged. cmd removes a caret that is not in quotes: one time before the
# script starts, and one time in the script.
New-ProductCase 'arguments'
Start-On '21' $product 'run-ecf-host.bat' '"-Da=b c" "-Dc=x^y" -Dq=\"x\" "-Dt=\"b  c\"" "-Dr=100 % z" "-Db=x!y!z" "-Dm=x^y!" "-Dw=x & y" -Dp=b(c) -Dz=x^^^^y'
Check 'product_arguments' (Test-Start 'ECF HOST' $product @('-Da=b c', '-Dc=x^y', '-Dq="x"', '-Dt="b  c"', '-Dr=100 % z', '-Db=x!y!z', '-Dm=x^y!', '-Dw=x & y', '-Dp=b(c)', '-Dz=x^y'))

$p = New-Case 'x! & (y)'; Start-On '21' $p 'run-ecf-host.bat'
Check 'product_folder_with_special_characters' (Test-Start 'ECF HOST' $p)

# Without the framework, the script tells the folder and the build command.
New-ProductCase 'no framework'
Remove-Item -LiteralPath "$product\plugins\org.eclipse.osgi_1.jar"
$hint = 'Hint: run "mvnw.cmd clean verify" from the project root first.'
Start-On '21' $product 'run-ecf-host.bat'
Check 'no_framework_product_folder' ($code -eq 1 -and (Get-Text) -ceq "ERROR: Could not find org.eclipse.osgi jar in: $($product.Replace($tmp, 'TMP'))\plugins\|$hint")
Start-On '21' "$source\scripts" 'run-ecf-host.bat'
Check 'no_framework_source_tree' ($code -eq 1 -and (Get-Text) -ceq "ERROR: Could not find org.eclipse.osgi jar in: $($source.Replace($tmp, 'TMP'))\target\products\com.kk.pde.ds.ecf.host.product\win32\win32\x86_64\plugins\|$hint")

# The launcher gives the same charset properties as run.bat. It has no console log file.
$p = New-Case 'product charset'
foreach ($cp in 437, 65001, 932, 949, 950) {
    chcp.com $cp | Out-Null; Start-Bat $p '"-Da=b c"' -Script 'run-ecf-host.bat'
    $flags = @($out | Where-Object { $_ -match '^ARG\[-D.*(encoding|charset)=' }) -join ' '
    $want = if ($cp -ge 932 -and $cp -le 950) { "ARG[-Dconsole.charset=MS$cp]" } else {
        $c = if ($cp -eq 437) { 'cp437' } else { 'UTF-8' }
        "ARG[-Dstdout.encoding=$c] ARG[-Dstderr.encoding=$c] ARG[-Dsun.stdout.encoding=$c] ARG[-Dsun.stderr.encoding=$c]"
    }
    Check "product_charset_$cp ($flags)" ($flags -eq $want -and $out -contains 'ARG[-Da=b c]' -and $out -contains 'ARG[-jar]' -and $code -eq 7 -and -not (Test-Path "$p\logs"))
}

$p = New-Case 'a ^ b'; chcp.com 437 | Out-Null; Start-Bat $p
Check 'caret_in_script_path' ($out -contains 'ARG[-Dsun.stdout.encoding=cp437]' -and $code -eq 7 -and -not $err)
chcp.com 437 | Out-Null

Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
if ($script:failed) { exit 1 }
'ALL PASS'
