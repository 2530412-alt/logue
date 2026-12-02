@echo off
rem CALLES DE LAS CAMELINAS: el ciudadano ELIGE su calle de una lista (registro, perfil y pedir pipa)
rem y solo escribe el numero. El servidor guarda el catalogo de calles (GET /calles).
rem Compila web y app, prueba y sube a integracion-aquago y main. Resultado en resultado_calles.txt
cd /d "%~dp0"
set "LOG=%~dp0resultado_calles.txt"
if exist "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
set "SH=%~dp0frontend\shared"
set "FE=%SH%\src\commonMain\kotlin\com\logue\frontend"
set "FT=%SH%\src\commonTest\kotlin\com\logue\frontend"
set "BK=%~dp0backend\src"
echo === 0. RAMA === > "%LOG%"
git checkout integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_CHECKOUT >> "%LOG%" & goto fin)
if not exist "%~dp0_calles" (echo ERROR_FALTA_CARPETA_CALLES >> "%LOG%" & goto fin)
echo === 1. COPIAR ARCHIVOS === >> "%LOG%"
copy /Y "%~dp0_calles\kt\*.kt" "%FE%\" >> "%LOG%" 2>&1
copy /Y "%~dp0_calles\test\*.kt" "%FT%\" >> "%LOG%" 2>&1
copy /Y "%~dp0_calles\back\*.kt" "%BK%\main\kotlin\" >> "%LOG%" 2>&1
copy /Y "%~dp0_calles\backtest\*.kt" "%BK%\test\kotlin\" >> "%LOG%" 2>&1
copy /Y "%~dp0_calles\res\*.json" "%BK%\main\resources\" >> "%LOG%" 2>&1
echo === 2. PRUEBAS Y COMPILACION DE WEB Y APP === >> "%LOG%"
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
echo === 3. PRUEBAS DEL BACKEND === >> "%LOG%"
cd /d "%~dp0backend"
call gradlew.bat test --console=plain > "%~dp0resultado_backend.txt" 2>&1
if errorlevel 1 (echo ERROR_PRUEBAS_BACKEND ver resultado_backend.txt >> "%LOG%" & goto fin)
echo PRUEBAS_OK >> "%LOG%"
echo === 4. GIT === >> "%LOG%"
cd /d "%~dp0"
git add frontend/shared/src/commonMain/kotlin/com/logue/frontend/CampoCalle.kt frontend/shared/src/commonMain/kotlin/com/logue/frontend/AuthApi.kt frontend/shared/src/commonMain/kotlin/com/logue/frontend/Dtos.kt frontend/shared/src/commonMain/kotlin/com/logue/frontend/RegisterScreen.kt frontend/shared/src/commonMain/kotlin/com/logue/frontend/PerfilScreen.kt frontend/shared/src/commonMain/kotlin/com/logue/frontend/CiudadanoScreens.kt frontend/shared/src/commonMain/kotlin/com/logue/frontend/AuthValidation.kt frontend/shared/src/commonTest/kotlin/com/logue/frontend/CampoCalleTest.kt >> "%LOG%" 2>&1
git add backend/src/main/kotlin/Calles.kt backend/src/main/kotlin/TablasDb.kt backend/src/main/kotlin/Routing.kt backend/src/main/resources/calles_camelinas.json backend/src/test/kotlin/TablasDbTest.kt backend/src/test/kotlin/CallesTest.kt PUBLICAR_CALLES.bat >> "%LOG%" 2>&1
git add -A backend/src/main/resources/web >> "%LOG%" 2>&1
git commit -m "Calles de Las Camelinas: catalogo en el servidor (GET /calles) y lista para elegir la calle en registro, perfil y pedir pipa" >> "%LOG%" 2>&1
git push origin integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_RAMA >> "%LOG%" & goto fin)
git push origin integracion-aquago:main >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_MAIN >> "%LOG%" & goto fin)
rmdir /s /q "%~dp0_calles"
echo PUBLICADO_OK >> "%LOG%"
git log --oneline -1 >> "%LOG%" 2>&1
:fin
echo FIN >> "%LOG%"
