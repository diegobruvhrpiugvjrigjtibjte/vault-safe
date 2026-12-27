@echo off
rem Builds hello.node (needs the C++ Build Tools of Visual Studio).  native\hello\build.cmd [x64|arm64]
setlocal
set ARCH=%1
if "%ARCH%"=="" set ARCH=x64
set VC=x64
if "%ARCH%"=="arm64" set VC=x64_arm64
for /f "usebackq delims=" %%i in (`"%ProgramFiles(x86)%\Microsoft Visual Studio\Installer\vswhere.exe" -latest -products * -property installationPath`) do set VS=%%i
call "%VS%\VC\Auxiliary\Build\vcvarsall.bat" %VC% >nul || exit /b 1
cd /d "%~dp0"
if not exist "..\out\win-%ARCH%" mkdir "..\out\win-%ARCH%"
if not exist "obj\%ARCH%" mkdir "obj\%ARCH%"
rc /nologo /fo "obj\%ARCH%\hello.res" hello.rc || exit /b 1
cl /nologo /std:c++20 /EHsc /O2 /MT /W3 /guard:cf /sdl /DNDEBUG /Fo"obj\%ARCH%\\" hello.cc /LD /link /guard:cf /DYNAMICBASE /NXCOMPAT "obj\%ARCH%\hello.res" windowsapp.lib user32.lib /OUT:"..\out\win-%ARCH%\hello.node" /IMPLIB:"obj\%ARCH%\hello.lib" || exit /b 1
