@echo off
title ClipList Laptop Server
cd /d "%~dp0backend"
echo.
echo ========================================================
echo   ClipList Laptop Backend Server (Local AI + Offline Sync)
echo ========================================================
echo.
powershell -NoProfile -Command "$ips = Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.InterfaceAlias -notmatch 'Loopback|vEthernet' -and $_.IPAddress -notmatch '^169\.254' } | Select-Object -ExpandProperty IPAddress; foreach ($ip in $ips) { Write-Host ('  Phone Laptop URL: http://' + $ip + ':8000') }"
echo.
echo   Keep this window open while scanning on Laptop mode.
echo   Press Ctrl+C to stop.
echo ========================================================
echo.
".venv\Scripts\python.exe" -m uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
pause
