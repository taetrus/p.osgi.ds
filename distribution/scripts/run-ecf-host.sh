#!/bin/bash
# ECF Remote Services demo — HOST process.
# Exports IRemoteGreet via ECF Generic provider on ecftcp://localhost:3288/server.
# Start this FIRST, then run-ecf-consumer.sh in another terminal.

PRODUCT_UID="com.kk.pde.ds.ecf.host.product"
PRODUCT_LABEL="ECF HOST"
MIN_JAVA=17
. "$(dirname "$0")/launch-product.sh"
