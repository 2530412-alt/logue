@echo off
rem FASES 3, 4, 6, 7, 8, 9, 10 y 11 + PORTADA CON LA PIPA + APP MOVIL MAS LIMPIA
rem  - Inicio del delegado (tablero), Calles y mapa, Respaldos, Papelera, Bitacora, avisos en la app
rem  - Sin duplicados (comprobantes, pipas del mismo dia, telefonos y correos)
rem Compila web y app, corre TODAS las pruebas y, solo si todo pasa, sube a integracion-aquago y main.
rem Resultado en resultado_fases.txt
cd /d "%~dp0"
set "LOG=%~dp0resultado_fases.txt"
if exist "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
set "SH=%~dp0frontend\shared"
set "FE=%SH%\src\commonMain\kotlin\com\logue\frontend"
set "FT=%SH%\src\commonTest\kotlin\com\logue\frontend"
set "BK=%~dp0backend\src"
echo === 0. RAMA === > "%LOG%"
git checkout integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_CHECKOUT >> "%LOG%" & goto fin)
if not exist "%~dp0_fases" (echo ERROR_FALTA_CARPETA_FASES >> "%LOG%" & goto fin)
echo === 1. COPIAR ARCHIVOS === >> "%LOG%"
copy /Y "%~dp0_fases\kt\*.kt" "%FE%\" >> "%LOG%" 2>&1
copy /Y "%~dp0_fases\test\*.kt" "%FT%\" >> "%LOG%" 2>&1
copy /Y "%~dp0_fases\back\*.kt" "%BK%\main\kotlin\" >> "%LOG%" 2>&1
copy /Y "%~dp0_fases\backtest\*.kt" "%BK%\test\kotlin\" >> "%LOG%" 2>&1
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
git add frontend/shared/src/commonMain/kotlin/com/logue/frontend frontend/shared/src/commonTest/kotlin/com/logue/frontend/GestionVistaTest.kt >> "%LOG%" 2>&1
git add backend/src/main/kotlin backend/src/test/kotlin PUBLICAR_FASES.bat >> "%LOG%" 2>&1
git add -A backend/src/main/resources/web >> "%LOG%" 2>&1
git commit -m "Fases 3,4,6-11: tablero, calles y mapa, respaldos de 50 dias, papelera, sin duplicados, bitacora y avisos; portada con la pipa y app movil mas limpia" >> "%LOG%" 2>&1
git push origin integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_RAMA >> "%LOG%" & goto fin)
git push origin integracion-aquago:main >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_MAIN >> "%LOG%" & goto fin)
rmdir /s /q "%~dp0_fases"
echo PUBLICADO_OK >> "%LOG%"
git log --oneline -1 >> "%LOG%" 2>&1
:fin
echo FIN >> "%LOG%"
