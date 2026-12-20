@echo off
setlocal EnableExtensions
cd /d "%~dp0"

echo === WonderShelf yt-dlp resolver ===
echo.

where python >nul 2>nul
if errorlevel 1 (
    echo [ERROR] Python not found on PATH.
    echo Install it from https://www.python.org/downloads/ and tick
    echo "Add python.exe to PATH", then run this file again.
    pause
    exit /b 1
)

echo [1/3] Installing/updating yt-dlp and dependencies ...
python -m pip install -q -U -r tools\ytdlp-server\requirements.txt
if errorlevel 1 (
    echo [WARN] pip install reported errors - trying to start anyway ...
)
where node >nul 2>nul || where deno >nul 2>nul || (
    echo [WARN] Node.js or Deno not found on PATH - yt-dlp needs one of them
    echo        to resolve YouTube streams. Install Node.js LTS from
    echo        https://nodejs.org/ and run this file again.
)

echo [2/3] Making sure firewall allows port 8765 ...
netsh advfirewall firewall show rule name="WonderShelf resolver 8765" | findstr /i "WonderShelf" >nul
if errorlevel 1 (
    netsh advfirewall firewall add rule name="WonderShelf resolver 8765" dir=in action=allow protocol=TCP localport=8765 >nul
    if errorlevel 1 (
        echo [WARN] Could not add the firewall rule - run this file ONCE as
        echo        Administrator, or allow TCP port 8765 manually.
    ) else (
        echo Firewall rule added for TCP 8765.
    )
) else (
    echo Firewall rule already present.
)

if /i "%~1"=="--startup" (
    echo [3/3] Enabling auto-start when you sign in to Windows ...
    reg add "HKCU\Software\Microsoft\Windows\CurrentVersion\Run" /v WonderShelfResolver /t REG_SZ /d "\"%~f0\"" /f >nul
    echo Auto-start ON - the resolver will now run every time you log in.
) else (
    echo [3/3] Tip: run "start-resolver.bat --startup" once to make it
    echo        start automatically with Windows - fully hands-off after that.
)

echo.
echo Starting resolver - keep this window open (or use --startup).
echo The app on the same Wi-Fi finds this resolver automatically.
echo Manual address: http://10.0.2.2:8765 (emulator)
echo or http://YOUR-PC-IP:8765 (real device).
echo.
python tools\ytdlp-server\server.py --port 8765
echo.
echo Resolver stopped.
pause
