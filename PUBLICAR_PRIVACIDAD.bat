@echo off
rem Sube el aviso de privacidad (lo pide Google para publicar el inicio de sesion con Google).
rem Resultado en resultado_privacidad.txt
cd /d "%~dp0"
set "LOG=%~dp0resultado_privacidad.txt"
echo === GIT === > "%LOG%"
git checkout integracion-aquago >> "%LOG%" 2>&1
git add backend/src/main/resources/web/privacidad.html frontend/webApp/src/webMain/resources/privacidad.html PUBLICAR_PRIVACIDAD.bat >> "%LOG%" 2>&1
git commit -m "Web: aviso de privacidad en /web/privacidad.html (requisito de Google para publicar el inicio con Google)" >> "%LOG%" 2>&1
git push origin integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_RAMA >> "%LOG%" & goto fin)
git push origin integracion-aquago:main >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_MAIN >> "%LOG%" & goto fin)
echo PUBLICADO_OK >> "%LOG%"
git log --oneline -1 >> "%LOG%" 2>&1
:fin
echo FIN >> "%LOG%"
