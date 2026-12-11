$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$repo = Split-Path $PSScriptRoot -Parent
$version = '2.5.0'
$tag = 'v' + $version
$output = Join-Path $repo ('dist/' + $tag)
$stage = Join-Path ([IO.Path]::GetTempPath()) ('SkinClub-release-' + [Guid]::NewGuid().ToString('N'))
$source = Join-Path $stage 'source'
$portable = Join-Path $stage 'portable'
New-Item -ItemType Directory -Force $output, $source, $portable | Out-Null
Add-Type -AssemblyName System.IO.Compression.FileSystem

$gitCmd = Get-Command git -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source -First 1
if (-not $gitCmd) {
    $gitCmd = Get-ChildItem "$env:LOCALAPPDATA\GitHubDesktop\app-*\resources\app\git\cmd\git.exe" -ErrorAction SilentlyContinue |
        Select-Object -ExpandProperty FullName -Last 1
}
if (-not $gitCmd) { throw 'Cannot find git executable' }

try {
    $files = @(& $gitCmd -C $repo ls-files --cached --others --exclude-standard)
    if ($LASTEXITCODE -ne 0) { throw 'Cannot enumerate source files' }
    foreach ($relative in $files) {
        if ($relative -match '(^|/)(dist|\.git|mobile/(\.gradle|\.kotlin|build|app/build))/|\.(exe|apk|dll|pdb|log|zip)$|(^|/)data\.json|(^|/)mobile/local\.properties$') { continue }
        $fullSrc = Join-Path $repo $relative
        if (!(Test-Path -LiteralPath $fullSrc -PathType Leaf)) { continue }
        $destination = Join-Path $source $relative
        New-Item -ItemType Directory -Force (Split-Path $destination -Parent) | Out-Null
        Copy-Item -LiteralPath $fullSrc -Destination $destination -Force
    }
    $exe = Join-Path $portable 'SkinClubGWFinder.exe'
    & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $source 'scripts/build.ps1') -Output $exe
    if ($LASTEXITCODE -ne 0) { throw 'Release compilation failed' }
    $metadata = [Diagnostics.FileVersionInfo]::GetVersionInfo($exe)
    if ($metadata.FileVersion -ne "$version.0" -or $metadata.ProductVersion -ne $version) { throw 'Executable version mismatch' }
    Copy-Item -LiteralPath $exe -Destination (Join-Path $repo 'SkinClubGWFinder.exe') -Force
    foreach ($name in @('README.md', 'CHANGELOG.md', 'VERSION.txt', 'assets/SkinClubGWFinder.ico')) {
        Copy-Item -LiteralPath (Join-Path $source $name) -Destination $portable
    }
    Copy-Item -LiteralPath (Join-Path $source 'assets/icons/LICENSE-fluentui-emoji.txt') -Destination (Join-Path $portable 'THIRD-PARTY-NOTICES.txt')
    Copy-Item -LiteralPath (Join-Path $source "docs/release-notes/$tag.md") -Destination (Join-Path $output 'RELEASE_NOTES.md') -Force
    Copy-Item -LiteralPath $exe -Destination (Join-Path $output 'SkinClubGWFinder.exe') -Force

    $assets = [System.Collections.Generic.List[string]]@('SkinClubGWFinder.exe', "SkinClub-GW-Finder-$tag-Windows.zip", "SkinClub-GW-Finder-$tag-Source.zip")
    $mobileApk = Join-Path $repo 'SkinClubGWFinder-Mobile.apk'
    if (Test-Path -LiteralPath $mobileApk) {
        Copy-Item -LiteralPath $mobileApk -Destination (Join-Path $output 'SkinClubGWFinder-Mobile.apk') -Force
        $assets.Insert(1, 'SkinClubGWFinder-Mobile.apk')
    }

    foreach ($pair in @(@($portable, "SkinClub-GW-Finder-$tag-Windows.zip"), @($source, "SkinClub-GW-Finder-$tag-Source.zip"))) {
        $archivePath = Join-Path $output $pair[1]
        if (Test-Path -LiteralPath $archivePath) { Remove-Item -LiteralPath $archivePath }
        [IO.Compression.ZipFile]::CreateFromDirectory($pair[0], $archivePath)
    }

    $sums = foreach ($asset in $assets) {
        $hash = (Get-FileHash -LiteralPath (Join-Path $output $asset) -Algorithm SHA256).Hash.ToLowerInvariant()
        "$hash  $asset"
    }
    $sums | Set-Content -LiteralPath (Join-Path $output 'SHA256SUMS.txt') -Encoding ascii

    $archive = [IO.Compression.ZipFile]::OpenRead((Join-Path $output "SkinClub-GW-Finder-$tag-Source.zip"))
    try {
        $entries = @($archive.Entries | ForEach-Object { $_.FullName.Replace('\', '/') })
        foreach ($required in @('src/Program.cs', 'src/QrSyncTabView.cs', 'src/WirelessSyncService.cs', 'scripts/build.ps1', 'scripts/build-and-run.bat', '.github/workflows/build.yml', 'tests/run.ps1', "docs/release-notes/$tag.md", 'mobile/app/build.gradle.kts')) {
            if ($entries -notcontains $required) { throw "Missing source archive entry: $required" }
        }
        if (@($entries | Where-Object { $_ -match '(^|/)data\.json|\.(exe|apk)$|(^|/)\.git/' }).Count -gt 0) { throw 'Unexpected private or binary source entry' }
    } finally { $archive.Dispose() }

    $kit = Join-Path $repo "dist/SkinClub-GW-Finder-$tag-release-kit.zip"
    if (Test-Path -LiteralPath $kit) { Remove-Item -LiteralPath $kit }
    [IO.Compression.ZipFile]::CreateFromDirectory($output, $kit)
    Write-Output "Release assets: $output"
    Write-Output "Complete release kit: $kit"
    Get-ChildItem -LiteralPath $output | Select-Object Name, Length
} finally {
    $resolvedStage = [IO.Path]::GetFullPath($stage)
    $allowedPrefix = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\') + '\SkinClub-release-'
    if (!$resolvedStage.StartsWith($allowedPrefix, [StringComparison]::OrdinalIgnoreCase)) { throw 'Unexpected staging path; cleanup refused' }
    if (Test-Path -LiteralPath $resolvedStage) { Remove-Item -LiteralPath $resolvedStage -Recurse -Force }
}
