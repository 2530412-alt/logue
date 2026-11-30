@echo off
rem App movil: nombre "AquaGo" e icono de la gota. Sube los cambios a GitHub y luego compila e instala en el telefono.
rem Resultado en resultado_icono.txt (y resultado_telefono.txt para la instalacion)
cd /d "%~dp0"
set "LOG=%~dp0resultado_icono.txt"
echo === GIT === > "%LOG%"
git checkout integracion-aquago >> "%LOG%" 2>&1
git add frontend/androidApp/src/main/AndroidManifest.xml frontend/androidApp/src/main/res PUBLICAR_ICONO.bat >> "%LOG%" 2>&1
git commit -m "App movil: nombre AquaGo e icono de gota en lugar del de Android" >> "%LOG%" 2>&1
git push origin integracion-aquago >> "%LOG%" 2>&1
git push origin integracion-aquago:main >> "%LOG%" 2>&1
echo SUBIDO >> "%LOG%"
echo === COMPILAR E INSTALAR === >> "%LOG%"
call "%~dp0INSTALAR_EN_TELEFONO.bat"
echo FIN >> "%LOG%"
