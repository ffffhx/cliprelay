[CmdletBinding()]
param([Parameter(Mandatory=$true)][string]$OutputDirectory)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version 2.0
$windows = Join-Path (Split-Path $PSScriptRoot) 'windows'
. (Join-Path $windows 'install-support.ps1')
$pins = Get-Content -LiteralPath (Join-Path $windows 'components.json') -Raw -Encoding UTF8 | ConvertFrom-Json
$output = [IO.Path]::GetFullPath($OutputDirectory)
[IO.Directory]::CreateDirectory($output) | Out-Null
$paths = [ordered]@{ engine = 'remote-desktop/engine'; viewer = 'remote-viewer'; network = 'desktop-network' }
foreach ($kind in $paths.Keys) {
    if (Test-Path -LiteralPath (Join-Path $output $kind)) { throw "Component output already exists: $kind" }
}

# The reviewed release contains the binaries produced by the pinned builds.
# Verify its digest before expanding, and verify the components independently.
$stage = Join-Path $output ('.resolve-' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $stage | Out-Null
$moved = @()
try {
    & gh release download $pins.release.tag --repo $pins.repository --pattern $pins.release.asset --dir $stage
    if ($LASTEXITCODE -ne 0) { throw 'Cannot download pinned Windows release.' }
    $archive = Join-Path $stage $pins.release.asset
    if ((Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash -ine $pins.release.sha256) { throw 'Unexpected Windows release checksum.' }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    [IO.Compression.ZipFile]::ExtractToDirectory($archive, $stage)
    $package = Join-Path $stage 'ClipRelay-Windows'
    foreach ($kind in $paths.Keys) {
        $artifact = Join-Path $package $paths[$kind]
        if ($kind -eq 'engine') {
            $manifest = Get-Content -LiteralPath (Join-Path $windows 'remote-desktop/engine-files.json') -Raw -Encoding UTF8 | ConvertFrom-Json
            Assert-ClipRelayFiles -Directory $artifact -Files $manifest.files
        } else {
            if ((Get-FileHash -LiteralPath (Join-Path $artifact 'manifest.json')).Hash -ine $pins.$kind.manifestSha256) { throw "Unexpected $kind manifest." }
            & (Join-Path $windows 'electron/stage-viewer.ps1') -Kind $kind -Artifact $artifact -Destination (Join-Path $output $paths[$kind]) -VerifyOnly
        }
    }
    foreach ($kind in $paths.Keys) {
        $destination = Join-Path $output $kind
        [IO.Directory]::Move((Join-Path $package $paths[$kind]), $destination)
        $moved += $destination
    }
} catch {
    foreach ($destination in $moved) { Remove-Item -LiteralPath $destination -Recurse -Force }
    throw
} finally {
    Remove-Item -LiteralPath $stage -Recurse -Force
}
$env:CLIPRELAY_HOST_ENGINE_ARTIFACT = Join-Path $output 'engine'
$env:CLIPRELAY_VIEWER_ARTIFACT = Join-Path $output 'viewer'
$env:CLIPRELAY_NETWORK_HELPER_ARTIFACT = Join-Path $output 'network'
Write-Host 'Pinned Windows components downloaded and verified.'
