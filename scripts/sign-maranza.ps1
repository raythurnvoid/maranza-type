# Signs a maranza-type release APK. Keep the same key, or Android cannot update the installed app.
# The key is outside the repo, in %LOCALAPPDATA%\MaranzaTypeSigning.
param(
  [Parameter(Mandatory)][string]$Apk,
  [Parameter(Mandatory)][string]$OutputApk,
  [Parameter(Mandatory)][string]$BuildTools
)
$ErrorActionPreference = 'Stop'
$inputPath = (Resolve-Path -LiteralPath $Apk).Path
$outputPath = [IO.Path]::GetFullPath($OutputApk)
if (Test-Path -LiteralPath $outputPath) { throw 'Choose a new output file.' }
$signer = (Resolve-Path -LiteralPath (Join-Path $BuildTools 'lib/apksigner.jar')).Path
$java = (Get-Command java.exe).Source
$directory = Join-Path $env:LOCALAPPDATA 'MaranzaTypeSigning'
$key = Join-Path $directory 'maranza-type.p12'
if (!(Test-Path -LiteralPath $key)) { throw 'The signing key is missing. Restore the original key before signing.' }
$secret = ConvertTo-SecureString ([IO.File]::ReadAllText((Join-Path $directory 'password.dpapi')))
try {
  $env:MARANZA_APK_PASSWORD = [Net.NetworkCredential]::new('', $secret).Password
  & $java -jar $signer sign --ks $key --ks-key-alias maranza-type --ks-pass env:MARANZA_APK_PASSWORD --out $outputPath $inputPath
  if ($LASTEXITCODE) { throw 'Could not sign the APK.' }
  & $java -jar $signer verify --verbose --print-certs $outputPath
  if ($LASTEXITCODE) { throw 'APK verification failed.' }
} finally {
  Remove-Item Env:MARANZA_APK_PASSWORD -ErrorAction SilentlyContinue
  $secret.Dispose()
}
