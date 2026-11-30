@echo off
setlocal
cd /d "%~dp0"

if not exist build mkdir build
javac -encoding UTF-8 -source 1.8 -target 1.8 -d build ClipboardAero.java > build\compile-error.txt 2>&1
if errorlevel 1 (
    echo.
    echo ClipAero could not be compiled.
    echo Full details are in build\compile-error.txt
    echo If the file says javac was not found, install a Java 8 JDK.
    pause
    exit /b 1
)

del build\compile-error.txt 2>nul
java -cp build ClipboardAero
