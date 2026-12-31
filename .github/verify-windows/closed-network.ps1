# Tests docs/sbom-closed-network.md in the CI job "sbom": makes and scans the SBOM of the main product with the network
# blocked, an empty Maven repository and an empty generator cache. It uses only the import kit and a local web server.
# The web server is the Maven mirror. Its files come from the builds that this job did before, with a network.
# This script changes the firewall, so run it only on a computer of CI.
param([int]$Port = 18080)
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path "$PSScriptRoot/../..").Path
$kit = "$repo/import-kit"
$product = 'com.kk.pde.ds.product'
$test = "$env:RUNNER_TEMP/closed-network"
$mirror = "$test/mirror/maven2"
New-Item -ItemType Directory $mirror | Out-Null

function Assert-ExitCode([string]$What) { if ($LASTEXITCODE -ne 0) { throw "$What gave the exit code $LASTEXITCODE" } }

# The local Maven repository has the layout of a Maven server. These files are missing in it, or have a different name.
$local = "$HOME/.m2/repository"
Get-ChildItem $local | Where-Object Name -ne '.cache' | Copy-Item -Recurse -Destination $mirror
Get-ChildItem $mirror -Recurse -Filter 'maven-metadata-central.xml' | ForEach-Object { Copy-Item $_.FullName "$($_.DirectoryName)/maven-metadata.xml" }
# - The files that only the generator asks for, for example commonmark. Its cache puts "_" before each name.
$cache = (Get-Item -Force "$local/.cache/tycho/.sbom/https/repo.maven.apache.org/maven2").FullName
Get-ChildItem $cache -Recurse -File | ForEach-Object {
    $folder = $mirror + $_.DirectoryName.Substring($cache.Length)
    New-Item -ItemType Directory -Force $folder | Out-Null
    Copy-Item $_.FullName "$folder/$($_.Name.Substring(1))"
}
# - Maven itself, for the Maven Wrapper.
$maven = (Select-String '^distributionUrl=https://repo.maven.apache.org/maven2(/.+)$' "$repo/.mvn/wrapper/maven-wrapper.properties").Matches[0].Groups[1].Value.Trim()
curl.exe -fsSL --retry 3 --create-dirs -o "$mirror$maven" "https://repo.maven.apache.org/maven2$maven"
Assert-ExitCode 'the download of Maven'

function Get-KitFiles { @(Get-ChildItem $kit -Recurse | ForEach-Object FullName) }
$kitFiles = Get-KitFiles

# The settings of the document, with the addresses of this test.
$url = "http://127.0.0.1:$Port/maven2"
$settings = [regex]::Match((Get-Content -Raw "$repo/docs/sbom-closed-network.md"), '(?s)<settings>.*?</settings>').Value
foreach ($address in 'https://nexus.example.org/repository/maven', 'C:/sbom/import-kit', 'C:/sbom/generator') {
    if (-not $settings.Contains($address)) { throw "the settings in the document do not contain $address" }
}
$settings.Replace('https://nexus.example.org/repository/maven', $url).Replace('C:/sbom/import-kit', $kit.Replace('\', '/')).Replace('C:/sbom/generator', "$test/generator".Replace('\', '/')) | Set-Content "$test/settings.xml"
Expand-Archive (Get-Item "$kit/generator/*.zip").FullName "$test/generator"
git -C $repo worktree add --detach "$test/repository" HEAD
Assert-ExitCode 'git worktree'

Set-Content "$test/Probe.java" @'
import java.net.*;
public class Probe {
    public static void main(String[] hosts) {
        for (String host : hosts) {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(host, 443), 5000);
                System.out.println(host);
            } catch (Exception e) {
                System.err.println("  java.exe cannot connect to " + host + ": " + e);
            }
        }
    }
}
'@
# Gives the public servers that a program can reach. The last one needs no name server.
function Get-Reachable {
    $servers = 'repo.maven.apache.org', 'download.eclipse.org', 'spdx.org', 'api.osv.dev', '1.1.1.1'
    & "$env:JAVA_HOME/bin/java.exe" "$test/Probe.java" @servers | ForEach-Object { "java.exe: $_" }
    foreach ($server in $servers) {
        curl.exe -sS -o "$test/probe.txt" --max-time 10 "https://$server/"
        if ($LASTEXITCODE -eq 0) { "curl.exe: $server" }
    }
}

# The names and versions of all libraries in an SBOM, without our own bundles, because each build has its own version.
function Get-Libraries($Components) {
    foreach ($component in $Components) {
        if (-not $component.name.StartsWith('com.kk.pde.ds.')) { "$($component.name) $($component.version)" }
        Get-Libraries $component.components
    }
}
function Read-Libraries([string]$File) { @(Get-Libraries (Get-Content -Raw $File | ConvertFrom-Json).components | Sort-Object) }

$server = Start-Process "$env:JAVA_HOME/bin/jwebserver.exe" '-b', '127.0.0.1', '-p', $Port, '-d', (Resolve-Path "$test/mirror").Path -PassThru -RedirectStandardOutput "$test/mirror.log" -RedirectStandardError "$test/mirror-errors.log"
$rule = 'closed-network test'
try {
    $before = @(Get-Reachable)
    Write-Host "Before the block, 10 connections are possible: $($before.Count)"
    if ($before.Count -ne 10) { throw 'the test cannot prove the block, because a server was not available before it' }

    # The programs that run now keep their network, because the runner must stay connected to GitHub.
    $tested = 'java', 'jwebserver', 'curl', 'pwsh', 'powershell', 'cmd'
    Get-Process | Where-Object { $_.Path -and $_.Name -notin $tested } | Select-Object -ExpandProperty Path -Unique | ForEach-Object {
        # The firewall does not accept the path of each process of Windows.
        $program = $_
        try { New-NetFirewallRule -DisplayName $rule -Direction Outbound -Action Allow -Program $program | Out-Null } catch { Write-Host "No rule for ${program}: $($_.Exception.Message)" }
    }
    Set-NetFirewallProfile -All -Enabled True -DefaultOutboundAction Block
    $after = @(Get-Reachable)
    Write-Host "With the block, no connection is possible: $($after.Count)"
    if ($after) { throw "the network is not blocked: $($after -join ', ')" }
    curl.exe -fsS -o "$test/probe.txt" "$url$maven"
    Assert-ExitCode 'the request to the local mirror'

    # Maven, its repository and the generator cache are in this new folder.
    $env:MAVEN_USER_HOME = "$test/m2"
    $env:MAVEN_ARGS = "-s $test/settings.xml -Dmaven.repo.local=$test/m2/repository"
    $env:MVNW_REPOURL = $url
    Set-Location "$test/repository"
    .\mvnw.cmd --batch-mode --no-transfer-progress clean package -DskipTests -Psbom
    Assert-ExitCode 'the build'
    tools\sbom\sbom.bat finish "distribution\target\sbom-raw\$product\distribution.json" "distribution\target\products\$product" --config distribution\sbom\project.json -o distribution\target\sbom
    Assert-ExitCode 'finish'
    tools\sbom\sbom.bat scan distribution\target\sbom --kit $kit --config distribution\sbom\project.json -o distribution\target\known-faults.xml
    # 4: a known fault that nobody accepted. The scan did its work.
    if ($LASTEXITCODE -ne 4) { Assert-ExitCode 'scan' }
} finally {
    Set-NetFirewallProfile -All -DefaultOutboundAction Allow
    Remove-NetFirewallRule -DisplayName $rule -ErrorAction SilentlyContinue
    Stop-Process $server
}

$requests = @(Get-Content "$test/mirror.log" | Where-Object { $_ -match '"(GET|HEAD) ' })
Write-Host "Requests to the mirror: $($requests.Count)"
$requests | Where-Object { $_ -match '" 404 ' } | ForEach-Object { Write-Host "  $_" }
if ($requests.Count -eq 0) { throw 'the log of the mirror has no request, so it proves nothing' }
if ($requests -match 'com[./]kk[./]') { throw 'a request contains the name of one of our bundles' }

$expected = Read-Libraries "$repo/distribution/target/sbom/$product.cdx.json"
$actual = Read-Libraries "distribution/target/sbom/$product.cdx.json"
$differences = @(Compare-Object $expected $actual)
Write-Host "Libraries in the SBOM with a network: $($expected.Count), without a network: $($actual.Count), differences: $($differences.Count)"
if ($differences) { $differences | Out-Host; throw 'the two SBOMs are different' }

# The scan did not change the kit, and added no file to it.
powershell -ExecutionPolicy Bypass -File "$repo\tools\sbom\import-kit.ps1" $kit -Check
Assert-ExitCode 'the check of the import kit after its use'
if (Compare-Object $kitFiles (Get-KitFiles)) { throw 'the import kit has other files after its use' }
