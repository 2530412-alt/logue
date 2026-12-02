@echo off
rem FASE 2: tablas reales en Postgres (usuarios, calles, solicitudes, pagos) con migracion automatica.
rem Prueba el backend con un Postgres real y, si todo pasa, sube a integracion-aquago y main.
rem Resultado en resultado_fase2.txt
cd /d "%~dp0"
set "LOG=%~dp0resultado_fase2.txt"
if exist "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
echo === 0. RAMA === > "%LOG%"
git checkout integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_CHECKOUT >> "%LOG%" & goto fin)
git branch --show-current >> "%LOG%" 2>&1
git status --short -- backend >> "%LOG%" 2>&1
echo === 1. PRUEBAS DEL BACKEND (incluye migracion con Postgres real) === >> "%LOG%"
cd /d "%~dp0backend"
call gradlew.bat test --console=plain > "%~dp0resultado_backend.txt" 2>&1
if errorlevel 1 (echo ERROR_PRUEBAS_BACKEND ver resultado_backend.txt >> "%LOG%" & goto fin)
echo PRUEBAS_OK >> "%LOG%"
echo === 2. GIT === >> "%LOG%"
cd /d "%~dp0"
git add backend/src/main/kotlin/TablasDb.kt backend/src/main/kotlin/BaseDatos.kt backend/src/main/kotlin/Models.kt backend/src/main/kotlin/PagosPrediales.kt backend/src/main/kotlin/Routing.kt backend/src/main/kotlin/Solicitudes.kt backend/src/main/kotlin/Users.kt backend/src/main/kotlin/main.kt backend/src/test/kotlin/TablasDbTest.kt PUBLICAR_FASE2.bat >> "%LOG%" 2>&1
git commit -m "Fase 2: tablas reales en Postgres (usuarios, calles, solicitudes, pagos) con migracion automatica y respaldo previo" >> "%LOG%" 2>&1
git push origin integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_RAMA >> "%LOG%" & goto fin)
git push origin integracion-aquago:main >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_MAIN >> "%LOG%" & goto fin)
echo PUBLICADO_OK >> "%LOG%"
git log --oneline -1 >> "%LOG%" 2>&1
:fin
echo FIN >> "%LOG%"
