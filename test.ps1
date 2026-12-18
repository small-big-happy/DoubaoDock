param([switch]$Normal, [switch]$Drag, [switch]$Live, [string]$ide=$env:PYCHARM_HOME)
Set-Location $PSScriptRoot
if(!$Ide){throw "Set PYCHARM_HOME or pass -Ide <PyCharm folder>"}
$extra=@()
if($Drag -and $Live){throw "Drag tests require the fixture"}
if($Drag){$extra+="drag"}
if(!$Live){$extra+="mock"}
if($Normal){$extra+="normal"}
$cp="out\package\DoubaoDock\lib\DoubaoDock.jar;$ide\lib\*"
& "$ide\jbr\bin\javac.exe" -encoding UTF-8 -cp $cp -d out\tests tests\PanelTest.java tests\WindowFixture.java tests\DragTest.java
if($LASTEXITCODE){throw "Test compilation failed"}
if(!$LASTEXITCODE){& "$ide\jbr\bin\java.exe" "-Djna.boot.library.path=$ide\lib\jna\amd64" "-Djna.nosys=true" "-Djna.noclasspath=true" -cp "out\tests;$cp" dock.PanelTest @extra}
if($LASTEXITCODE){throw "Test failed"}
