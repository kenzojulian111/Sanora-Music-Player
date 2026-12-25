# Run in a Git checkout. No downloads, builds or writes to the worktree.
# The optional sibling clone confirms the checked-in hashes against the U1 pin.
[CmdletBinding()]
param(
    [switch]$PinsOnly,
    [string]$DistributionZip
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$vendored = Join-Path $root 'core-audio/third_party/MagosVox-libuac'
$reference = Join-Path (Split-Path -Parent $root) '_uac_refs/MagosVox-libuac'
$commit = '71d82fd14a1a93d28b0807c5744dfe901df9cf21'
$upstream = 'https://github.com/MagosVox/libuac'
$utf8 = [System.Text.UTF8Encoding]::new($false, $true)
$lf = [string][char]10

function Read-UacSource([string]$Path) {
    # Preserve the BOM (if any), whitespace and final newline. Only normalize CRLF.
    return $utf8.GetString([IO.File]::ReadAllBytes($Path)).Replace(([char]13 + $lf), $lf)
}

function Get-UacSha256([string]$Text) {
    $bytes = [IO.MemoryStream]::new($utf8.GetBytes($Text))
    try { return (Get-FileHash -Algorithm SHA256 -InputStream $bytes).Hash.ToLowerInvariant() }
    finally { $bytes.Dispose() }
}

function Test-UacRevision([string]$Repository, [string]$Object, [string]$Expected) {
    $revision = git --no-optional-locks -C $Repository rev-parse --verify $Object
    if ($LASTEXITCODE -ne 0 -or $revision -cne $Expected) {
        throw "Expected $Object at $Expected in $Repository, got $revision"
    }
}

# SHA-256 of the six original files at the pinned MagosVox revision, with LF endings.
$files = [ordered]@{
    'LICENSE' = '3f3d9e0024b1921b067d6f7f88deb4a60cbe7a78e76c64e3f1d7fc3b779b9d04'
    'NOTICE' = 'bdc25284992a24a339e36113c3bcb9050cfce57090e54a6c468a0a2e121b159b'
    'native/src/packet_sizer.h' = 'bcaed0d8ae4141c6ba460fa6a0f61ad992004919a22238141ba5b43663f7a417'
    'native/src/packet_sizer.cpp' = 'a433200b00715712149cdd44140fc2483397752fd900f13caf7f0e6999a865de'
    'native/src/feedback.h' = '25d2c0016dafd990046785b7211baa480ff412c534c25fe89b4c1d18402fe0e2'
    'native/src/feedback.cpp' = 'eeeb4e9932aeb5928f581051382e94396d6c306c3b805bbb51a1f4d8c01d0dbf'
}
$provenance = Read-UacSource (Join-Path $vendored 'UPSTREAM.md')
if (!$provenance.Contains("$upstream/tree/$commit")) { throw 'Missing MagosVox pin in UPSTREAM.md' }
foreach ($file in Get-ChildItem -LiteralPath $vendored -Recurse -File -Force) {
    $name = $file.FullName.Substring($vendored.Length + 1).Replace('\', '/')
    if ($name -cne 'UPSTREAM.md' -and $files.Keys -cnotcontains $name) { throw "Unexpected import $name" }
}
$compare = !$PinsOnly -and (Test-Path -LiteralPath $reference -PathType Container)
if ($compare) {
    Test-UacRevision $reference HEAD $commit
    Write-Output "Comparing local MagosVox checkout at $commit and SHA-256 pins"
} else {
    Write-Output "Comparing SHA-256 pins for $commit only (no sibling comparison)"
}
foreach ($name in $files.Keys) {
    $text = Read-UacSource (Join-Path $vendored $name)
    if ($name.StartsWith('native/')) {
        # The only allowed addition is this exact block after the three upstream notice lines.
        $addition = @(
            '//'
            "// Adapted from: MagosVox/libuac, $name"
            "// Upstream URL: $upstream"
            "// Commit: $commit"
            '// License: MPL-2.0. SONORA also offers this file under GPL-3.0 as part of'
            '// the combined work under MPL 2.0 section 3.3. See ../../UPSTREAM.md.'
            '// Modifications for SONORA: attribution and license comments only.'
            ''
        ) -join $lf
        $offset = $text.IndexOf($addition, [StringComparison]::Ordinal)
        if ($offset -lt 1 -or $text[$offset - 1] -ne [char]10 -or $text.Substring(0, $offset).Split([char]10).Length -ne 4) {
            throw "Unexpected attribution in $name"
        }
        $text = $text.Remove($offset, $addition.Length)
    }
    $hash = Get-UacSha256 $text
    if ($hash -cne $files[$name]) { throw "Upstream SHA-256 mismatch for $name ($hash)" }
    if ($compare -and !$text.Equals((Read-UacSource (Join-Path $reference $name)), [StringComparison]::Ordinal)) {
        throw "Local MagosVox checkout differs in $name"
    }
    Write-Output "PASS $name $hash"
}

# These are Git tree IDs of the tracked SONORA imports, not upstream commit IDs.
$trees = [ordered]@{
    'flac-1.5.0' = '335965b6b63c42b3082b689e4c9dcd3643d578b7'
    'oboe-1.11.2' = '2729f2d7c522d319071d8fc217d4855798f06978'
}
foreach ($name in $trees.Keys) {
    $path = "core-audio/src/main/cpp/vendor/$name"
    Test-UacRevision $root "HEAD:$path" $trees[$name]
    $changes = git --no-optional-locks -C $root status --porcelain --untracked-files=all -- $path
    if ($LASTEXITCODE -ne 0 -or $changes) { throw "Cannot verify clean vendor directory $path $changes" }
    Write-Output "PASS $name tree $($trees[$name])"
}

$wrapper = Join-Path $root 'gradle/wrapper'
$jar = (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $wrapper 'gradle-wrapper.jar')).Hash
if ($jar -ne '81a82aaea5abcc8ff68b3dfcb58b3c3c429378efd98e7433460610fecd7ae45f') { throw 'Unexpected Gradle wrapper JAR' }
$distribution = '20f1b1176237254a6fc204d8434196fa11a4cfb387567519c61556e8710aed78'
$properties = (Read-UacSource (Join-Path $wrapper 'gradle-wrapper.properties')).Split([char]10)
$url = 'distributionUrl=https\://services.gradle.org/distributions/gradle-8.13-bin.zip'
$pins = @($properties | Where-Object { $_ -match '^\s*distribution(Url|Sha256Sum)' })
if ($pins.Count -ne 2 -or $pins -cnotcontains $url -or $pins -cnotcontains "distributionSha256Sum=$distribution") {
    throw 'Gradle 8.13 distribution URL or SHA-256 pin changed'
}
Write-Output "PASS Gradle wrapper JAR $jar"
Write-Output "PASS Gradle 8.13 distribution SHA-256 pin $distribution"
if ($DistributionZip) {
    if ((Get-FileHash -Algorithm SHA256 -LiteralPath $DistributionZip).Hash -ne $distribution) {
        throw "Unexpected Gradle archive $DistributionZip"
    }
    Write-Output 'PASS Gradle distribution ZIP bytes'
} else {
    Write-Output 'SKIP Gradle ZIP bytes (supply -DistributionZip to check a local archive)'
}
