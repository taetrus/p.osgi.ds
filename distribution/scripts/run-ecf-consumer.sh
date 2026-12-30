#!/bin/bash
# ECF Remote Services demo — CONSUMER process.
# Imports IRemoteGreet via the static EDEF file and invokes greet("ECF").
# Start run-ecf-host.sh FIRST, then this in another terminal.
# Interactive: type `ecf:greet <name>` at the g! prompt.

PRODUCT_UID="com.kk.pde.ds.ecf.consumer.product"
PRODUCT_LABEL="ECF CONSUMER"
MIN_JAVA=17
. "$(dirname "$0")/launch-product.sh"
