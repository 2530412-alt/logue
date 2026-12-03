@echo off
rem PUNTOS 13 a 18 JUNTOS: domicilio bloqueado, repartidores y asignacion automatica, verificacion del registro,
rem modo sin conexion con conflictos, mapa de la entrega + Google Maps + GPS.
rem Resultado en resultado_todo.txt
cd /d "%~dp0"
set "LOG=%~dp0resultado_todo.txt"
if exist "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
echo === 0. RAMA === > "%LOG%"
git checkout integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_CHECKOUT >> "%LOG%" & goto fin)
if not exist "%~dp0_todo2" (echo ERROR_FALTA_CARPETA_TODO2 >> "%LOG%" & goto fin)
echo === 1. COPIAR ARCHIVOS === >> "%LOG%"
xcopy "%~dp0_todo2\*" "%~dp0" /E /I /Y >> "%LOG%" 2>&1
if exist "%~dp0_dom" rmdir /s /q "%~dp0_dom"
if exist "%~dp0PUBLICAR_DOMICILIO.bat" del /q "%~dp0PUBLICAR_DOMICILIO.bat"
echo === 2. PRUEBAS DEL BACKEND === >> "%LOG%"
cd /d "%~dp0backend"
call gradlew.bat test --console=plain > "%~dp0resultado_backend.txt" 2>&1
if errorlevel 1 (echo ERROR_PRUEBAS_BACKEND ver resultado_backend.txt >> "%LOG%" & goto fin)
echo PRUEBAS_BACKEND_OK >> "%LOG%"
echo === 3. PRUEBAS Y COMPILACION DE WEB Y APP === >> "%LOG%"
cd /d "%~dp0frontend"
call gradlew.bat :shared:testAndroidHostTest :webApp:wasmJsBrowserDistribution :androidApp:assembleDebug --console=plain > "%~dp0resultado_frontend.txt" 2>&1
if errorlevel 1 (echo ERROR_FRONTEND ver resultado_frontend.txt >> "%LOG%" & goto fin)
echo FRONTEND_OK >> "%LOG%"
cd /d "%~dp0"
for /r "frontend\androidApp\build\outputs\apk\debug" %%F in (*.apk) do copy /Y "%%F" "%~dp0AquaGo.apk" >> "%LOG%" 2>&1
set "DIST=%~dp0frontend\webApp\build\dist\wasmJs\productionExecutable"
if not exist "%DIST%\index.html" (echo ERROR_NO_HAY_DIST >> "%LOG%" & goto fin)
set "WEB=%~dp0backend\src\main\resources\web"
if exist "%WEB%" rmdir /s /q "%WEB%"
xcopy "%DIST%" "%WEB%\" /E /I /Y >> "%LOG%" 2>&1
echo === 4. PRUEBAS DEL BACKEND CON LA WEB NUEVA === >> "%LOG%"
cd /d "%~dp0backend"
call gradlew.bat test --console=plain >> "%~dp0resultado_backend.txt" 2>&1
if errorlevel 1 (echo ERROR_PRUEBAS_BACKEND ver resultado_backend.txt >> "%LOG%" & goto fin)
echo PRUEBAS_OK >> "%LOG%"
echo === 5. GIT === >> "%LOG%"
cd /d "%~dp0"
git add frontend/shared/src frontend/androidApp/src backend/src/main/kotlin backend/src/test/kotlin PUBLICAR_TODO.bat >> "%LOG%" 2>&1
git add -A backend/src/main/resources/web >> "%LOG%" 2>&1
git commit -m "Puntos 13-18: domicilio con autorizacion, repartidores y asignacion automatica, verificacion del registro, offline con conflictos, mapa y GPS" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>" -m "Claude-Session: https://claude.ai/code/session_01VTa6ppJWJ1rcPHoHnMmbck" >> "%LOG%" 2>&1
git push origin integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_RAMA >> "%LOG%" & goto fin)
git push origin integracion-aquago:main >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_MAIN >> "%LOG%" & goto fin)
rmdir /s /q "%~dp0_todo2"
echo PUBLICADO_OK >> "%LOG%"
git log --oneline -1 >> "%LOG%" 2>&1
:fin
echo FIN >> "%LOG%"
