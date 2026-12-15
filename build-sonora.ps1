param([switch]$Install, [switch]$Offline, [switch]$Clean, [string]$Serial)

$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
$oldJava = $env:JAVA_HOME
$lock = $null
try {
    if (!$env:JAVA_HOME) {
        $jdk = Get-ChildItem 'tools/java/jdk-17*' -Directory | Select-Object -First 1
        if ($jdk) { $env:JAVA_HOME = $jdk.FullName }
    }
    $directory = [IO.Directory]::CreateDirectory((Join-Path $PSScriptRoot '.gradle'))
    $path = Join-Path $directory.FullName 'sonora-debug.lock'
    while (!$lock) {
        try { $lock = [IO.File]::Open($path, 'OpenOrCreate', 'ReadWrite', 'None') }
        catch [IO.IOException] {
            if (($_.Exception.HResult -band 65535) -notin 32,33) { throw }
            Write-Host 'Waiting for the current SONORA build...'
            Start-Sleep -Seconds 5
        }
    }

    function Get-SonoraInputs {
        $paths = @('app/src/main','app/src/debug','core-audio/src/main','core-audio/src/debug',
            'app/build.gradle.kts','core-audio/build.gradle.kts','build.gradle.kts',
            'settings.gradle.kts','gradle.properties','gradle')
        foreach ($item in $paths) {
            if (Test-Path $item) {
                $files = if (Test-Path -LiteralPath $item -PathType Leaf) {
                    Get-Item -LiteralPath $item
                } else { Get-ChildItem -LiteralPath $item -File -Recurse }
                $files | ForEach-Object {
                    "$($_.FullName) $($_.LastWriteTimeUtc.Ticks) $($_.Length)"
                }
            }
        }
    }
    $options = @(':app:assembleDebug','-PisolatedQa=false','-PsonoraUniversal=false','--console=plain')
    if ($Offline) { $options += '--offline' }
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        $before = Get-SonoraInputs
        if ($Clean -and $attempt -eq 1) { & .\gradlew.bat :app:clean @options }
        else { & .\gradlew.bat @options }
        if ($LASTEXITCODE) { throw 'Gradle failed. No APK installed.' }
        if (!(Compare-Object $before (Get-SonoraInputs))) { break }
        if ($attempt -eq 3) { throw 'Sources are still changing. No APK installed.' }
        Write-Host 'Sources changed during compilation. Rebuilding...'
    }
    $output = 'app/build/outputs/apk/debug'
    $info = Get-Content "$output/output-metadata.json" -Raw | ConvertFrom-Json
    if ($info.applicationId -ne 'com.sonora' -or $info.variantName -ne 'debug' -or
        $info.elements.Count -ne 1 -or $info.elements[0].outputFile -ne 'app-debug.apk') {
        throw 'Unexpected package or variant in the debug output.'
    }
    $apk = (Resolve-Path "$output/app-debug.apk").Path
    $hash = (Get-FileHash $apk -Algorithm SHA256).Hash
    Write-Host "$apk SHA256 $hash"
    if ($Install) {
        $adb = if (Test-Path 'tools/android-sdk/platform-tools/adb.exe') {
            (Resolve-Path 'tools/android-sdk/platform-tools/adb.exe').Path
        } else { 'adb' }
        $target = @()
        if ($Serial) { $target = @('-s', $Serial) }
        & $adb @target install -r $apk
        if ($LASTEXITCODE) { throw 'APK installation failed.' }
        $base = (& $adb @target shell pm path com.sonora | Where-Object { $_ -match '/base.apk$' }) -replace '^package:', ''
        if (!$base) { throw 'Installed base APK not found.' }
        $installed = & $adb @target shell sha256sum $base
        if ($LASTEXITCODE -or ($installed -split '\s+')[0] -ne $hash) { throw 'Cannot verify installed APK.' }
        Write-Host 'Verified installed com.sonora SHA256.'
    }
} finally {
    if ($lock) { $lock.Dispose() }
    $env:JAVA_HOME = $oldJava
    Pop-Location
}
