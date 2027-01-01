# Tests the example pipeline tools/sbom/gitlab/sbom.gitlab-ci.yml (docs/sbom-gitlab.md). closed-network.ps1 starts it in
# the copy of the repository, with the network blocked. There is no GitLab here:
# - This script runs the commands of each job in the same way as the GitLab Runner (shells/powershell.go in its source).
# - GitLabPackages.java is the substitute for the package registry.
param(
    [Parameter(Mandatory)][string]$Kit,
    [Parameter(Mandatory)][string]$Generator,
    [Parameter(Mandatory)][string]$MavenMirror,
    [int]$Port = 18081
)
$ErrorActionPreference = 'Stop'
$api = "http://127.0.0.1:$Port/api/v4"
$log = "$([IO.Path]::GetTempPath())/gitlab-packages.log"

# GitLab reads the file with the same library of Ruby.
$pipeline = ruby -ryaml -rjson -e 'puts JSON.generate(YAML.safe_load(File.read(ARGV[0]), aliases: true))' tools/sbom/gitlab/sbom.gitlab-ci.yml | ConvertFrom-Json -AsHashtable
if (-not $pipeline) { throw 'cannot read the pipeline' }

# Runs a job and gives its exit code. The runner examines $? after each command, and sends all commands to the standard
# input of the shell.
function Invoke-Job([string]$Name, [string]$Shell, [hashtable]$Variables = @{}, [switch]$WithoutBuild) {
    Write-Host "== $Name in $Shell $($Variables | ConvertTo-Json -Compress)"
    $check = 'if(!$?) { Exit &{if($LASTEXITCODE) {$LASTEXITCODE} else {1}} }'
    $commands = @($pipeline[$Name].script)
    if ($WithoutBuild) {
        # The products of the first job are there, and a build takes one minute.
        $build = @($commands | Where-Object { $_ -match '^\.\\mvnw' })
        if ($build.Count -ne 1) { throw "$Name has $($build.Count) commands that build, expected 1" }
        $commands = $commands | Where-Object { $_ -ne $build[0] }
    }
    $stop = if ($Shell -eq 'pwsh') { '$ErrorActionPreference = "Stop"' }
    $text = (@('& {', '', $stop) + @($commands | ForEach-Object { $_.Trim(); $check; '' }) + @('}', '')) -join "`r`n"

    $values = $pipeline.variables.Clone()
    $addresses = @{ SBOM_MAVEN_MIRROR = $MavenMirror; SBOM_KIT = $Kit.Replace('\', '/'); SBOM_GENERATOR = $Generator.Replace('\', '/') }
    foreach ($key in $addresses.Keys) { if (-not $values.Contains($key)) { throw "the pipeline has no variable $key" } }
    $ofGitLab = @{ CI_API_V4_URL = $api; CI_PROJECT_ID = '7'; CI_JOB_TOKEN = 'test-token'; CI_COMMIT_TAG = '' }
    foreach ($table in $addresses, $ofGitLab, $Variables) { foreach ($key in $table.Keys) { $values[$key] = $table[$key] } }
    foreach ($key in $values.Keys) { Set-Item "env:$key" $values[$key] }

    # The runner deletes the files of the last job. The products stay here.
    if (Test-Path target) { Remove-Item -Recurse -Force target }
    $options = '-NoProfile', '-NoLogo', '-InputFormat', 'text', '-OutputFormat', 'text', '-NonInteractive', '-ExecutionPolicy', 'Bypass'
    if ($Shell -eq 'pwsh') {
        $start = "`$OutputEncoding = [console]::InputEncoding = [console]::OutputEncoding = New-Object System.Text.UTF8Encoding`r`npwsh -NoProfile -NonInteractive -Command -`r`n$check"
        $text | pwsh @options -EncodedCommand ([Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($start))) | Out-Host
    } else {
        $text | powershell @options -Command - | Out-Host
    }
    Write-Host "exit code $LASTEXITCODE"
    $LASTEXITCODE
}

function Assert([string]$What, [bool]$Correct) {
    if (-not $Correct) { throw "gitlab-example: $What" }
    Write-Host "ok: $What"
}
function Get-Requests([string]$Pattern) { @(Get-Content $log | Where-Object { $_ -match $Pattern }) }
function Get-Faults { @(([xml](Get-Content -Raw target/known-faults.xml)).SelectNodes('//testcase[failure]')) }

# Three project configurations. The fault data changes each week, so the tests do not use our accepted faults file.
$project = Get-Content -Raw distribution/sbom/project.json | ConvertFrom-Json -AsHashtable
function Save-Project([string]$Name, [hashtable]$Changes) {
    $changed = $project.Clone()
    $changed.Remove('acceptedFaults')
    foreach ($field in $Changes.Keys) { $changed[$field] = $Changes[$field] }
    $changed | ConvertTo-Json | Set-Content "distribution/sbom/$Name.json"
    @{ SBOM_CONFIG = "distribution/sbom/$Name.json" }
}
$nothingAccepted = Save-Project 'test-nothing-accepted' @{}
$allAccepted = Save-Project 'test-all-accepted' @{ acceptedFaults = 'test-all-accepted.toml' }
# With this prefix, the first product has our own bundles as bundles with no library identity, and the last one does not.
$unidentified = Save-Project 'test-unidentified' @{ ownBundlePrefix = 'com.kk.pde.ds.spike.'; libraryIdentities = 'test-no-entries.json' }
Set-Content distribution/sbom/test-no-entries.json '{"bundles": []}'

$server = Start-Process "$env:JAVA_HOME/bin/java" "`"$PSScriptRoot/GitLabPackages.java`"", $Port -PassThru -RedirectStandardOutput $log
try {
    for ($i = 0; $i -lt 60 -and -not (Test-Connection 127.0.0.1 -TcpPort $Port -Quiet -TimeoutSeconds 1); $i++) { Start-Sleep -Milliseconds 250 }

    Assert 'only the build job gives a warning, and only for the exit code 4' ("$($pipeline['sbom'].allow_failure.exit_codes)" -eq '4' -and
        -not $pipeline['sbom-release'].Contains('allow_failure') -and -not $pipeline['sbom-old-releases'].Contains('allow_failure'))

    $code = Invoke-Job 'sbom' 'powershell' $nothingAccepted
    Assert 'a new known fault gives the exit code 4 to the runner' ($code -eq 4)
    Assert 'the JUnit report has the known faults' ((Get-Faults).Count -gt 0)
    Assert 'there is an SBOM for each product' ((Get-Item target/sbom/*.cdx.json).Count -eq (Get-ChildItem distribution/target/products -Directory).Count)
    # closed-network.ps1 compares these SBOMs with the ones that the CI job made before.
    Copy-Item target/sbom distribution/target/sbom -Recurse
    (Get-Faults).name | ForEach-Object { ($_ -split ': ')[1].Split(' ')[0] } | Sort-Object -Unique |
        ForEach-Object { "[[IgnoredVulns]]`nid = `"$_`"`neffectiveUntil = $((Get-Date).AddYears(1).ToString('yyyy-MM-dd'))`nreason = `"Only for this test.`"" } |
        Set-Content distribution/sbom/test-all-accepted.toml

    $code = Invoke-Job 'sbom' 'pwsh' $unidentified -WithoutBuild
    Assert 'a bundle with no library identity in the first product stops the build job with the exit code 3' ($code -eq 3)

    # One product is sufficient for the other tests. This one has no npm library, so the scan does not read the npm data.
    Get-ChildItem distribution/target/products -Directory | Where-Object Name -ne 'com.kk.pde.ds.ecf.host.product' | Remove-Item -Recurse -Force

    $code = Invoke-Job 'sbom-old-releases' 'powershell' $nothingAccepted
    Assert 'with no stored release, the scheduled job fails' ($code -notin 0, 4)

    $code = Invoke-Job 'sbom-release' 'pwsh' ($nothingAccepted + @{ CI_COMMIT_TAG = 'v1.0.0' }) -WithoutBuild
    Assert 'a new known fault stops the release' ($code -eq 4)
    Assert 'a release that stopped has no stored SBOMs' ((Get-Requests '^PUT').Count -eq 0)

    $code = Invoke-Job 'sbom-release' 'powershell' ($allAccepted + @{ CI_COMMIT_TAG = 'v1.0.0'; CI_JOB_TOKEN = 'wrong' }) -WithoutBuild
    Assert 'the release fails if GitLab does not store the SBOMs' ($code -notin 0, 4)

    $code = Invoke-Job 'sbom-release' 'powershell' ($allAccepted + @{ CI_COMMIT_TAG = 'v1.0.0' }) -WithoutBuild
    Assert 'with no new known fault, the release passes' ($code -eq 0)
    $code = Invoke-Job 'sbom-release' 'pwsh' ($allAccepted + @{ CI_COMMIT_TAG = 'v1.1.0' }) -WithoutBuild
    Assert 'a second release passes' ($code -eq 0)
    Assert 'GitLab stores the SBOMs of the two releases' ((Get-Requests '^PUT .* 201$').Count -eq 2)

    # These jobs must not use the products.
    Rename-Item distribution/target no-target
    $code = Invoke-Job 'sbom-old-releases' 'powershell' $allAccepted
    Assert 'with no new known fault, the scheduled job passes' ($code -eq 0)
    $code = Invoke-Job 'sbom-old-releases' 'pwsh' $nothingAccepted
    Assert 'a new known fault in an old release gives the exit code 4' ($code -eq 4)
    Assert 'the scheduled job scans the two releases' (([xml](Get-Content -Raw target/known-faults.xml)).testsuites.testsuite.Count -eq 2)
    Rename-Item distribution/no-target target
} finally {
    Stop-Process $server
}
