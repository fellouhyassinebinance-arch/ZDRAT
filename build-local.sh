#!/bin/bash
# Local build: javac + aapt2 + d8 + apksigner, no Gradle.
set -e
JAVA_HOME=${JAVA_HOME:-/opt/deepbot-toolchain/jdk-17.0.21+9}
ANDROID_HOME=${ANDROID_HOME:-/usr/lib/android-sdk}
BT=$ANDROID_HOME/build-tools/35.0.0
AJAR=$ANDROID_HOME/platforms/android-35/android.jar
ROOT=$(cd "$(dirname "$0")" && pwd)
LIBS=${LIBS:-/tmp/zaka-work/libs}
VER=${1:-1.68}
CODE=${2:-77}
OUT=${3:-$ROOT/out/ZDRAT-$VER.apk}

B=/tmp/build-zdrat
rm -rf $B
mkdir -p $B/gen $B/classes $B/dex $B/stage

export PATH=$JAVA_HOME/bin:$PATH

echo "== aapt2 compile =="
$BT/aapt2 compile --dir $ROOT/app/src/main/res -o $B/res.zip

echo "== aapt2 link =="
sed 's|<manifest xmlns:android="http://schemas.android.com/apk/res/android">|<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.ziad.apkmerge">|' \
  $ROOT/app/src/main/AndroidManifest.xml > $B/AndroidManifest.xml
grep -q 'package="com.ziad.apkmerge"' $B/AndroidManifest.xml
$BT/aapt2 link -o $B/base.apk \
  -I $AJAR \
  --manifest $B/AndroidManifest.xml \
  -R $B/res.zip \
  --java $B/gen \
  --min-sdk-version 26 --target-sdk-version 35 \
  --version-code $CODE --version-name "$VER" \
  --auto-add-overlay

echo "== javac =="
find $ROOT/app/src/main/java $ROOT/core/src $B/gen -name '*.java' > $B/sources.txt
$JAVA_HOME/bin/javac -encoding UTF-8 -nowarn -Xlint:none \
  --release 17 \
  -cp $AJAR:$LIBS/apksig-9.5.3.jar:$LIBS/kotlin-stdlib-2.2.10.jar \
  -d $B/classes @$B/sources.txt

echo "== d8 =="
find $B/classes -name '*.class' > $B/classes.txt
$JAVA_HOME/bin/java -Xmx1200m -cp $BT/lib/d8.jar com.android.tools.r8.D8 \
  --release --min-api 26 --lib $AJAR --output $B/dex \
  @$B/classes.txt $LIBS/apksig-9.5.3.jar $LIBS/kotlin-stdlib-2.2.10.jar

echo "== package =="
cd $B/stage
cp $B/base.apk app.apk
cp $B/dex/classes.dex .
zip -q -X app.apk classes.dex
cp -r $ROOT/app/src/main/assets assets
zip -q -r -X app.apk assets
cd $ROOT

echo "== align =="
$BT/zipalign -f -p 4 $B/stage/app.apk $B/aligned.apk

echo "== sign =="
mkdir -p "$(dirname "$OUT")"
$BT/apksigner sign \
  --ks $ROOT/keystore/zdrat.jks \
  --ks-pass pass:phonebackup2026 \
  --ks-key-alias phonebackup \
  --key-pass pass:phonebackup2026 \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --min-sdk-version 26 \
  --out "$OUT" $B/aligned.apk

echo "== verify =="
$BT/apksigner verify --print-certs "$OUT" | head -8
$BT/aapt2 dump badging "$OUT" | grep -E "^package|application-label:|launchable-activity|sdkVersion|targetSdk"
ls -l "$OUT"
sha256sum "$OUT"
