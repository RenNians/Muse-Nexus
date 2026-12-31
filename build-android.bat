@echo off
setlocal
pushd "%~dp0"
python ".\scripts\build_android.py" %*
set "EXIT_CODE=%ERRORLEVEL%"
echo.
if not "%EXIT_CODE%"=="0" (
    echo [RingAgent] Build stopped with exit code %EXIT_CODE%.
) else (
    echo [RingAgent] Build finished!
)
popd
pause
exit /b %EXIT_CODE%
