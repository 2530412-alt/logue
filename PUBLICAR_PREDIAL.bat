@echo off
rem FASE 5: el servidor lee el recibo de predial (OCR) y lo aprueba solo si trae 01/01/AAAA (sin anios futuros);
rem si no, va al delegado. Anios de adeudo por ciudadano.
rem Resultado en resultado_predial.txt
cd /d "%~dp0"
set "LOG=%~dp0resultado_predial.txt"
if exist "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
set "SRC=%~dp0frontend\shared\src"
set "BK=%~dp0backend\src"
echo === 0. RAMA === > "%LOG%"
git checkout integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_CHECKOUT >> "%LOG%" & goto fin)
if not exist "%~dp0_predial" (echo ERROR_FALTA_CARPETA_MAPA >> "%LOG%" & goto fin)
echo === 1. COPIAR ARCHIVOS === >> "%LOG%"
copy /Y "%~dp0_predial\kt\*.kt" "%SRC%\commonMain\kotlin\com\logue\frontend\" >> "%LOG%" 2>&1
copy /Y "%~dp0_predial\raiz\Dockerfile" "%~dp0Dockerfile" >> "%LOG%" 2>&1
copy /Y "%~dp0_predial\back\*.kt" "%BK%\main\kotlin\" >> "%LOG%" 2>&1
copy /Y "%~dp0_predial\backtest\*.kt" "%BK%\test\kotlin\" >> "%LOG%" 2>&1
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
git add frontend/shared/src Dockerfile backend/src/main/kotlin backend/src/test/kotlin PUBLICAR_PREDIAL.bat >> "%LOG%" 2>&1
git add -A backend/src/main/resources/web >> "%LOG%" 2>&1
git commit -m "Fase 5: validacion automatica del predial con OCR (01/01/AAAA, sin anios futuros), revision del delegado y anios de adeudo" >> "%LOG%" 2>&1
git push origin integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_RAMA >> "%LOG%" & goto fin)
git push origin integracion-aquago:main >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_MAIN >> "%LOG%" & goto fin)
rmdir /s /q "%~dp0_predial"
echo PUBLICADO_OK >> "%LOG%"
git log --oneline -1 >> "%LOG%" 2>&1
:fin
echo FIN >> "%LOG%"
