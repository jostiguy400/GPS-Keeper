<#
GPS Keeper GitHub source preparation
Windows PowerShell 5.1

Run from the project folder:
  .\Prepare-GpsKeeper-GitHub.ps1

Or specify folders:
  .\Prepare-GpsKeeper-GitHub.ps1 -Source "C:\Users\Justin\Desktop\GpsKeeper" -Destination "C:\Users\Justin\Desktop\GpsKeeper-GitHub"
#>
[CmdletBinding()]
param(
    [string]$Source = (Get-Location).Path,
    [string]$Destination = ""
)

$ErrorActionPreference = "Stop"
$Source = [IO.Path]::GetFullPath($Source)

if (-not (Test-Path -LiteralPath $Source -PathType Container)) {
    throw "Source project folder not found: $Source"
}

if ([string]::IsNullOrWhiteSpace($Destination)) {
    $Destination = Join-Path (Split-Path -Parent $Source) ((Split-Path -Leaf $Source) + "-GitHub")
}
$Destination = [IO.Path]::GetFullPath($Destination)

if ($Destination.StartsWith($Source.TrimEnd('\') + '\', [StringComparison]::OrdinalIgnoreCase)) {
    throw "Choose a destination outside the source project folder."
}

if (Test-Path -LiteralPath $Destination) {
    $confirm = Read-Host "Destination exists. Delete and recreate it? (Y/N)"
    if ($confirm -notmatch '^(Y|YES)$') {
        Write-Host "Cancelled." -ForegroundColor Yellow
        exit
    }
    Remove-Item -LiteralPath $Destination -Recurse -Force
}
New-Item -ItemType Directory -Path $Destination | Out-Null

$excludedDirectories = @(
    ".git", ".gradle", ".idea", ".kotlin", ".settings", ".metadata",
    "build", "captures", ".cxx", ".externalNativeBuild", "out", "tmp"
)
$excludedNames = @(
    "local.properties", "keystore.properties", "signing.properties",
    "secrets.properties", "gradle.properties.local", ".DS_Store", "Thumbs.db"
)
$excludedExtensions = @(
    ".jks", ".keystore", ".p12", ".pfx", ".pem", ".key",
    ".apk", ".aab", ".apks", ".dex", ".class"
)

$copied = 0
$skipped = 0

Get-ChildItem -LiteralPath $Source -File -Recurse -Force | ForEach-Object {
    $file = $_
    $relative = $file.FullName.Substring($Source.Length).TrimStart('\')
    $parts = $relative -split '[\\/]'
    $directoryParts = @()
    if ($parts.Length -gt 1) {
        $directoryParts = $parts[0..($parts.Length - 2)]
    }

    $exclude = $false
    foreach ($part in $directoryParts) {
        if ($excludedDirectories -contains $part) {
            $exclude = $true
            break
        }
    }

    if ($excludedNames -contains $file.Name) { $exclude = $true }
    if ($excludedExtensions -contains $file.Extension.ToLowerInvariant()) { $exclude = $true }
    if ($file.Name -like "*.iml") { $exclude = $true }
    if ($relative -match '(^|[\\/])(reports|logs)([\\/]|$)') { $exclude = $true }
    if ($file.Name -match '\.(log|hprof|tmp)$') { $exclude = $true }

    if ($exclude) {
        $skipped++
    } else {
        $target = Join-Path $Destination $relative
        $targetDir = Split-Path -Parent $target
        if (-not (Test-Path -LiteralPath $targetDir)) {
            New-Item -ItemType Directory -Path $targetDir -Force | Out-Null
        }
        Copy-Item -LiteralPath $file.FullName -Destination $target -Force
        $copied++
    }
}

Write-Host ""
Write-Host "GitHub staging folder created." -ForegroundColor Green
Write-Host "Destination: $Destination"
Write-Host "Files copied: $copied | Files skipped: $skipped"

$mustHave = @(
    "gradlew", "gradlew.bat",
    "gradle\wrapper\gradle-wrapper.properties",
    "gradle\wrapper\gradle-wrapper.jar",
    "app\src\main\AndroidManifest.xml"
)
foreach ($relativePath in $mustHave) {
    if (-not (Test-Path -LiteralPath (Join-Path $Destination $relativePath))) {
        Write-Warning "Expected project file not found: $relativePath"
    }
}
if (-not ((Test-Path (Join-Path $Destination "settings.gradle")) -or
          (Test-Path (Join-Path $Destination "settings.gradle.kts")))) {
    Write-Warning "No settings.gradle or settings.gradle.kts found."
}
if (-not ((Test-Path (Join-Path $Destination "build.gradle")) -or
          (Test-Path (Join-Path $Destination "build.gradle.kts")))) {
    Write-Warning "No root build.gradle or build.gradle.kts found."
}

Write-Host ""
Write-Host "IMPORTANT: Review the staged folder before publishing." -ForegroundColor Yellow
Write-Host "Check for hard-coded secrets, personal data, private URLs, and credentials."
Write-Host "Never upload your release keystore or signing passwords."

$openFolder = Read-Host "Open the staged folder in File Explorer? (Y/N)"
if ($openFolder -match '^(Y|YES)$') {
    Start-Process explorer.exe -ArgumentList "`"$Destination`""
}
