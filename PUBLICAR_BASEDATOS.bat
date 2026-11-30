@echo off
rem Guarda los datos en Postgres: prueba el backend y, si todo pasa, lo sube a GitHub (rama y main).
rem Resultado en resultado_basedatos.txt
cd /d "%~dp0"
set "LOG=%~dp0resultado_basedatos.txt"
if exist "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
echo === 1. PRUEBAS DEL BACKEND (incluye Postgres real) === > "%LOG%"
cd /d "%~dp0backend"
call gradlew.bat test --console=plain > "%~dp0resultado_backend.txt" 2>&1
if errorlevel 1 (echo ERROR_PRUEBAS_BACKEND ver resultado_backend.txt >> "%LOG%" & goto fin)
echo PRUEBAS_OK >> "%LOG%"
echo === 2. GIT === >> "%LOG%"
cd /d "%~dp0"
git checkout integracion-aquago >> "%LOG%" 2>&1
git add backend/build.gradle.kts backend/src/main/kotlin/BaseDatos.kt backend/src/test/kotlin/BaseDatosTest.kt backend/src/main/kotlin/Users.kt backend/src/main/kotlin/Solicitudes.kt backend/src/main/kotlin/Operacion.kt backend/src/main/kotlin/PagosPrediales.kt backend/src/main/kotlin/main.kt backend/src/main/kotlin/Models.kt backend/src/main/kotlin/Routing.kt PUBLICAR_BASEDATOS.bat >> "%LOG%" 2>&1
git commit -m "Backend: guardar cuentas, solicitudes y pagos en Postgres (DATABASE_URL) para que no se borren al reiniciar" >> "%LOG%" 2>&1
git push origin integracion-aquago >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_RAMA >> "%LOG%" & goto fin)
git push origin integracion-aquago:main >> "%LOG%" 2>&1
if errorlevel 1 (echo ERROR_PUSH_MAIN >> "%LOG%" & goto fin)
echo PUBLICADO_OK >> "%LOG%"
git log --oneline -2 >> "%LOG%" 2>&1
:fin
echo FIN >> "%LOG%"
