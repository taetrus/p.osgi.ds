@echo off
setlocal disabledelayedexpansion

rem ECF Remote Services demo - HOST process.
rem Exports IRemoteGreet via ECF Generic provider on ecftcp://localhost:3288/server.
rem Start this FIRST, then run-ecf-consumer.bat in another terminal.

set "PRODUCT_UID=com.kk.pde.ds.ecf.host.product"
set "PRODUCT_LABEL=ECF HOST"
set "MIN_JAVA=17"

rem A variable and a call with no path keep each "^" in the arguments and in the path of this script.
set RUN_ARGS=%*
cd /d "%~dp0"
call .\launch-product.bat
