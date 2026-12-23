$ErrorActionPreference = 'Stop'

$version = '3.0.24'
$archiveName = "vlc-$version-win64.zip"
$archiveUrl = "https://download.videolan.org/pub/videolan/vlc/$version/win64/$archiveName"
# Pinned from the VideoLAN.VLC 3.0.24 x64 ZIP entry in microsoft/winget-pkgs.
$expectedSha256 = 'FCF30850371AD10C9373CC4F0F4501E7DEE49E3E9AE9F20C72FB2661A1CA6323'
$workRoot = Join-Path $env:TEMP "4kings-vlc-$version"
$archivePath = Join-Path $workRoot $archiveName
$extractPath = Join-Path $workRoot 'extracted'
$targetPath = Join-Path $PSScriptRoot '..\vendor\vlc'

New-Item -ItemType Directory -Force -Path $workRoot | Out-Null
Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $extractPath
New-Item -ItemType Directory -Force -Path $extractPath | Out-Null

Write-Host "Downloading official VLC $version x64 runtime archive..."
Invoke-WebRequest -Uri $archiveUrl -OutFile $archivePath
$actualSha256 = (Get-FileHash -Path $archivePath -Algorithm SHA256).Hash.ToUpperInvariant()
if ($actualSha256 -ne $expectedSha256) {
  throw "VLC archive SHA-256 mismatch. Expected $expectedSha256; got $actualSha256."
}

Expand-Archive -Path $archivePath -DestinationPath $extractPath -Force
$libVlcFile = Get-ChildItem -Path $extractPath -Filter 'libvlc.dll' -File -Recurse | Select-Object -First 1
if (-not $libVlcFile) { throw 'Official archive did not contain libvlc.dll.' }
$sourcePath = $libVlcFile.Directory.FullName
if (-not (Test-Path (Join-Path $sourcePath 'libvlccore.dll')) -or -not (Test-Path (Join-Path $sourcePath 'plugins'))) {
  throw 'VLC archive has an unexpected layout; libvlccore.dll or plugins/ is missing.'
}

New-Item -ItemType Directory -Force -Path $targetPath | Out-Null
Get-ChildItem -Path $targetPath -Force | Where-Object { $_.Name -ne 'README.txt' } | Remove-Item -Recurse -Force
Get-ChildItem -Path $sourcePath -File -Filter '*.dll' | Copy-Item -Destination $targetPath -Force
Copy-Item -Path (Join-Path $sourcePath 'plugins') -Destination $targetPath -Recurse -Force
foreach ($optionalDirectory in @('lua', 'locale')) {
  $optionalPath = Join-Path $sourcePath $optionalDirectory
  if (Test-Path $optionalPath) { Copy-Item -Path $optionalPath -Destination $targetPath -Recurse -Force }
}

# Without a plugin index libVLC opens every plugin DLL each time it starts, which freezes the app for seconds.
$cacheGenerator = Join-Path $sourcePath 'vlc-cache-gen.exe'
if (-not (Test-Path $cacheGenerator)) { throw 'VLC archive did not contain vlc-cache-gen.exe.' }
$targetPlugins = (Resolve-Path (Join-Path $targetPath 'plugins')).Path
& $cacheGenerator $targetPlugins | Out-Host
if ($LASTEXITCODE -ne 0 -or -not (Test-Path (Join-Path $targetPlugins 'plugins.dat'))) {
  throw 'Could not generate the VLC plugin index.'
}

$licenseRoot = Join-Path $targetPath 'licenses'
$licenseFiles = Get-ChildItem -Path $sourcePath -File -Recurse | Where-Object {
  $_.Name -match '^(COPYING|LICENSE|LICENCE|NOTICE|COPYRIGHT)([-_.].*)?$'
}
foreach ($licenseFile in $licenseFiles) {
  $relativePath = [System.IO.Path]::GetRelativePath($sourcePath, $licenseFile.FullName) -replace '^[\\/]+', ''
  $destination = Join-Path $licenseRoot $relativePath
  New-Item -ItemType Directory -Force -Path (Split-Path $destination -Parent) | Out-Null
  Copy-Item -Path $licenseFile.FullName -Destination $destination -Force
}

$noticePath = Join-Path $targetPath 'VLC-RUNTIME-NOTICE.txt'
@"
Bundled runtime: VideoLAN VLC $version, Windows x64
Source archive: $archiveUrl
SHA-256: $actualSha256
Checksum source: microsoft/winget-pkgs, manifests/v/VideoLAN/VLC/$version/VideoLAN.VLC.installer.yaml
VLC source and license notices: https://github.com/videolan/vlc/tree/$version
VLC licensing: libVLC is LGPL-2.1-or-later; VLC and some modules are GPL-2.0-or-later.
The application source remains available in the 4Kings IPTV repository. Retain this notice and upstream license files with redistributed builds.
"@ | Set-Content -Path $noticePath -Encoding utf8

Write-Host "Staged VLC $version runtime at $targetPath"
Write-Host "Pinned archive SHA-256 verified: $actualSha256"
