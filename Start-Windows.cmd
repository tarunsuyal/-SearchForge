@echo off
cd /d "%~dp0"
docker info >nul 2>&1
if errorlevel 1 (
 echo Open Docker Desktop in Linux container mode and try again.
 goto fail
)
if not exist .env (
 powershell.exe -NoProfile -Command "$pwdValue=[guid]::NewGuid().ToString('N'); @(('DB_PASSWORD='+$pwdValue),'WEB_PORT=8090') | Set-Content -Encoding ascii .env"
 if errorlevel 1 goto fail
)
docker compose build app || goto fail
docker compose up -d --pull missing || goto fail
docker compose ps
powershell.exe -NoProfile -Command "$port=(Get-Content .env | Where-Object {$_ -like 'WEB_PORT=*'}) -replace 'WEB_PORT=',''; $url='http://127.0.0.1:'+$port; Write-Host 'Opening' $url; for($i=0;$i -lt 60;$i++){try{$s=Invoke-RestMethod ($url+'/api/stats') -TimeoutSec 5; if($s.shards){Start-Process $url;exit 0}}catch{};Start-Sleep 2};exit 1"
if errorlevel 1 goto fail
exit /b 0
:fail
echo See README.md for troubleshooting. Try docker compose logs --tail 40 app
pause
exit /b 1
