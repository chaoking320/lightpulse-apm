param(
    [Parameter(Mandatory = $true)]
    [string]$Version,
    [switch]$SkipBuild
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)

Write-Host "==> 1. Bumping POM versions to $Version ..." -ForegroundColor Cyan
$pomFiles = @(
    "pom.xml",
    "monitor-server\pom.xml",
    "monitor-agent\pom.xml",
    "monitor-spring-boot2-starter\pom.xml",
    "monitor-spring-boot3-starter\pom.xml"
)
foreach ($rel in $pomFiles) {
    $path = Join-Path $root $rel
    $text = [System.IO.File]::ReadAllText($path, $utf8NoBom)
    # Replace only the project/module <version> tag (first occurrence in each pom)
    $regex = [regex]'(<artifactId>(?:lightpulse-apm|monitor-server|monitor-agent|monitor-spring-boot2-starter|monitor-spring-boot3-starter)</artifactId>\s*<version>)[^<]+(</version>)'
    $updated = $regex.Replace($text, "`${1}$Version`${2}", 1)
    [System.IO.File]::WriteAllText($path, $updated, $utf8NoBom)
}

Write-Host "==> 2. Updating README badges to $Version ..." -ForegroundColor Cyan
foreach ($readme in @("README.md", "README_zh.md")) {
    $path = Join-Path $root $readme
    if (Test-Path $path) {
        $text = [System.IO.File]::ReadAllText($path, $utf8NoBom)
        $text = [regex]::Replace($text, 'Release-v\d+\.\d+\.\d+(-[a-zA-Z0-9.]+)?-blue', "Release-v$Version-blue")
        $text = [regex]::Replace($text, 'Version \d+\.\d+\.\d+', "Version $Version")
        [System.IO.File]::WriteAllText($path, $text, $utf8NoBom)
    }
}

Write-Host "==> 3. Syncing shared server sources and UI to boot2 & boot3 starters ..." -ForegroundColor Cyan
function Copy-JavaAdapted {
    param([string]$Src, [string]$Dst, [bool]$ToJavax)
    if (-not $ToJavax) {
        Copy-Item $Src $Dst -Force
    } else {
        $txt = [System.IO.File]::ReadAllText($Src, $utf8NoBom)
        $txt = $txt.Replace("jakarta.annotation.", "javax.annotation.").Replace("jakarta.servlet.", "javax.servlet.")
        [System.IO.File]::WriteAllText($Dst, $txt, $utf8NoBom)
    }
}

$sharedDirs = @("entity", "model", "repository", "service", "util")
foreach ($dir in $sharedDirs) {
    $srcDir = Join-Path $root "monitor-server\src\main\java\com\monitor\server\$dir"
    if (Test-Path $srcDir) {
        foreach ($starter in @("monitor-spring-boot2-starter", "monitor-spring-boot3-starter")) {
            $dstDir = Join-Path $root "$starter\src\main\java\com\monitor\server\$dir"
            New-Item -ItemType Directory -Force -Path $dstDir | Out-Null
            $isBoot2 = ($starter -eq "monitor-spring-boot2-starter")
            Get-ChildItem $srcDir -Filter "*.java" | ForEach-Object {
                Copy-JavaAdapted -Src $_.FullName -Dst (Join-Path $dstDir $_.Name) -ToJavax $isBoot2
            }
        }
    }
}

$sharedControllers = @(
    "CaptureConfigController.java",
    "DashboardController.java",
    "LogController.java",
    "MonitorRuleController.java",
    "ProbeConfigController.java",
    "SiteSettingController.java",
    "SlowSqlController.java",
    "SystemMetricController.java"
)
foreach ($ctrl in $sharedControllers) {
    $srcFile = Join-Path $root "monitor-server\src\main\java\com\monitor\server\controller\$ctrl"
    if (Test-Path $srcFile) {
        Copy-JavaAdapted -Src $srcFile -Dst (Join-Path $root "monitor-spring-boot2-starter\src\main\java\com\monitor\server\controller\$ctrl") -ToJavax $true
        Copy-JavaAdapted -Src $srcFile -Dst (Join-Path $root "monitor-spring-boot3-starter\src\main\java\com\monitor\server\controller\$ctrl") -ToJavax $false
    }
}

$staticFiles = @("index.html", "login.html")
foreach ($sf in $staticFiles) {
    $srcHtml = Join-Path $root "monitor-server\src\main\resources\static\$sf"
    if (Test-Path $srcHtml) {
        foreach ($starter in @("monitor-spring-boot2-starter", "monitor-spring-boot3-starter")) {
            Copy-Item $srcHtml (Join-Path $root "$starter\src\main\resources\static\$sf") -Force
            Copy-Item $srcHtml (Join-Path $root "$starter\src\main\resources\static\apm\$sf") -Force
        }
    }
}

if (-not $SkipBuild) {
    Write-Host "==> 4. Running mvn clean install ..." -ForegroundColor Cyan
    & mvn -f (Join-Path $root "pom.xml") clean install
    if ($LASTEXITCODE -ne 0) {
        throw "Maven clean install failed with exit code $LASTEXITCODE"
    }

    Write-Host "==> 5. Updating deploy-linux artifacts ..." -ForegroundColor Cyan
    $srvJar = Join-Path $root "monitor-server\target\monitor-server-$Version.jar"
    $agtJar = Join-Path $root "monitor-agent\target\monitor-agent-$Version.jar"
    Copy-Item $srvJar (Join-Path $root "deploy-linux\server\monitor-server-$Version.jar") -Force
    Copy-Item $srvJar (Join-Path $root "deploy-linux\server\monitor-server.jar") -Force
    Copy-Item $agtJar (Join-Path $root "deploy-linux\agent\monitor-agent-$Version.jar") -Force
    Copy-Item $agtJar (Join-Path $root "deploy-linux\agent\monitor-agent.jar") -Force
}

Write-Host "==> Done! Version $Version is ready." -ForegroundColor Green
