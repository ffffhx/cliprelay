$ErrorActionPreference='Stop'
$root=Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$directory=Join-Path $root '.tools/uu-parity'
New-Item -ItemType Directory -Force -Path $directory | Out-Null
$binary=Join-Path $directory 'silent-worker-tests.exe'
$sources=@('silent-policy.cs','silent-files.cs','silent-exec.cs','silent-worker.cs','desktop-user.cs') | ForEach-Object {Join-Path (Join-Path $root 'windows/remote-desktop') $_}
& "$env:SystemRoot/Microsoft.NET/Framework64/v4.0.30319/csc.exe" /nologo /codepage:65001 /target:exe /platform:x64 /main:SilentWorkerTests "/out:$binary" /r:System.Web.Extensions.dll (Join-Path $PSScriptRoot 'silent-worker.cs') @sources
if($LASTEXITCODE -ne 0){throw 'Silent worker tests did not compile.'}
& $binary
exit $LASTEXITCODE
