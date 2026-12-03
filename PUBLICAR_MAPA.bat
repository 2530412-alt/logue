@echo off
rem MAPA REAL (OpenStreetMap + satelite, y boton "Abrir en Google Maps"), CORREO AL DELEGADO cuando
rem alguien agenda una pipa, y boton SALIR siempre visible en la barra lateral.
rem Resultado en resultado_mapa.txt
cd /d "%~dp0"
set "LOG=%~dp0resultado_mapa.txt"
if exist "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
set "SRC=%~dp0frontend\shared\src"
set "BK=%~dp0backend\src"
echo === 0. RAMA === > "%LOG%"
git checkout integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_CHECKOUT >> "%LOG%" & goto fin)
if not exist "%~dp0_mapa" (echo ERROR_FALTA_CARPETA_MAPA >> "%LOG%" & goto fin)
echo === 1. COPIAR ARCHIVOS === >> "%LOG%"
copy /Y "%~dp0_mapa\kt\*.kt" "%SRC%\commonMain\kotlin\com\logue\frontend\" >> "%LOG%" 2>&1
copy /Y "%~dp0_mapa\wasm\WebPlataforma.kt" "%SRC%\wasmJsMain\kotlin\com\logue\frontend\" >> "%LOG%" 2>&1
copy /Y "%~dp0_mapa\js\WebPlataforma.kt" "%SRC%\jsMain\kotlin\com\logue\frontend\" >> "%LOG%" 2>&1
copy /Y "%~dp0_mapa\web\aquago-web.js" "%~dp0frontend\webApp\src\webMain\resources\" >> "%LOG%" 2>&1
copy /Y "%~dp0_mapa\back\*.kt" "%BK%\main\kotlin\" >> "%LOG%" 2>&1
copy /Y "%~dp0_mapa\backtest\*.kt" "%BK%\test\kotlin\" >> "%LOG%" 2>&1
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
git add frontend/shared/src frontend/webApp/src/webMain/resources/aquago-web.js backend/src/main/kotlin backend/src/test/kotlin PUBLICAR_MAPA.bat >> "%LOG%" 2>&1
git add -A backend/src/main/resources/web >> "%LOG%" 2>&1
git commit -m "Mapa real con OpenStreetMap y satelite, correo al delegado cuando agendan una pipa y boton Salir siempre visible" >> "%LOG%" 2>&1
git push origin integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_RAMA >> "%LOG%" & goto fin)
git push origin integracion-aquago:main >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_MAIN >> "%LOG%" & goto fin)
rmdir /s /q "%~dp0_mapa"
echo PUBLICADO_OK >> "%LOG%"
git log --oneline -1 >> "%LOG%" 2>&1
:fin
echo FIN >> "%LOG%"
