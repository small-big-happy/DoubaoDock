param([switch]$Normal, [switch]$Drag, [switch]$Live, [switch]$Windows, [switch]$Focus, [switch]$ClickMaximize, [switch]$TraceWindows, [string]$ide=$env:PYCHARM_HOME)
Set-Location $PSScriptRoot
if(!$Ide){throw "Set PYCHARM_HOME or pass -Ide <PyCharm folder>"}
$extra=@()
if($Drag -and $Live){throw "Drag tests require the fixture"}
if($Drag){$extra+="drag"}
if(!$Live){$extra+="mock"}
if($Normal){$extra+="normal"}
if($ClickMaximize -and (!$Windows -or !$Live)){throw "Use -Windows -Live for button tests"}
if($Windows -and $Drag){throw "Run drag and desktop tests separately"}
if($TraceWindows){$extra+="trace"}
if($ClickMaximize){$extra+="mouse"}
if($Live){$extra+="live"}
if($Focus -and ($Live -or $Windows -or $Drag -or $Normal)){throw "Run -Focus separately with the fixture"}
$testClass=if($Focus){"dock.FocusTest"}elseif($Windows){"dock.DesktopExitTest"}else{"dock.PanelTest"}
$cp="out\package\DoubaoDock\lib\DoubaoDock.jar;$ide\lib\*"
& "$ide\jbr\bin\javac.exe" -encoding UTF-8 -cp $cp -d out\tests tests\PanelTest.java tests\WindowFixture.java tests\DragTest.java tests\DesktopExitTest.java tests\FocusTest.java
if($LASTEXITCODE){throw "Test compilation failed"}
if(!$LASTEXITCODE){& "$ide\jbr\bin\java.exe" "-Djna.boot.library.path=$ide\lib\jna\amd64" "-Djna.nosys=true" "-Djna.noclasspath=true" -cp "out\tests;$cp" $testClass @extra}
if($LASTEXITCODE){throw "Test failed"}
