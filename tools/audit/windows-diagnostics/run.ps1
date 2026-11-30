$ErrorActionPreference = 'Stop'
$expected = '724b2d5e5d43f15429e91a86b71be132df194354'
if ((git merge-base $expected HEAD).Trim() -ne $expected) {
    throw 'QA commit must extend the named exporter source.'
}
git diff --exit-code $expected -- common/src/main
if ($LASTEXITCODE -ne 0) { throw 'Production Java source differs from the named commit.' }
if ($env:RUNNER_ENVIRONMENT -ne 'github-hosted' -or $env:RUNNER_OS -ne 'Windows') {
    throw 'Exact Windows hosted-runner environment required.'
}
$root = Join-Path $env:RUNNER_TEMP "mcmods-diagnostics-${env:GITHUB_RUN_ID}-${env:GITHUB_RUN_ATTEMPT}"
$output = New-Item -ItemType Directory -Path (Join-Path $root 'evidence')
$deps = New-Item -ItemType Directory -Path (Join-Path $root 'deps')
$classes = New-Item -ItemType Directory -Path (Join-Path $root 'classes')
$source = 'common/src/main/java/cn/mcmod/wiki/exporter/'
$diagnostics = Join-Path $source 'task/LocalExportDiagnostics.java'
$logger = Join-Path $source 'McModsExporter.java'
$sources = @($diagnostics, $logger)
$versions = @{
    'gson-2.10.jar' = @{
        uri = 'https://libraries.minecraft.net/com/google/code/gson/gson/2.10/gson-2.10.jar'
        sha256 = '0cdd163ce3598a20fc04eee71b140b24f6f2a3b35f0a499dbbdd9852e83fbfaf'
    }
    'slf4j-api-2.0.1.jar' = @{
        uri = 'https://libraries.minecraft.net/org/slf4j/slf4j-api/2.0.1/slf4j-api-2.0.1.jar'
        sha256 = 'b36b99b8d99ea7857554d9b25dfdbd1fb25378c926f7b9e0249983c99335b2c4'
    }
}
foreach ($item in $versions.GetEnumerator()) {
    $target = Join-Path $deps.FullName $item.Key
    Invoke-WebRequest -UseBasicParsing -Uri $item.Value.uri -OutFile $target
    if ((Get-FileHash -Algorithm SHA256 -LiteralPath $target).Hash.ToLowerInvariant() -ne $item.Value.sha256) {
        throw 'Minecraft library SHA-256 mismatch.'
    }
}
$paths = (Get-ChildItem -LiteralPath $deps.FullName -File | Sort-Object Name | ForEach-Object FullName) -join [IO.Path]::PathSeparator
$groupSid = [System.Security.Principal.SecurityIdentifier]::new([System.Security.Principal.WellKnownSidType]::BuiltinUsersSid, $null)
$group = $groupSid.Translate([System.Security.Principal.NTAccount]).Value
$adminSid = [System.Security.Principal.SecurityIdentifier]::new([System.Security.Principal.WellKnownSidType]::BuiltinAdministratorsSid, $null)
$administrators = $adminSid.Translate([System.Security.Principal.NTAccount]).Value
$identity = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name
$operatingSystem = Get-CimInstance Win32_OperatingSystem
$metadata = [ordered]@{
    source = $expected
    harness = (git rev-parse HEAD).Trim()
    sourceDigests = [ordered]@{
        localExportDiagnostics = (Get-FileHash -Algorithm SHA256 -LiteralPath $diagnostics).Hash.ToLowerInvariant()
        exporterLogger = (Get-FileHash -Algorithm SHA256 -LiteralPath $logger).Hash.ToLowerInvariant()
    }
    windowsEdition = $operatingSystem.Caption
    osVersion = $operatingSystem.Version
    runnerImage = $env:ImageVersion
    runner = $env:RUNNER_ENVIRONMENT
    workflowRun = $env:GITHUB_RUN_ID
    libraries = $versions
    compiler = (& javac -version 2>&1 | Out-String).Trim()
    jdkExecutableSha256 = (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $env:JAVA_HOME 'bin/java.exe')).Hash.ToLowerInvariant()
}
$metadata | ConvertTo-Json -Depth 6 | Set-Content -Encoding UTF8 (Join-Path $output.FullName 'metadata.json')
& javac --release 17 -encoding UTF-8 -cp $paths -d $classes.FullName @sources 'tools/audit/windows-diagnostics/WindowsDiagnosticProbe.java'
if ($LASTEXITCODE -ne 0) { throw 'JDK 17 compilation failed.' }
$classPath = $classes.FullName + [IO.Path]::PathSeparator + $paths
& java -cp $classPath cn.mcmod.wiki.exporter.task.WindowsDiagnosticProbe $root (Join-Path $output.FullName 'acl.json') $group $identity $administrators
if ($LASTEXITCODE -ne 0) { throw 'Actual Windows diagnostic ACL or recovery assertion failed.' }
