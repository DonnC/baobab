@echo off
rem Starts the Baobab server. Settings: config\baobab.properties and environment variables. Needs Java 25 or later.
rem Extra arguments go to the server, for example --server.port=8090.
setlocal
cd /d "%~dp0.."
if not exist .baobab mkdir .baobab
set "JAVA=java"
if defined JAVA_HOME set "JAVA=%JAVA_HOME%\bin\java"
"%JAVA%" -XX:MaxRAMPercentage=75 @runtime\launch.args --spring.config.additional-location=file:config/baobab.properties %*
