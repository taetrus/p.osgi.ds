@echo off
setlocal disabledelayedexpansion

rem Isolation spike - DETAIL app (App-2). Consumes the master's ICatalogService
rem via the static EDEF. Start run-spike-master.bat FIRST, then this.
rem Multi-frame grid: the detail reads N from the master's published layout and
rem tiles that many windows automatically. Set SPIKE_FRAMES on the master only.

set "PRODUCT_UID=com.kk.pde.ds.spike.detail.product"
set "PRODUCT_LABEL=spike DETAIL (App-2)"
set "MIN_JAVA=17"

rem A variable and a call with no path keep each "^" in the arguments and in the path of this script.
set RUN_ARGS=%*
cd /d "%~dp0"
call .\launch-product.bat
