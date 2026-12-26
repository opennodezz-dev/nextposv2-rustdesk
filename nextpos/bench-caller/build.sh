#!/usr/bin/env bash
# NextPOS bench only: builds the stand-in caller app. Usage: build.sh <out dir> <keystore> <alias>
# The keystore is a throwaway bench key kept outside the repo; its password is "benchonly".
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
out=$1; ks=$2; alias=$3
sdk=${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}
bt=$(ls -d "$sdk"/build-tools/* | sort -V | tail -1)
jar="$sdk/platforms/android-36/android.jar"
ext=""; [ -f "$bt/d8.bat" ] && ext=".bat"   # Windows
rm -rf "$out/classes" && mkdir -p "$out/classes" "$out/dex"
javac --release 11 -classpath "$jar" -d "$out/classes" "$here"/src/ca/nextpos/benchcaller/*.java
"$bt/d8$ext" --lib "$jar" --min-api 34 --output "$out/dex" $(find "$out/classes" -name '*.class')
"$bt/aapt2" link -I "$jar" --manifest "$here/AndroidManifest.xml" --min-sdk-version 34 --target-sdk-version 36 -o "$out/unsigned.apk"
python -c "import sys,zipfile; zipfile.ZipFile(sys.argv[1],'a').write(sys.argv[2],'classes.dex')" "$out/unsigned.apk" "$out/dex/classes.dex"
"$bt/zipalign" -f 4 "$out/unsigned.apk" "$out/aligned.apk"
"$bt/apksigner$ext" sign --ks "$ks" --ks-key-alias "$alias" --ks-pass pass:benchonly --key-pass pass:benchonly --out "$out/bench-caller.apk" "$out/aligned.apk"
"$bt/apksigner$ext" verify --print-certs "$out/bench-caller.apk" | grep -i "SHA-256"
