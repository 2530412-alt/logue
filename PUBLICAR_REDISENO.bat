@echo off
rem REDISENO VISUAL (estetica de la propuesta web): letra Archivo, colores, encabezado, botones,
rem barra lateral del delegado e inicio de sesion. NO cambia funciones.
rem Regresa a la rama integracion-aquago (sin los nombres), compila web y app, prueba y sube a main.
rem Resultado en resultado_rediseno.txt
cd /d "%~dp0"
set "LOG=%~dp0resultado_rediseno.txt"
if exist "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
set "SH=%~dp0frontend\shared"
set "FE=%SH%\src\commonMain\kotlin\com\logue\frontend"
echo === 0. REGRESAR A integracion-aquago (sin nombres) === > "%LOG%"
git checkout integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_CHECKOUT: hay cambios sin guardar en git, revisa con Android Studio >> "%LOG%" & goto fin)
git pull origin integracion-aquago >> "%LOG%" 2>&1
echo === 1. APLICAR REDISENO === >> "%LOG%"
if not exist "%~dp0_rediseno" (echo ERROR_FALTA_CARPETA_REDISENO >> "%LOG%" & goto fin)
copy /Y "%~dp0_rediseno\kt\*.kt" "%FE%\" >> "%LOG%" 2>&1
if not exist "%SH%\src\commonMain\composeResources\font" mkdir "%SH%\src\commonMain\composeResources\font"
copy /Y "%~dp0_rediseno\font\*.ttf" "%SH%\src\commonMain\composeResources\font\" >> "%LOG%" 2>&1
copy /Y "%~dp0_rediseno\build.gradle.kts" "%SH%\build.gradle.kts" >> "%LOG%" 2>&1
copy /Y "%~dp0_rediseno\LICENCIA-FUENTE-Archivo-OFL.txt" "%SH%\" >> "%LOG%" 2>&1
echo === 2. COMPILAR WEB Y APP ANDROID === >> "%LOG%"
cd /d "%~dp0frontend"
call gradlew.bat :webApp:wasmJsBrowserDistribution :androidApp:assembleDebug --console=plain >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_COMPILAR >> "%LOG%" & goto fin)
cd /d "%~dp0"
for /r "frontend\androidApp\build\outputs\apk\debug" %%F in (*.apk) do copy /Y "%%F" "%~dp0AquaGo.apk" >> "%LOG%" 2>&1
echo APK_LISTO >> "%LOG%"
set "DIST=%~dp0frontend\webApp\build\dist\wasmJs\productionExecutable"
if not exist "%DIST%\index.html" (echo ERROR_NO_HAY_DIST >> "%LOG%" & goto fin)
echo === 3. COPIAR WEB AL BACKEND === >> "%LOG%"
set "WEB=%~dp0backend\src\main\resources\web"
if exist "%WEB%" rmdir /s /q "%WEB%"
xcopy "%DIST%" "%WEB%\" /E /I /Y >> "%LOG%" 2>&1
echo === 4. PRUEBAS DEL BACKEND === >> "%LOG%"
cd /d "%~dp0backend"
call gradlew.bat test --console=plain > "%~dp0resultado_backend.txt" 2>&1
if errorlevel 1 (echo ERROR_PRUEBAS_BACKEND ver resultado_backend.txt >> "%LOG%" & goto fin)
echo PRUEBAS_OK >> "%LOG%"
echo === 5. GIT === >> "%LOG%"
cd /d "%~dp0"
git add frontend/shared/src/commonMain/kotlin/com/logue/frontend frontend/shared/src/commonMain/composeResources/font frontend/shared/build.gradle.kts frontend/shared/LICENCIA-FUENTE-Archivo-OFL.txt PUBLICAR_REDISENO.bat >> "%LOG%" 2>&1
git add -A backend/src/main/resources/web >> "%LOG%" 2>&1
git commit -m "Rediseno visual con la estetica de la propuesta web: letra Archivo, colores, encabezado, barra lateral y login" >> "%LOG%" 2>&1
git push origin integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_RAMA >> "%LOG%" & goto fin)
git push origin integracion-aquago:main >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_MAIN >> "%LOG%" & goto fin)
rmdir /s /q "%~dp0_rediseno"
echo PUBLICADO_OK >> "%LOG%"
git log --oneline -1 >> "%LOG%" 2>&1
:fin
echo FIN >> "%LOG%"
