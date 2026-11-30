# Copies its input to the console and to the console log file. run.bat uses it, because cmd.exe
# has no tee. It copies bytes, so a prompt without a line end shows immediately.
# -Prepare: deletes the old files (also old files of the exit code), makes the new file and prints its name and a unique ID.
# An error gives no output.
# run.bat gives the paths in CONSOLE_TEE_DIR and CONSOLE_TEE_FILE.
param([switch]$Prepare)
$ErrorActionPreference = 'Stop'

# C#, because PowerShell stops script code at Ctrl+C. The last lines of Java would be lost.
Add-Type -TypeDefinition @'
using System;
using System.IO;
using System.Security.AccessControl;

public static class ConsoleTee {
    public static void Run(string path) {
        Console.CancelKeyPress += delegate(object s, ConsoleCancelEventArgs e) { e.Cancel = true; };
        Stream input = Console.OpenStandardInput();
        Stream output = Console.OpenStandardOutput();
        FileStream file = null;
        try {
            // AppendData: Windows puts each write at the end, also with a second writer.
            // A buffer size of 1 keeps no data back, so a failed write leaves nothing to flush later.
            file = new FileStream(path, FileMode.Append, FileSystemRights.AppendData, FileShare.ReadWrite, 1, FileOptions.None);
        } catch (Exception e) {
            Console.Error.WriteLine("WARNING: cannot write the console log: " + e.Message);
        }
        byte[] block = new byte[8192];
        int n;
        while ((n = input.Read(block, 0, block.Length)) > 0) {
            output.Write(block, 0, n);
            output.Flush();
            if (file == null) {
                continue;
            }
            try {
                file.Write(block, 0, n);
                file.Flush();
            } catch (IOException e) {
                file = null; // for example a full disk: the console continues
                Console.Error.WriteLine("WARNING: cannot write the console log: " + e.Message);
            }
        }
    }
}
'@

if (-not $Prepare) {
    [ConsoleTee]::Run($env:CONSOLE_TEE_FILE)
    exit 0
}

$dir = $env:CONSOLE_TEE_DIR
[IO.Directory]::CreateDirectory($dir) | Out-Null
# A file that a second instance has open cannot be deleted. It stays.
Get-ChildItem -LiteralPath $dir |
    Where-Object { -not $_.PSIsContainer -and $_.Name -match '^console-\d{8}-\d{6}\.log$' } |
    Sort-Object Name -Descending | Select-Object -Skip 5 |
    ForEach-Object { Remove-Item -LiteralPath $_.FullName -Force -ErrorAction SilentlyContinue }
$name = 'console-' + (Get-Date).ToString('yyyyMMdd-HHmmss', [Globalization.CultureInfo]::InvariantCulture) + '.log'
(New-Object IO.FileStream((Join-Path $dir $name), [IO.FileMode]::Append, [IO.FileAccess]::Write, [IO.FileShare]::ReadWrite)).Dispose()
# Ctrl+C and "Y" stop run.bat before it deletes its file of the exit code. A new file can belong to
# a running start, so only files older than one day are deleted. An error must not stop the start.
try {
    Get-ChildItem -LiteralPath $env:TEMP -Filter 'console-tee-*.tmp' |
        Where-Object { $_.Name -match '^console-tee-[0-9a-f]{32}\.tmp$' -and $_.LastWriteTime -lt (Get-Date).AddDays(-1) } |
        Remove-Item -Force -ErrorAction SilentlyContinue
} catch { }
Write-Output ($name + ' ' + [Guid]::NewGuid().ToString('N'))
