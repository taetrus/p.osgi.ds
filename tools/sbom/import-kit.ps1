# Makes the import kit: the folder with which a closed network makes and scans SBOMs. The closed network also needs its
# Maven mirror (docs/sbom-closed-network.md).
# Windows PowerShell 5.1 and curl.exe do the work. Both are a part of Windows.
#   powershell -ExecutionPolicy Bypass -File tools\sbom\import-kit.ps1 import-kit
# -Update: only the fault data, its date and its checksums, for the monthly update.
# -Check: examines the files of the folder after the transfer, and downloads nothing.
# -Pom: the pom with the profile sbom, if it is not distribution/pom.xml. It pins the build of the generator, so this
# script does not name one.
param(
    [Parameter(Mandatory)][string]$Folder,
    [switch]$Update,
    [switch]$Check,
    [string]$Pom
)
$ErrorActionPreference = 'Stop'
# Not a default in "param": Windows PowerShell 5.1 does not know $PSScriptRoot there if it starts with -File.
if (-not $Pom) { $Pom = "$PSScriptRoot/../../distribution/pom.xml" }
Add-Type -AssemblyName System.IO.Compression.FileSystem

# The checksum comes from osv-scanner_SHA256SUMS of the release. Change the two together, and also the commands for
# macOS in docs/sbom.md.
$scannerVersion = '2.8.1'
$scannerSha256 = 'aa70d283726977941ff7a0f227601f763b359b68d81f24e8514e7fe7b90809af'

# The files of the kit, and the address of each. The commands "sbom scan" and "sbom view" read the scanner and the fault data.
$dateFile = 'fault-data-date.txt'
$faultData = [ordered]@{
    'osv-scalibr/Maven/all.zip' = 'https://osv-vulnerabilities.storage.googleapis.com/Maven/all.zip'
    'osv-scalibr/npm/all.zip' = 'https://osv-vulnerabilities.storage.googleapis.com/npm/all.zip'
}
function Get-ToolAddresses {
    $property = ([xml] [IO.File]::ReadAllText((Resolve-Path -LiteralPath $Pom).ProviderPath)).SelectSingleNode("//*[local-name()='sbom.generator.repository']")
    if (-not $property) { throw "no property sbom.generator.repository in $Pom" }
    $repository = $property.InnerText.Trim().TrimEnd('/')
    $generator = "CBI-p2-SBOM-Products-Updates-$($repository.Split('/')[-1]).zip"
    [ordered]@{
        'osv-scanner.exe' = "https://github.com/google/osv-scanner/releases/download/v$scannerVersion/osv-scanner_windows_amd64.exe"
        "generator/$generator" = "$repository/$generator"
        'spdx/licenses/licenses.json' = 'https://spdx.org/licenses/licenses.json'
        'spdx/licenses/exceptions.json' = 'https://spdx.org/licenses/exceptions.json'
    }
}

# Two lists, so that a copy of the monthly update into the kit replaces the list of the fault data and no other list.
$faultDataList = 'checksums-fault-data.txt'
$toolsList = 'checksums-tools.txt'

function Save-File([string]$Url, [string]$Name) {
    Write-Host "Download $Url"
    # -R keeps the date of the server.
    curl.exe -fsSLR --retry 3 --create-dirs -o "$work/$Name" $Url
    if ($LASTEXITCODE -ne 0) { throw "the download of $Url failed, curl.exe gave the exit code $LASTEXITCODE" }
    # A proxy can give a login page in place of the file.
    try {
        if ($Name -like '*.zip') { [IO.Compression.ZipFile]::OpenRead("$work/$Name").Dispose() }
        if ($Name -like '*.json') {
            # licenses.json has the list "licenses", and exceptions.json the list "exceptions".
            $list = [IO.Path]::GetFileNameWithoutExtension($Name)
            if (-not ([IO.File]::ReadAllText("$work/$Name") | ConvertFrom-Json).$list) { throw "it has no list $list" }
        }
    } catch { throw "$Url did not give a correct file: $($_.Exception.Message)" }
}

function Save-Checksums([string]$List, [string[]]$Names) {
    $lines = foreach ($name in $Names) { "$((Get-FileHash -LiteralPath "$work/$name").Hash.ToLowerInvariant())  $name`n" }
    [IO.File]::WriteAllText("$work/$List", -join $lines)
}

function Test-Scanner([string]$Kit) { (Get-FileHash -LiteralPath "$Kit/osv-scanner.exe").Hash -eq $scannerSha256 }

function Save-Tools {
    foreach ($name in $tools.Keys) { Save-File $tools[$name] $name }
    if (-not (Test-Scanner $work)) { throw "the scanner does not have the SHA-256 that its publisher gives: $scannerSha256" }
    Save-Checksums $toolsList $tools.Keys
}

function Save-FaultData {
    foreach ($name in $faultData.Keys) { Save-File $faultData[$name] $name }
    # The data does not tell its date. The older file gives it, so the date is never too new.
    $oldest = $faultData.Keys | ForEach-Object { (Get-Item -LiteralPath "$work/$_").LastWriteTimeUtc } | Sort-Object | Select-Object -First 1
    [IO.File]::WriteAllText("$work/$dateFile", $oldest.ToString('yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture) + "`n")
    Save-Checksums $faultDataList (@($faultData.Keys) + $dateFile)
}

# Gives one line for each problem. The names do not come from the list, because the list can be incomplete too.
function Find-Problems([string]$List, [string[]]$Names) {
    if (-not (Test-Path -LiteralPath "$Folder/$List" -PathType Leaf)) { return "$List is missing" }
    $checksums = @{}
    foreach ($line in [IO.File]::ReadAllLines("$Folder/$List")) {
        if ($line -match '^([0-9a-f]{64})  (.+)$') { $checksums[$Matches[2]] = $Matches[1] }
    }
    foreach ($name in $Names) {
        if (-not (Test-Path -LiteralPath "$Folder/$name" -PathType Leaf)) { "$name is missing" }
        elseif (-not $checksums[$name]) { "$List has no checksum of $name" }
        elseif ((Get-FileHash -LiteralPath "$Folder/$name").Hash -ne $checksums[$name]) { "$name changed or is not complete" }
    }
}

try {
    # .NET does not know the current location of PowerShell.
    $Folder = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Folder).TrimEnd('\', '/')
    if (-not $Update) { $tools = Get-ToolAddresses }

    if ($Check) {
        if (-not (Test-Path -LiteralPath $Folder -PathType Container)) { throw "no folder $Folder" }
        $problems = @()
        if (-not $Update) {
            $problems += @(Find-Problems $toolsList $tools.Keys)
            # The list of an old kit is correct for its old scanner.
            if (-not $problems -and -not (Test-Scanner $Folder)) { $problems += "osv-scanner.exe is not version $scannerVersion" }
        }
        $problems += @(Find-Problems $faultDataList (@($faultData.Keys) + $dateFile))
        if ($problems) { throw "do not use ${Folder}:`n  - $($problems -join "`n  - ")" }
        Write-Host "$Folder is complete. Its fault data is of $([IO.File]::ReadAllText("$Folder/$dateFile").Trim())."
        exit 0
    }

    if (Test-Path -LiteralPath $Folder) { throw "$Folder already exists. Delete it, or give a different folder." }
    # The folder gets its name only when it is complete. A run that somebody stopped can leave the incomplete folder.
    $work = "$Folder.incomplete"
    if (Test-Path -LiteralPath $work) { Remove-Item -Recurse -Force -LiteralPath $work }
    try {
        New-Item -ItemType Directory $work | Out-Null
        if (-not $Update) { Save-Tools }
        Save-FaultData
        Move-Item -LiteralPath $work $Folder
    } finally {
        if (Test-Path -LiteralPath $work) { Remove-Item -Recurse -Force -LiteralPath $work }
    }
    Write-Host "Wrote $Folder"
} catch {
    Write-Host "import-kit: $($_.Exception.Message)"
    exit 1
}
