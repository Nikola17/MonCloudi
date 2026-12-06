<#
.SYNOPSIS
  Installe MonCloudi sur une Samsung Smart TV (TizenOS) en Mode Developpeur.
.EXAMPLE
  .\install-samsung-tv.ps1 -TvIp 192.168.1.42
#>
param(
    [Parameter(Mandatory = $false)]
    [string]$TvIp,
    [Parameter(Mandatory = $false)]
    [string]$WgtPath = ".\MonCloudi-samsung-tizen.wgt",
    [Parameter(Mandatory = $false)]
    [string]$CertProfile
)

$ErrorActionPreference = "Stop"
Write-Host ""
Write-Host "=== Installateur MonCloudi pour Samsung Smart TV (TizenOS) ===" -ForegroundColor Cyan

if (-not $TvIp) {
    $TvIp = Read-Host "Adresse IP de votre TV Samsung (ex: 192.168.1.42)"
}
if (-not (Test-Path $WgtPath)) {
    Write-Host "Telechargement de la derniere version MonCloudi Samsung TV depuis GitHub..." -ForegroundColor Yellow
    $WgtPath = Join-Path $env:TEMP "MonCloudi-samsung-tizen.wgt"
    Invoke-WebRequest -Uri "https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt" -OutFile $WgtPath
}

$sdb = Get-Command sdb -ErrorAction SilentlyContinue
$tizen = Get-Command tizen -ErrorAction SilentlyContinue
if (-not $sdb) {
    $candidates = @(
        "$env:USERPROFILE\tizen-studio\tools\sdb.exe",
        "C:\tizen-studio\tools\sdb.exe"
    )
    foreach ($c in $candidates) { if (Test-Path $c) { $sdb = $c; break } }
}
if (-not $tizen) {
    $candidates = @(
        "$env:USERPROFILE\tizen-studio\tools\ide\bin\tizen.bat",
        "C:\tizen-studio\tools\ide\bin\tizen.bat"
    )
    foreach ($c in $candidates) { if (Test-Path $c) { $tizen = $c; break } }
}

if (-not $sdb -or -not $tizen) {
    Write-Host ""
    Write-Host "Tizen Studio CLI introuvable dans le PATH." -ForegroundColor Red
    Write-Host "Option 1 (recommandee) : Installez Tizen Studio depuis https://developer.tizen.org/development/tizen-studio/download"
    Write-Host "Option 2 (sans Tizen Studio) : Installez TizenBrew sur votre TV Samsung et ajoutez le module GitHub Nikola17/MonCloudi."
    exit 1
}

$sdbCmd = if ($sdb -is [string]) { $sdb } else { $sdb.Source }
$tizenCmd = if ($tizen -is [string]) { $tizen } else { $tizen.Source }

Write-Host "Connexion a la TV Samsung $TvIp..." -ForegroundColor Yellow
& $sdbCmd connect "${TvIp}:26101"
& $sdbCmd devices

$workDir = Join-Path $env:TEMP "moncloudi-wgt-extract"
if (Test-Path $workDir) { Remove-Item -Recurse -Force $workDir }
Expand-Archive -Path $WgtPath -DestinationPath $workDir -Force

if ($CertProfile) {
    Write-Host "Signature du paquet .wgt avec le profil '$CertProfile'..." -ForegroundColor Yellow
    & $tizenCmd package -t wgt -s $CertProfile -- $workDir
} else {
    Write-Host "Signature du paquet .wgt avec le profil certificat actif..." -ForegroundColor Yellow
    & $tizenCmd package -t wgt -- $workDir
}

$signedWgt = Get-ChildItem -Path $workDir -Filter "*.wgt" | Select-Object -First 1
if (-not $signedWgt) { throw "Paquet signe introuvable. Verifiez votre profil de certificat Samsung dans Tizen Studio." }

Write-Host "Installation sur la TV Samsung ($TvIp)..." -ForegroundColor Green
& $tizenCmd install -n $signedWgt.Name -t "${TvIp}:26101" -- $workDir

Write-Host ""
Write-Host "MonCloudi est installe sur votre TV Samsung ! Ouvrez le menu Apps pour le lancer." -ForegroundColor Green
