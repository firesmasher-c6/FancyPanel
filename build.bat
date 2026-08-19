@echo off
cls
powershell Write-Host "=========================[ FANCYPANEL ]=========================" -ForegroundColor Green
powershell Write-Host "= By FireSmasher -- Version 1.2.5"
powershell Write-Host "================================================================" -ForegroundColor Green

if exist .\target (
    powershell Remove-Item -Recurse -Force .\target
    echo Deleted Target Folder
)

powershell Write-Host "Reading pom.xml" -ForegroundColor Yellow
type pom.xml

powershell Write-Host "Packaging FancyPanel-1.2.5" -ForegroundColor Yellow
cls
powershell mvn package
cls
