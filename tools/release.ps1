<#
.SYNOPSIS
  Tests, builds and checks a release of BookahPDF for Android, and publishes it only when told to.
.DESCRIPTION
  Windows PowerShell 5.1:  tools\release.ps1 -Version 1.0.0            (build and check only)
                           tools\release.ps1 -Version 1.0.0 -Publish -OwnerApproved   (after the owner's yes)
  Private words that must never be published (names, machines, addresses) are read from a file outside the repository, one regular
  expression per line: BOOKAHPDF_PRIVATE_WORDS, or private-words.txt next to the signing key.
#>
param(
    [Parameter(Mandatory = $true)][ValidatePattern('^\d+\.\d+\.\d+$')][string]$Version,
    [string]$NotesFile = "",
    [switch]$Publish,
    [switch]$OwnerApproved
)
$ErrorActionPreference = "Stop"
$releases = "BookahCoding/BookahPDF-Android"
$root = Split-Path -Parent $PSScriptRoot
$android = Join-Path $root "android"
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr" }
$buildTools = (Get-ChildItem (Join-Path $env:LOCALAPPDATA "Android\Sdk\build-tools") -Directory | Sort-Object Name -Descending | Select-Object -First 1).FullName
$props = Join-Path $android "keystore.properties"
if (-not (Test-Path $props)) { throw "android\keystore.properties is missing: the signing key is not set up on this PC." }
if (Test-Path (Join-Path $android "app\src\release")) { throw "android\app\src\release exists: it is only for test builds and must not be in a release." }
if (git -C $root status --porcelain) { throw "Uncommitted changes: commit first, so that the published source is what the APK was built from." }

Write-Host "== private data"
$storeFile = ((Get-Content $props) -match '^storeFile=')[0].Substring(10).Replace('\\', '\').Replace('\:', ':')
$wordsFile = if ($env:BOOKAHPDF_PRIVATE_WORDS) { $env:BOOKAHPDF_PRIVATE_WORDS } else { Join-Path (Split-Path -Parent $storeFile) "private-words.txt" }
if (-not (Test-Path $wordsFile)) { throw "The list of private words is missing: $wordsFile" }
foreach ($word in (Get-Content $wordsFile -Encoding UTF8 | Where-Object { $_.Trim() })) {
    git -C $root grep -n -i -I -E -e $word HEAD
    if ($LASTEXITCODE -ne 1) { throw "private data found, or the search failed" }
    if (git -C $root log --all -p --format='%an %ae %cn %ce %B' | Select-String -Pattern $word) { throw "private data in the history, the commit messages or the authors" }
}

Push-Location $android
try {
    Write-Host "== tests and build"
    # as an environment variable: gradlew.bat splits an argument at "="
    $env:ORG_GRADLE_PROJECT_releasesRepo = $releases
    $env:ORG_GRADLE_PROJECT_appVersion = $Version
    & .\gradlew.bat --offline --console=plain :app:testDebugUnitTest :app:assembleRelease
    if ($LASTEXITCODE -ne 0) { throw "tests or build failed" }
} finally {
    Remove-Item Env:ORG_GRADLE_PROJECT_releasesRepo, Env:ORG_GRADLE_PROJECT_appVersion
    Pop-Location
}
$dist = Join-Path $root "dist"; New-Item -ItemType Directory -Force $dist | Out-Null
$apk = Join-Path $dist "BookahPDF-$Version.apk"
Copy-Item (Join-Path $android "app\build\outputs\apk\release\app-release.apk") $apk -Force

Write-Host "== signature"
$cert = (Get-Content (Join-Path $android "release-signing-cert.sha256") -Raw).Trim().ToLower()
$shown = & "$buildTools\apksigner.bat" verify --print-certs $apk | Out-String
if ($LASTEXITCODE -ne 0 -or $shown -notmatch $cert) { throw "the APK is not signed with the release key" }
$badging = & "$buildTools\aapt2.exe" dump badging $apk | Out-String
if ($badging -notmatch "name='dev\.bookah\.pdf' versionCode='\d+' versionName='$([regex]::Escape($Version))'") { throw "wrong package or version" }
$hash = (Get-FileHash $apk -Algorithm SHA256).Hash.ToLower()
Write-Host ("OK: {0} ({1:N1} MB), SHA-256 {2}" -f $apk, ((Get-Item $apk).Length / 1MB), $hash)

if (-not $Publish) { Write-Host "Not published."; return }
if (-not $OwnerApproved) { throw "Publishing needs the owner's yes: -OwnerApproved." }
git -C $root push origin main
if ($LASTEXITCODE -ne 0) { throw "git push failed" }
$notes = if ($NotesFile) { Get-Content $NotesFile -Raw -Encoding UTF8 } else { "BookahPDF $Version." }
$body = Join-Path $dist "notes-$Version.md"
[IO.File]::WriteAllText($body, $notes.TrimEnd() + "`n`nAPK SHA-256: ``$hash```nSigning certificate SHA-256: ``$cert```n")
gh release create "v$Version" $apk --repo $releases --target main --latest --title "BookahPDF $Version" --notes-file $body
if ($LASTEXITCODE -ne 0) { throw "gh release create failed" }
