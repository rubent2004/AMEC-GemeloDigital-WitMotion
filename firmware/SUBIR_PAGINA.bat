@echo off
rem Sube la pagina web (carpeta AMEC_WitMotion\data) al ESP32 por Wi-Fi.
rem Uso: doble clic, o desde la terminal: SUBIR_PAGINA.bat 192.168.1.113
cd /d "%~dp0"
python subir_pagina.py %*
pause
