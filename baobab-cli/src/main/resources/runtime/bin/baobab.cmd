@echo off
rem The baobab command of a Baobab runtime download. Put this folder on PATH. Needs Java 25 or later.
setlocal
set "JAVA=java"
if defined JAVA_HOME set "JAVA=%JAVA_HOME%\bin\java"
"%JAVA%" -XX:+UseSerialGC -jar "%~dp0..\cli\baobab-cli.jar" %*
