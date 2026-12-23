@echo off
cd /d "%~dp0"
cd ui
call npm ci || goto fail
call npm run build || goto fail
cd ..
if not exist public mkdir public
copy /Y ui\app.js public\app.js
call mvn clean package || goto fail
echo Visit http://127.0.0.1:8090 after startup. Ctrl+C to stop.
java -jar target\searchforge-1.0.jar
:fail
pause
