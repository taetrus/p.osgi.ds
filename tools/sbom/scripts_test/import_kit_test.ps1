# Tests the command line of import-kit.ps1. No network is necessary: a substitute for curl.exe writes the files.
# Run in Windows PowerShell 5.1: powershell -ExecutionPolicy Bypass -File tools\sbom\scripts_test\import_kit_test.ps1
Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
$importKit = (Resolve-Path "$PSScriptRoot\..\import-kit.ps1").Path
$tmp = Join-Path ([IO.Path]::GetTempPath()) ('import kit test ' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory $tmp | Out-Null
$script:failed = $false

# One small ZIP file for each ecosystem. The substitute gives it with the date of the server.
foreach ($ecosystem in 'Maven', 'npm') {
    $zip = [IO.Compression.ZipFile]::Open("$tmp/$ecosystem.zip", 'Create')
    $zip.CreateEntry("$ecosystem.json").Open().Dispose()
    $zip.Dispose()
}
$serverDate = @{ Maven = '2026-12-30T23:59:00Z'; npm = '2026-12-31T00:01:00Z' }

# PowerShell finds a function before a program, so import-kit.ps1 starts this substitute. The variables have no prefix,
# because $script: is the scope of import-kit.ps1 here. It knows the address of each
# file of the kit. $broken is a part of the address that gives an error and an incomplete file. $page is a
# part of the address that gives a page in place of the file. $emptyList is the content of the two SPDX files.
function curl.exe {
    $url = $args[-1]
    $file = $args[[array]::IndexOf($args, '-o') + 1]
    New-Item -ItemType Directory -Force (Split-Path $file) | Out-Null
    if ($broken -and $url.Contains($broken)) {
        Set-Content -LiteralPath $file 'incomplete'
        $global:LASTEXITCODE = 18
        return
    }
    $global:LASTEXITCODE = 0
    if ($page -and $url.Contains($page)) {
        Set-Content -LiteralPath $file '<html>Log in</html>'
    } elseif ($url -like '*/osv-scanner_windows_amd64.exe') {
        Set-Content -LiteralPath $file 'not the scanner'
    } elseif ($url -like '*/CBI-p2-SBOM-Products-Updates-*.zip') {
        Copy-Item -LiteralPath "$tmp/Maven.zip" $file
    } elseif ($url -match '^https://spdx\.org/licenses/(licenses|exceptions)\.json$') {
        Set-Content -LiteralPath $file $(if ($emptyList) { $emptyList } else { "{ `"$($Matches[1])`": [ 1 ] }" })
    } elseif ($url -match '^https://osv-vulnerabilities\.storage\.googleapis\.com/(Maven|npm)/all\.zip$') {
        Copy-Item -LiteralPath "$tmp\$($Matches[1]).zip" $file
        (Get-Item -LiteralPath $file).LastWriteTimeUtc = [DateTimeOffset]::Parse($serverDate[$Matches[1]]).UtcDateTime
    }
}

# Runs import-kit.ps1. Sets $script:out and $script:code.
function Start-ImportKit {
    $global:LASTEXITCODE = 0
    $parameters = $args[0]
    $script:out = @(& $importKit @parameters 6>&1 | ForEach-Object { "$_" -split "`n" })
    $script:code = $global:LASTEXITCODE
}

function Get-Files([string]$Folder) {
    $root = (Get-Item -LiteralPath $Folder).FullName
    @(Get-ChildItem -LiteralPath $Folder -Recurse -File | ForEach-Object { $_.FullName.Substring($root.Length + 1).Replace('\', '/') } | Sort-Object) -join ' '
}

function Check([string]$Name, [bool]$Ok) {
    if ($Ok) { "PASS $Name" } else {
        $script:failed = $true
        "FAIL $Name code=$script:code"; "  out: $($script:out -join ' | ')"
    }
}

# The monthly update has only the fault data, its date and its checksums. The date is the older one of the two files.
# The folder is relative to the current location of PowerShell, which is not the current folder of .NET.
Set-Location -LiteralPath $tmp
$update = "$tmp/update"
Start-ImportKit @{ Folder = 'update'; Update = $true }
Check 'update_has_only_the_fault_data' ($code -eq 0 -and (Get-Files $update) -ceq 'checksums-fault-data.txt fault-data-date.txt osv-scalibr/Maven/all.zip osv-scalibr/npm/all.zip')
Check 'update_has_the_older_date' ((Get-Content -Raw -LiteralPath "$update/fault-data-date.txt").Trim() -ceq '2026-12-30')

# A failed download gives an error with the address. Neither a kit nor an incomplete folder stays.
function Test-NoKit([string]$Message) {
    $code -eq 1 -and ($out -join ' ').Contains($Message) -and -not (Get-ChildItem -LiteralPath $tmp -Directory | Where-Object { $_.Name -like 'failed*' })
}
$broken = 'npm/all.zip'
Start-ImportKit @{ Folder = 'failed'; Update = $true }
Check 'failed_download_leaves_no_kit' (Test-NoKit 'https://osv-vulnerabilities.storage.googleapis.com/npm/all.zip')
$broken = ''

# A proxy can give a login page in place of the file, and curl.exe then reports success.
$page = 'Maven/all.zip'
Start-ImportKit @{ Folder = 'failed'; Update = $true }
Check 'page_in_place_of_the_file_leaves_no_kit' (Test-NoKit 'https://osv-vulnerabilities.storage.googleapis.com/Maven/all.zip')
$page = ''

# An existing folder stays as it is.
New-Item -ItemType Directory "$tmp/old" | Out-Null
Set-Content -LiteralPath "$tmp/old/notes.txt" 'notes'
Start-ImportKit @{ Folder = 'old'; Update = $true }
Check 'existing_folder_stays' ($code -eq 1 -and ($out -join ' ').Contains('already exists') -and (Get-Files "$tmp/old") -ceq 'notes.txt')

# The files of a run that somebody stopped do not get into the next kit.
New-Item -ItemType Directory "$tmp/next.incomplete" | Out-Null
Set-Content -LiteralPath "$tmp/next.incomplete/old.zip" 'old'
Start-ImportKit @{ Folder = 'next'; Update = $true }
Check 'files_of_a_stopped_run_are_gone' ($code -eq 0 -and (Get-Files "$tmp/next") -ceq (Get-Files $update) -and -not (Test-Path -LiteralPath "$tmp/next.incomplete"))

# After the transfer, -Check examines each file. Each case damages its own copy of the update.
function Test-Transfer([string]$Name, [scriptblock]$Damage, [int]$ExpectedCode, [string[]]$Expected) {
    Copy-Item -Recurse -LiteralPath $update "$tmp/$Name"
    & $Damage "$tmp/$Name"
    Start-ImportKit @{ Folder = $Name; Update = $true; Check = $true }
    $problems = @($out | Where-Object { $_ -like '  - *' } | ForEach-Object { $_.Substring(4) })
    Check $Name ($code -eq $ExpectedCode -and ($problems -join '|') -ceq ($Expected -join '|'))
}
Test-Transfer 'check_accepts_a_good_transfer' { } 0 @()
Check 'check_tells_the_date' (($out -join ' ').Contains('is complete') -and ($out -join ' ').Contains('2026-12-30'))
Test-Transfer 'check_finds_a_changed_file' { param($kit) Set-Content -LiteralPath "$kit/fault-data-date.txt" '2027-01-31' } 1 'fault-data-date.txt changed or is not complete'
Test-Transfer 'check_finds_an_incomplete_file' {
    param($kit)
    $bytes = [IO.File]::ReadAllBytes("$kit/osv-scalibr/npm/all.zip")
    [IO.File]::WriteAllBytes("$kit/osv-scalibr/npm/all.zip", $bytes[0..($bytes.Length - 2)])
} 1 'osv-scalibr/npm/all.zip changed or is not complete'
Test-Transfer 'check_finds_each_missing_file' {
    param($kit)
    Remove-Item -LiteralPath "$kit/osv-scalibr/Maven/all.zip", "$kit/fault-data-date.txt"
} 1 'osv-scalibr/Maven/all.zip is missing', 'fault-data-date.txt is missing'
Test-Transfer 'check_finds_a_missing_list' { param($kit) Remove-Item -LiteralPath "$kit/checksums-fault-data.txt" } 1 'checksums-fault-data.txt is missing'
Test-Transfer 'check_finds_an_incomplete_list' {
    param($kit)
    $lines = [IO.File]::ReadAllLines("$kit/checksums-fault-data.txt")
    [IO.File]::WriteAllLines("$kit/checksums-fault-data.txt", [string[]] $lines[0..1])
} 1 'checksums-fault-data.txt has no checksum of fault-data-date.txt'
Start-ImportKit @{ Folder = 'no-such-kit'; Update = $true; Check = $true }
Check 'check_needs_a_folder' ($code -eq 1 -and ($out -join ' ').Contains('no-such-kit'))

# The full kit. The real scanner has the checksum of its publisher, and the substitute gives a different file.
Start-ImportKit @{ Folder = 'failed' }
Check 'scanner_with_a_wrong_checksum_leaves_no_kit' (Test-NoKit 'does not have the SHA-256 that its publisher gives')

# An SPDX file without its list is not correct, also if it is correct JSON. curl.exe reports success for an empty file.
foreach ($emptyList in ' ', '{ "error": "blocked" }') {
    Start-ImportKit @{ Folder = 'failed' }
    Check "spdx_file_without_a_list_leaves_no_kit ($emptyList)" (Test-NoKit 'https://spdx.org/licenses/licenses.json did not give a correct file')
}
$emptyList = ''

# The generator has the same build as the profile sbom, so the pom gives the address of its ZIP file.
$pom = '<project><properties><sbom.generator.repository>https://download.example.org/nightly/N1/</sbom.generator.repository></properties></project>'
Set-Content -LiteralPath "$tmp/pom.xml" $pom
$broken = 'https://download.example.org/nightly/N1/CBI-p2-SBOM-Products-Updates-N1.zip'
Start-ImportKit @{ Folder = 'failed'; Pom = 'pom.xml' }
Check 'generator_comes_from_the_pom' (Test-NoKit $broken)
$broken = ''
Set-Content -LiteralPath "$tmp/pom.xml" '<project/>'
Start-ImportKit @{ Folder = 'failed'; Pom = 'pom.xml' }
Check 'pom_without_a_generator_leaves_no_kit' (Test-NoKit 'no property sbom.generator.repository in')

# A monthly update is not a full kit.
Start-ImportKit @{ Folder = 'update'; Check = $true }
Check 'check_of_a_full_kit_needs_the_tools' ($code -eq 1 -and $out -ccontains '  - checksums-tools.txt is missing')

# The start with -File, as in the document, in a new process. It has the default pom and gives the exit code.
$out = @(& (Get-Process -Id $PID).Path -NoProfile -ExecutionPolicy Bypass -File $importKit update -Check)
$code = $LASTEXITCODE
Check 'start_with_file_uses_the_default_pom' ($code -eq 1 -and $out -ccontains '  - checksums-tools.txt is missing')

# A full kit gets a new monthly update: a copy of the update into the kit, as in docs/sbom-closed-network.md.
Set-Content -LiteralPath "$tmp/pom.xml" $pom
Copy-Item -Recurse -LiteralPath $update "$tmp/kit"
$sums = foreach ($name in 'osv-scanner.exe', 'generator/CBI-p2-SBOM-Products-Updates-N1.zip', 'spdx/licenses/licenses.json', 'spdx/licenses/exceptions.json') {
    New-Item -ItemType Directory -Force (Split-Path "$tmp/kit/$name") | Out-Null
    Set-Content -LiteralPath "$tmp/kit/$name" $name
    "$((Get-FileHash -LiteralPath "$tmp/kit/$name").Hash.ToLowerInvariant())  $name"
}
Set-Content -LiteralPath "$tmp/kit/checksums-tools.txt" $sums
$serverDate = @{ Maven = '2027-01-30T12:00:00Z'; npm = '2027-01-31T12:00:00Z' }
Start-ImportKit @{ Folder = 'new-update'; Update = $true }
Copy-Item new-update/fault-data-date.txt kit
Start-ImportKit @{ Folder = 'kit'; Check = $true; Pom = 'pom.xml' }
Check 'check_finds_a_partial_update' ($code -eq 1 -and $out -ccontains '  - fault-data-date.txt changed or is not complete')
Copy-Item new-update/* kit -Recurse -Force
Start-ImportKit @{ Folder = 'kit'; Update = $true; Check = $true }
Check 'check_accepts_the_new_fault_data_in_the_kit' ($code -eq 0 -and ($out -join ' ').Contains('2027-01-30'))
# This kit has no real scanner. It is the same as an old scanner after a change of the version in import-kit.ps1.
Start-ImportKit @{ Folder = 'kit'; Check = $true; Pom = 'pom.xml' }
Check 'check_finds_only_the_wrong_scanner' ($code -eq 1 -and (@($out -like '  - *') -join '|') -ceq '  - osv-scanner.exe is not version 2.8.1')

# After a change of the generator in the pom, the kit does not agree with the profile.
Set-Content -LiteralPath "$tmp/pom.xml" $pom.Replace('N1', 'N2')
Start-ImportKit @{ Folder = 'kit'; Check = $true; Pom = 'pom.xml' }
Check 'check_finds_a_kit_with_an_old_generator' ($code -eq 1 -and $out -ccontains '  - generator/CBI-p2-SBOM-Products-Updates-N2.zip is missing')

Set-Location $PSScriptRoot
Remove-Item -Recurse -Force -LiteralPath $tmp
if ($script:failed) { exit 1 }
'ALL PASS'
