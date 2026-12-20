@echo off
setlocal
pushd "%~dp0.." || exit /b 1
where py.exe >nul 2>&1 && py -3 -c "import sys; sys.exit(sys.version_info[:2] < (3, 9))" >nul 2>&1 && goto py
where python.exe >nul 2>&1 && python -c "import sys; sys.exit(sys.version_info[:2] < (3, 9))" >nul 2>&1 && goto python
echo Python 3.9 or later is required on PATH. 1>&2
set "result=1"
goto done

:py
py -3 "%~dp0release-local.py" %*
set "result=%errorlevel%"
goto done

:python
python "%~dp0release-local.py" %*
set "result=%errorlevel%"

:done
popd
exit /b %result%
