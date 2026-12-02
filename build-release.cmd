@echo off
rem Builds the release: one self-contained jar to send to anyone with Java 21 or newer.
rem Uses the Maven Wrapper, so Maven itself does not need to be installed.
setlocal
cd /d "%~dp0"
call mvnw.cmd -q clean package
if errorlevel 1 (
    echo.
    echo Build failed. Make sure a JDK is installed and JAVA_HOME points to it.
    pause
    exit /b 1
)
echo.
echo Release ready: %~dp0target\RankedScraper.jar
rem show the jar in Explorer, ready to send
explorer /select,"%~dp0target\RankedScraper.jar"
