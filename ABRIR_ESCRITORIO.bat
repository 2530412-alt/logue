@echo off
rem Abre la aplicacion de escritorio del delegado (la misma app, conectada al mismo servidor y base de datos).
rem El archivo AquaGo-Escritorio.jar lo genera PUBLICAR_SRS.bat
cd /d "%~dp0"
set "JAVA=java"
if exist "C:\Program Files\Android\Android Studio\jbr\bin\javaw.exe" set "JAVA=C:\Program Files\Android\Android Studio\jbr\bin\javaw.exe"
if not exist "%~dp0AquaGo-Escritorio.jar" (echo Primero ejecuta PUBLICAR_SRS.bat & pause & exit /b)
start "" "%JAVA%" -jar "%~dp0AquaGo-Escritorio.jar"
