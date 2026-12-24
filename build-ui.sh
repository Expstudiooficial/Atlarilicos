#!/bin/bash
# Builds the engine for the screens. Usage: ./build-ui.sh
set -euo pipefail
cd "$(dirname "$0")"
RUSTFLAGS="-C link-arg=-zstack-size=4194304" cargo build -q --release -p maker-engine --target wasm32-unknown-unknown
cp target/wasm32-unknown-unknown/release/maker_engine.wasm ui/engine.wasm
ls -l ui/engine.wasm | awk '{print "engine.wasm", int($5/1024), "KB"}'
