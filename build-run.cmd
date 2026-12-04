@echo off
set "JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-26.0.2.101-hotspot"
set "GRADLE_OPTS=--enable-native-access=ALL-UNNAMED"
cd /d "%~dp0"
call gradlew.bat reobfJar --console=plain -q
