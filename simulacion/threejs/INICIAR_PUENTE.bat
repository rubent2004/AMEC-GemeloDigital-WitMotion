@echo off
cd /d "%~dp0"
py -3 puente_threejs.py
if errorlevel 1 pause
