# Shows that gitlab-example.ps1 finds mistakes in the example pipeline tools/sbom/gitlab/sbom.gitlab-ci.yml. Each run puts
# one mistake into a copy of the pipeline. The test must then fail at the check that the list below gives. CI does not run
# this script. Run it on macOS with PowerShell 7, after a change of the pipeline or of its test (docs/sbom-gitlab.md, Tests).
$ErrorActionPreference = 'Stop'
if (-not $IsMacOS) { throw 'this script has substitutes only for macOS' }

# The mistake, the check that must find it, and the changes: the old text, the new text, the old text, ...
$mistakes = @(
    , @('a command after the scan in the same entry', 'a new known fault gives the exit code 4 to the runner',
        'scan target/sbom --kit $env:SBOM_KIT --config $env:SBOM_CONFIG -o target/known-faults.xml',
        'scan target/sbom --kit $env:SBOM_KIT --config $env:SBOM_CONFIG -o target/known-faults.xml; Write-Host done')
    , @('a command after the build in the same entry', 'a build that fails stops the job',
        '-DskipTests -Psbom', '-DskipTests -Psbom; Write-Host done')
    , @('a loop that does not examine the exit code', 'a bundle with no library identity in the first product stops the build job',
        'if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }', '')
    , @('the exit code 3 of the build job is also a warning', 'only the build job gives a warning, and only for the exit code 4',
        '    exit_codes: 4', '    exit_codes: [3, 4]')
    , @('the release job gives only a warning', 'only the build job gives a warning, and only for the exit code 4',
        '  artifacts: *result', "  allow_failure: true`n  artifacts: *result")
    , @('the release job has no setting for the exit codes', 'each job has the setting that the GitLab Runner requires',
        "sbom-release:`n  tags: [windows]`n  variables: *runner`n", "sbom-release:`n  tags: [windows]`n")
    , @('a wrong name of the merge request event', 'a merge request and the default branch start the build job',
        '"merge_request_event"', '"merge_request"')
    , @('the release job starts only for one tag', 'a tag starts the release job',
        '- if: $CI_COMMIT_TAG', '- if: $CI_COMMIT_TAG == "release"')
    , @('no JUnit report', 'the merge request and the release show the JUnit report',
        "    reports:`n      junit: target/known-faults.xml`n", '')
    , @('a wrong path of an artifact', 'GitLab gets each artifact of sbom',
        'paths: [target/sbom/, ', 'paths: [target/sboms/, ')
    , @('the release job stores the SBOMs before the scan', 'a release that stopped has no stored SBOMs',
        "    - *scan`n    # The package", '    # The package',
        "`$env:CI_JOB_TOKEN }`n  artifacts: *result", "`$env:CI_JOB_TOKEN }`n    - *scan`n  artifacts: *result")
    , @('the scheduled job does not use the Maven settings', 'with no new known fault, the scheduled job passes',
        "    - *prepare`n    - |`n      `$packages", "    - |`n      `$packages")
    , @('the scheduled job also reads packages with a similar name', 'with no new known fault, the scheduled job passes',
        " | Where-Object name -eq 'release-sboms'", '')
    , @('the scheduled job does not read all pages of the list', 'the scheduled job scans the two releases',
        '$page = 1; $true; $page++', '$page = 1; $page -le 2; $page++')
)

$repo = (Resolve-Path "$PSScriptRoot/../..").Path
$products = foreach ($product in 'com.kk.pde.ds.ecf.host.product', 'com.kk.pde.ds.spike.master.product') {
    "distribution/target/products/$product", "distribution/target/sbom-raw/$product"
}
foreach ($file in @('import-kit', 'tools/sbom/target/sbom.jar') + $products) {
    if (-not (Test-Path "$repo/$file")) { throw "$file is missing. Make the SBOMs of the products and the import kit first (docs/sbom.md)" }
}
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = /usr/libexec/java_home -v 21 }
$work = "$([IO.Path]::GetTempPath())gitlab-mistakes-$PID"

# Makes a copy of the files that the test needs, with the changes in the pipeline.
function New-Copy([string]$Copy, [string[]]$Changes) {
    foreach ($path in @('pom.xml', '.github/verify-windows', 'tools/sbom/gitlab', 'distribution/sbom') + $products) {
        New-Item -ItemType Directory -Force (Split-Path "$Copy/$path") | Out-Null
        Copy-Item -Recurse "$repo/$path" "$Copy/$path"
    }
    New-Item -ItemType Directory "$Copy/tmp" | Out-Null
    # The substitutes do no build. As the real programs, they fail without the pom or without the Maven settings.
    Set-Content "$Copy/mvnw.cmd" "#!/bin/sh`n[ -f pom.xml ]"
    Set-Content "$Copy/tools/sbom/sbom.bat" @"
#!/bin/sh
if [ ! -f tools/sbom/target/sbom.jar ]; then
  [ "`$MAVEN_ARGS" = "-s tools/sbom/gitlab/settings.xml" ] || { echo "the build of the SBOM tool has no Maven settings"; exit 1; }
  mkdir -p tools/sbom/target && cp "$repo/tools/sbom/target/sbom.jar" tools/sbom/target/
fi
exec "`$JAVA_HOME/bin/java" -jar tools/sbom/target/sbom.jar "`$@"
"@
    chmod +x "$Copy/mvnw.cmd" "$Copy/tools/sbom/sbom.bat"

    $file = "$Copy/tools/sbom/gitlab/sbom.gitlab-ci.yml"
    # On macOS, PowerShell reads the path with "\" as the name of a module.
    $text = (Get-Content -Raw $file).Replace('tools\sbom\sbom.bat', './tools/sbom/sbom.bat')
    for ($i = 0; $i -lt $Changes.Count; $i += 2) {
        if ($text.Split($Changes[$i]).Count -ne 2) { throw "the pipeline does not contain this text exactly one time: $($Changes[$i])" }
        $text = $text.Replace($Changes[$i], $Changes[$i + 1])
    }
    [IO.File]::WriteAllText($file, $text)
}

try {
    # macOS has no Windows PowerShell.
    New-Item -ItemType Directory "$work/bin" | Out-Null
    foreach ($name in 'pwsh', 'powershell') { New-Item -ItemType SymbolicLink "$work/bin/$name" -Target "$PSHOME/pwsh" | Out-Null }
    $env:PATH = "$work/bin:$env:PATH"

    # Run 0 has no mistake. Without it, a fault of the setup looks like a mistake that the test found.
    New-Copy "$work/0" @()
    for ($n = 1; $n -le $mistakes.Count; $n++) { New-Copy "$work/$n" ($mistakes[$n - 1] | Select-Object -Skip 2) }

    # Each run has its own files, temporary folder and port.
    $results = @{}
    0..$mistakes.Count | ForEach-Object -ThrottleLimit 5 -Parallel {
        Set-Location "$using:work/$_"
        $test = "try { .github/verify-windows/gitlab-example.ps1 -Kit '$using:repo/import-kit' -Generator none -MavenMirror https://example.invalid -Port $(18082 + $_) } catch { `"failed: `$_`"; exit 1 }"
        $output = @(env "TMPDIR=$PWD/tmp/" pwsh -NoProfile -Command $test 2>&1)
        @{ Run = $_; Passed = $LASTEXITCODE -eq 0; Output = $output }
    } | ForEach-Object { $results[$_.Run] = $_ }

    if (-not $results[0].Passed) {
        $results[0].Output | Select-Object -Last 20 | Out-Host
        throw 'the test fails without a mistake'
    }
    Write-Host 'ok: the test passes without a mistake'
    $notFound = 0
    for ($n = 1; $n -le $mistakes.Count; $n++) {
        $mistake, $check, $null = $mistakes[$n - 1]
        $result = $results[$n]
        if (-not $result.Passed -and "$($result.Output[-1])".StartsWith("failed: gitlab-example: $check")) { Write-Host "ok: $mistake"; continue }
        $notFound++
        Write-Host "NOT FOUND: $mistake. The test $(if ($result.Passed) { 'passed' } else { 'failed' }). It must fail at this check: $check. The last lines:"
        $result.Output | Select-Object -Last 5 | ForEach-Object { Write-Host "  $_" }
    }
    Write-Host "$($mistakes.Count) mistakes, $notFound not found"
    if ($notFound) { exit 1 }
} finally {
    if (Test-Path $work) { Remove-Item -Recurse -Force $work }
}
