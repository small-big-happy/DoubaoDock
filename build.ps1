param([string]$Ide=$env:PYCHARM_HOME)
$ErrorActionPreference="Stop"
Set-Location $PSScriptRoot
if(!$Ide){throw "Set PYCHARM_HOME or pass -Ide <PyCharm folder>"}
$build=(Get-Content "$Ide\build.txt" -Raw).Trim()
if ($build -ne "PY-241.18034.82"){throw "Expected PyCharm 2024.1.4, got $build"}
$classes="out\classes-"+[guid]::NewGuid().ToString('N')
$lib="out\package\DoubaoDock\lib"
New-Item -ItemType Directory -Force $classes,$lib,dist | Out-Null
$sources=(Get-ChildItem src\dock\*.java).FullName
& "$Ide\jbr\bin\javac.exe" -encoding UTF-8 -proc:none --release 17 -cp "$Ide\lib\*" -d $classes $sources
if ($LASTEXITCODE){throw "Compile failed"}
& jar --create --file "$lib\DoubaoDock.jar" -C $classes . -C resources .
if ($LASTEXITCODE){throw "Jar failed"}
Compress-Archive -Path out\package\DoubaoDock -DestinationPath dist\DoubaoDock-1.1.0.zip -Force
Get-FileHash dist\DoubaoDock-1.1.0.zip


$themeLib="out\theme-package\DoubaoNight\lib"
New-Item -ItemType Directory -Force $themeLib | Out-Null
& jar --create --file "$themeLib\DoubaoNight.jar" -C theme .
if ($LASTEXITCODE){throw "Theme packaging failed"}
Compress-Archive -Path out\theme-package\DoubaoNight -DestinationPath dist\DoubaoNight-1.0.0.zip -Force
Copy-Item theme-settings\DoubaoBlack.icls dist -Force
