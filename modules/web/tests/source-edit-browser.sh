#!/usr/bin/env bash
set -e
"/c/Program Files (x86)/Microsoft/Edge/Application/msedge.exe" --headless=new --disable-gpu --no-first-run --user-data-dir=C:/Temp/legado-source-edit-fixture-20261201 --virtual-time-budget=15000 --dump-dom 'http://127.0.0.1:5175/tests/source-edit.html?bookSource=1' > /c/Temp/legado-source-edit-dom.html 2> /c/Temp/legado-source-edit-edge.log
node -e 'const fs=require("fs"); const result=fs.readFileSync("C:/Temp/legado-source-edit-dom.html","utf8").match(/<pre id="result">([\s\S]*?)<\/pre>/)?.[1]; console.log(result); if (!result?.includes("ALL PASS")) process.exitCode=1'
