@echo off
setlocal disabledelayedexpansion

rem ECF Remote Services demo - CONSUMER process.
rem Imports IRemoteGreet via the static EDEF file and invokes greet("ECF").
rem Start run-ecf-host.bat FIRST, then this in another terminal.
rem Interactive: type `ecf:greet <name>` at the g! prompt.

set "PRODUCT_UID=com.kk.pde.ds.ecf.consumer.product"
set "PRODUCT_LABEL=ECF CONSUMER"
set "MIN_JAVA=17"

rem A variable and a call with no path keep each "^" in the arguments and in the path of this script.
set RUN_ARGS=%*
cd /d "%~dp0"
call .\launch-product.bat
