@echo off
rem CUMPLIR EL SRS: pipas, folio de cita, calculo de litros, letra y contraste, push, aplicacion de escritorio
rem y menu agrupado. Prueba todo, compila la web, la app y el escritorio, sube la rama cumplir-srs,
rem la junta con main y Render se redespliega solo. Resultado en resultado_srs.txt
cd /d "%~dp0"
set "LOG=%~dp0resultado_srs.txt"
if exist "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
echo.
echo  Publicando AquaGo (cumplir el SRS). Tarda unos minutos, no cierres esta ventana...
echo.
echo === 0. RAMA === > "%LOG%"
git checkout cumplir-srs >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_CHECKOUT >> "%LOG%" & goto fin)
echo  [1/5] Pruebas del servidor...
echo === 1. PRUEBAS DEL BACKEND === >> "%LOG%"
cd /d "%~dp0backend"
call gradlew.bat test --console=plain > "%~dp0resultado_backend.txt" 2>&1
if errorlevel 1 (echo ERROR_PRUEBAS_BACKEND ver resultado_backend.txt >> "%LOG%" & goto fin)
echo PRUEBAS_BACKEND_OK >> "%LOG%"
echo  [2/5] Compilando web, app del telefono y aplicacion de escritorio...
echo === 2. PRUEBAS Y COMPILACION DE WEB, APP Y ESCRITORIO === >> "%LOG%"
cd /d "%~dp0frontend"
call gradlew.bat :shared:testAndroidHostTest :shared:desktopTest :webApp:wasmJsBrowserDistribution :androidApp:assembleDebug :desktopApp:packageUberJarForCurrentOS --console=plain > "%~dp0resultado_frontend.txt" 2>&1
if errorlevel 1 (echo ERROR_FRONTEND ver resultado_frontend.txt >> "%LOG%" & goto fin)
echo FRONTEND_OK >> "%LOG%"
cd /d "%~dp0"
for /r "frontend\androidApp\build\outputs\apk\debug" %%F in (*.apk) do copy /Y "%%F" "%~dp0AquaGo.apk" >> "%LOG%" 2>&1
for /r "frontend\desktopApp\build\compose\jars" %%F in (*.jar) do copy /Y "%%F" "%~dp0AquaGo-Escritorio.jar" >> "%LOG%" 2>&1
echo  [3/5] Copiando la web nueva al servidor...
set "DIST=%~dp0frontend\webApp\build\dist\wasmJs\productionExecutable"
if not exist "%DIST%\index.html" (echo ERROR_NO_HAY_DIST >> "%LOG%" & goto fin)
set "WEB=%~dp0backend\src\main\resources\web"
if exist "%WEB%" rmdir /s /q "%WEB%"
xcopy "%DIST%" "%WEB%\" /E /I /Y >> "%LOG%" 2>&1
echo === 3. PRUEBAS DEL BACKEND CON LA WEB NUEVA === >> "%LOG%"
cd /d "%~dp0backend"
call gradlew.bat test --console=plain >> "%~dp0resultado_backend.txt" 2>&1
if errorlevel 1 (echo ERROR_PRUEBAS_BACKEND ver resultado_backend.txt >> "%LOG%" & goto fin)
echo PRUEBAS_OK >> "%LOG%"
echo  [4/5] Subiendo a GitHub...
echo === 4. GIT: RAMA cumplir-srs === >> "%LOG%"
cd /d "%~dp0"
git add backend/src/main/kotlin backend/src/test/kotlin PUBLICAR_SRS.bat ABRIR_ESCRITORIO.bat >> "%LOG%" 2>&1
git add -A backend/src/main/resources/web >> "%LOG%" 2>&1
git commit -m "Cumplir el SRS: folio nuevo al recuperar de la papelera y web compilada con los cambios" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>" -m "Claude-Session: https://claude.ai/code/session_01VTa6pohhXsXwJiV47AN8w5" >> "%LOG%" 2>&1
git push origin cumplir-srs >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_RAMA >> "%LOG%" & goto fin)
echo  [5/5] Juntando con main para que Render lo despliegue...
echo === 5. GIT: MAIN (Render se redespliega) === >> "%LOG%"
git checkout main >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_CHECKOUT_MAIN >> "%LOG%" & goto fin)
git pull origin main >> "%LOG%" 2>&1
git merge --no-ff cumplir-srs -m "Cumplir el SRS (rama cumplir-srs)" >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_MERGE >> "%LOG%" & git merge --abort >> "%LOG%" 2>&1 & git checkout cumplir-srs >> "%LOG%" 2>&1 & goto fin)
git push origin main >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_MAIN >> "%LOG%" & git checkout cumplir-srs >> "%LOG%" 2>&1 & goto fin)
git checkout cumplir-srs >> "%LOG%" 2>&1
echo PUBLICADO_OK >> "%LOG%"
git log --oneline -3 main >> "%LOG%" 2>&1
:fin
echo FIN >> "%LOG%"
echo.
findstr /C:"PUBLICADO_OK" "%LOG%" >nul && (
  echo  LISTO. Render ya se esta redesplegando: en unos 5 minutos estara la version nueva en
  echo  https://logue-backend.onrender.com/web/
  echo  App del telefono: AquaGo.apk   Aplicacion de escritorio: ABRIR_ESCRITORIO.bat
) || (
  echo  ALGO FALLO. Abre resultado_srs.txt y pasale el contenido a Claude.
)
echo.
pause
