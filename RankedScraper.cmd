@echo off
rem Runs RankedScraper. Build it first with: mvn package
java -jar "%~dp0target\RankedScraper.jar" %*
