@echo off
rem The Java baobab command, run from a Baobab clone. Builds itself the first time.
setlocal
set "CLI=%~dp0.."
set "JAVA=java"
if defined JAVA_HOME set "JAVA=%JAVA_HOME%\bin\java"
if not exist "%CLI%\target\baobab-cli.jar" (
  echo Building the baobab command... 1>&2
  pushd "%CLI%\.." && call mvnw.cmd -q -B -Dmaven.test.skip=true install -pl baobab-cli -am && popd
)
"%JAVA%" -jar "%CLI%\target\baobab-cli.jar" %*
