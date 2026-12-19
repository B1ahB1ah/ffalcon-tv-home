#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
export PATH="$JAVA_HOME/bin:$PATH"
javac -version 2>&1 | grep '^javac 17\.'
BT="$PWD/.tools/android-14"
API="$PWD/.tools/android-9/android.jar"
[[ ${1:-leanback} == leanback ]] || { echo "usage: ./build.sh [leanback]" >&2; exit 2; }
APK=ffalcon-leanback-probe.apk
mkdir -p .tools
fetch_sdk() (
  cd .tools
  archive=$1
  checksum=$2
  shift 2
  curl -fsSL --retry 2 "https://dl.google.com/android/repository/$archive" -o "$archive"
  echo "$checksum  $archive" | shasum -a 256 -c -
  unzip -qo "$archive" "$@"
  rm "$archive"
)
if [[ ! -f "$API" ]]; then
  fetch_sdk platform-28_r06.zip 8452dbbf9668a428abb243c4f02a943b7aa83af3cca627629a15c4c09f28e7bd android-9/{android.jar,source.properties}
fi
if [[ ! -x "$BT/aapt2" ]]; then
  fetch_sdk build-tools_r34-macosx.zip 76bf668fe037b1a69197e298ddae5633d4d7f0f41af7ed17e537c80c1ed8a6f3 android-14/{core-lambda-stubs.jar,aapt2,d8,apksigner,zipalign,source.properties,NOTICE.txt,lib/d8.jar,lib/apksigner.jar,lib64/libc++.dylib,lib64/libc++.1.dylib,lib64/libc++abi.1.dylib}
fi
work=$(mktemp -d "$PWD/.tools/build.XXXXXX")
trap 'rm -rf "$work"' EXIT
mkdir "$work/classes"
(cd ../web-ui && npm run build)
mkdir -p "$work/assets/wallpapers"
for asset in index.html style.css app.js wallpapers/{1..6}.jpg; do
  if [[ -f "../web-ui/dist/$asset" ]]; then cp "../web-ui/dist/$asset" "$work/assets/$asset"; fi
done
manifest=AndroidManifest.xml
if [[ ${PROVISION_ONLY:-0} == 1 ]]; then
  APK=.build/provision-only.apk
  mkdir -p .build
  manifest="$work/AndroidManifest.xml"
  sed 's/<application /<application android:debuggable="true" /; s/versionCode="11"/versionCode="10"/' AndroidManifest.xml > "$manifest"
fi
if grep -Fq 'category.HOME' "$manifest"; then exit 1; fi
"$BT/aapt2" compile --dir res -o "$work/res.zip"
KOT="$PWD/.tools/kotlin/target/dependency"
[[ -f "$KOT/kotlin-compiler-embeddable-1.9.25.jar" ]] || mvn -q -f tools/kotlin-pom.xml dependency:copy-dependencies -DoutputDirectory="$KOT"
STD="$KOT/kotlin-stdlib-1.9.25.jar"
java -cp "$KOT/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-reflect -no-stdlib -jvm-target 1.8 -classpath "$API:$STD" -d "$work/classes" src/*.kt src/*.java
javac -cp "$work/classes:$STD" -encoding UTF-8 -source 8 -target 8 -bootclasspath "$BT/core-lambda-stubs.jar:$API" -d "$work/classes" src/*.java
"$BT/d8" --lib "$API" --min-api 28 --output "$work" "$STD" "$work"/classes/dev/ffalcon/home/probe/*.class
"$BT/aapt2" link -I "$API" --manifest "$manifest" -A "$work/assets" "$work/res.zip" -o "$work/raw.apk"
(cd "$work" && zip -q -0 raw.apk classes.dex)
"$BT/zipalign" -f 4 "$work/raw.apk" "$work/aligned.apk"
umask 077
mkdir -p .signing
if [[ ! -f .signing/debug.p12 ]]; then
  openssl rand -hex 24 > .signing/pass
  keytool -genkeypair -keystore .signing/debug.p12 -storetype PKCS12 -storepass:file .signing/pass \
    -alias local -keyalg RSA -keysize 2048 -validity 3650 -dname 'CN=Local FFalcon Probe'
fi
"$BT/apksigner" sign --ks .signing/debug.p12 --ks-pass file:.signing/pass --v4-signing-enabled false --out "$work/signed.apk" "$work/aligned.apk"
"$BT/apksigner" verify --verbose --print-certs "$work/signed.apk"
"$BT/zipalign" -c 4 "$work/signed.apk"
mv "$work/signed.apk" "$APK"
"$BT/aapt2" dump badging "$APK"
shasum -a 256 "$APK"
