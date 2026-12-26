#!/bin/bash
# Builds the app with tools from Ubuntu's own packages, so no Android SDK download is needed.
#   sudo apt install aapt dalvik-exchange apksigner zipalign android-sdk-platform-23 libxerial-sqlite-jdbc-java
#   ./build.sh test       run the tests
#   ./build.sh web DIR    put the screens and their libraries in DIR
#   ./build.sh apk        make out/JobPrep.apk (SIGNING_FILE and SIGNING_PASSWORD choose the signing key)
#   ./build.sh play       after apk and lock: play scenes with the phone's code on a pretend phone (dev/phone)
#   ./build.sh lock       make out/JobPrepLock.apk and out/JobPrep-strong-lock.zip with the files for the PC, signed with the same key
set -euo pipefail
cd "$(dirname "$0")"
OUT=out; mkdir -p $OUT
LIB=${KOTLIN_LIBS:-$(for d in /opt/gradle*/lib /usr/share/gradle*/lib; do [ -d $d ] && echo $d && break; done)}
ANDROID=/usr/lib/android-sdk/platforms/android-23/android.jar
STD=$(ls $LIB/kotlin-stdlib-2*.jar | head -1); JSON=$(ls $LIB/kotlinx-serialization-*-jvm-*.jar | tr '\n' ':')
COMPILER=$(ls $LIB/kotlin-*.jar $LIB/*coroutines*.jar $LIB/annotations*.jar $LIB/trove*.jar | tr '\n' ':')
SQLITE=/usr/share/java/sqlite-jdbc.jar:/usr/share/java/slf4j-api.jar:/usr/share/java/slf4j-nop.jar
quiet() { grep -vE '^Picked up|^$' || true; }
kotlin() { java -cp "$COMPILER" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect "$@" 2>&1 | quiet; return "${PIPESTATUS[0]}"; }

core() {  # only what Java 8 offers, so nothing is used that an older phone lacks
  rm -rf $OUT/core; kotlin -jvm-target 1.8 -Xjdk-release=8 -Xlambdas=class -Xsam-conversions=class -Xstring-concat=inline -classpath "$STD:$JSON" src/core/*.kt -d $OUT/core
}

web() {
  [ -d node_modules ] || npm ci --no-audit --no-fund
  local W=$1 N=node_modules
  rm -rf "$W"; mkdir -p "$W"/{ocr,pdf,fonts}; cp web/* "$W"/
  cp $N/tesseract.js/dist/{tesseract.min.js,worker.min.js} $N/tesseract.js-core/tesseract-core-simd-lstm.wasm.js "$W/ocr/"
  for l in ben eng; do cp $N/@tesseract.js-data/$l/4.0.0_best_int/$l.traineddata.gz "$W/ocr/$l.traineddata"; done
  cp $N/@embedpdf/pdfium/dist/index.browser.js "$W/pdf/pdfium.js"; cp $N/@embedpdf/pdfium/dist/pdfium.wasm "$W/pdf/"
  for w in 400 600; do for s in bengali:bn latin:la; do cp $N/@fontsource/hind-siliguri/files/hind-siliguri-${s%:*}-$w-normal.woff2 "$W/fonts/${s#*:}-$w.woff2"; done; done
}

sign() {  # NAME: turns out/raw.apk into out/NAME.apk
  zipalign -f -p 4 $OUT/raw.apk $OUT/aligned.apk
  if [ -z "${SIGNING_FILE:-}" ]; then
    SIGNING_FILE=$OUT/try.jks; SIGNING_PASSWORD=trying
    echo "TRY-OUT KEY: this file cannot update the real app. Set SIGNING_FILE and SIGNING_PASSWORD for that."
    [ -f $SIGNING_FILE ] || keytool -genkeypair -keystore $SIGNING_FILE -storepass trying -alias jobprep -keyalg RSA -keysize 2048 -validity 10000 -dname CN=JobPrep 2>/dev/null
  fi
  SIGNING_PASSWORD=$SIGNING_PASSWORD apksigner sign --ks "$SIGNING_FILE" --ks-pass env:SIGNING_PASSWORD --min-sdk-version 26 --out "$OUT/$1.apk" $OUT/aligned.apk 2>&1 | quiet
  apksigner verify --min-sdk-version 26 "$OUT/$1.apk" 2>&1 | quiet
  ls -la "$OUT/$1.apk" | awk '{printf "%s %.2f MB\n", $9, $5/1e6}'
}
number() { awk -F. '{print $1*10000+$2*100+$3}' "$1"; }

case "${1:-apk}" in
test)
  core; rm -rf $OUT/test $OUT/locktest; mkdir -p $OUT/locktest
  javac -nowarn -d $OUT/locktest lock/src/com/israk/jobprep/lock/Terms.java 2>&1 | quiet
  J=$(ls $LIB/junit-4*.jar $LIB/hamcrest*.jar | tr '\n' ':')
  kotlin -jvm-target 17 -classpath "$STD:$JSON:$J$OUT/core:$OUT/locktest:$SQLITE" dev/*.kt test/*.kt -d $OUT/test
  java -Dfile.encoding=UTF-8 -cp "$OUT/test:$OUT/core:$OUT/locktest:$STD:$JSON:$J$SQLITE" org.junit.runner.JUnitCore LogicTest FlowTest StudyTest GateTest com.israk.jobprep.lock.LockTest 2>&1 | quiet
  exit "${PIPESTATUS[0]}" ;;
web) web "${2:?folder}" ;;
apk)
  core; web $OUT/assets/web; cp data/bangla-words.txt $OUT/assets/words.txt
  rm -rf $OUT/{gen,stubs,app,libs,dex}; mkdir -p $OUT/{gen,stubs,libs,dex}
  aapt package -f -m -J $OUT/gen -M android/AndroidManifest.xml -S android/res -I $ANDROID
  javac -nowarn -source 8 -target 8 -cp $ANDROID -d $OUT/stubs $(find android/stubs -name '*.java') $OUT/gen/com/israk/jobprep/R.java 2>&1 | grep -v -E 'warning|Picked|^$' || true
  kotlin -jvm-target 1.8 -Xjdk-release=8 -Xlambdas=class -Xsam-conversions=class -Xstring-concat=inline -classpath "$ANDROID:$OUT/stubs:$STD:$JSON:$OUT/core" android/src/*.kt -d $OUT/app
  cp -r $OUT/stubs/com $OUT/app/   # the resource numbers; the stand-ins for newer Android classes stay out
  for j in $STD ${JSON//:/ }; do unzip -qo $j '*.class' -x 'META-INF/*' -d $OUT/libs; done
  java -cp "$(ls $LIB/asm-*.jar | tr '\n' ':')" dev/OldLambdas.java $OUT/libs $OUT/core $OUT/app 2>&1 | quiet; [ "${PIPESTATUS[0]}" = 0 ]
  find $OUT/libs -name module-info.class -delete
  dalvik-exchange --dex --min-sdk-version=26 --output=$OUT/dex/classes.dex $OUT/app $OUT/core $OUT/libs 2>&1 | quiet
  aapt package -f -M android/AndroidManifest.xml -S android/res -A $OUT/assets -I $ANDROID --version-name "$(cat VERSION)" --version-code "$(number VERSION)" --replace-version -0 arsc -F $OUT/raw.apk
  (cd $OUT/dex && aapt add ../raw.apk classes.dex > /dev/null)
  sign JobPrep ;;
lock)
  rm -rf $OUT/lock; mkdir -p $OUT/lock/{gen,stubs,app,dex}; L=$OUT/lock
  aapt package -f -m -J $L/gen -M lock/AndroidManifest.xml -S lock/res -I $ANDROID
  javac -nowarn -source 8 -target 8 -cp $ANDROID -d $L/stubs $(find lock/stubs -name '*.java') 2>&1 | grep -v -E 'warning|Picked|^$' || true
  javac -nowarn -source 8 -target 8 -cp $ANDROID:$L/stubs -d $L/app $(find lock/src -name '*.java') $L/gen/com/israk/jobprep/lock/R.java 2>&1 | grep -v -E 'warning|Picked|^$' || true
  dalvik-exchange --dex --min-sdk-version=26 --output=$L/dex/classes.dex $L/app 2>&1 | quiet
  aapt package -f -M lock/AndroidManifest.xml -S lock/res -I $ANDROID --version-name "$(cat lock/VERSION)" --version-code "$(number lock/VERSION)" --replace-version -0 arsc -F $OUT/raw.apk
  (cd $L/dex && aapt add ../../raw.apk classes.dex > /dev/null)
  sign JobPrepLock
  # The files for the PC: Windows wants its own line ends.
  Z=$L/pc/JobPrep-strong-lock; mkdir -p $Z/files; cp $OUT/JobPrepLock.apk $Z/files/
  for f in lock/pc/*; do case "$f" in *.ps1) to=$Z/files ;; *) to=$Z ;; esac; sed 's/\r*$/\r/' "$f" > "$to/$(basename "$f")"; done
  rm -f $OUT/JobPrep-strong-lock.zip; (cd $L/pc && zip -qr ../../JobPrep-strong-lock.zip JobPrep-strong-lock); ls $OUT/JobPrep-strong-lock.zip ;;
play)
  P=$OUT/phone; rm -rf $OUT/phone; mkdir -p $P/{tool,soft,fake,app,play,run,looks}; A=$(ls $LIB/asm-*.jar | tr '\n' ':')
  javac -cp "$A" -d $P/tool dev/phone/Soften.java 2>&1 | quiet
  java -cp "$P/tool:$A" Soften jar $ANDROID $P/soft 2>&1 | quiet
  javac -nowarn -cp "$P/soft:$SQLITE" -d $P/fake $(find dev/phone/android dev/phone/sim -name '*.java') 2>&1 | { grep -vE '^Picked|^Note|^$' || true; }
  java -cp "$P/tool:$A" Soften clock $OUT/core $OUT/app $OUT/lock/app $P/app 2>&1 | quiet; cp -r $OUT/core/META-INF $P/app/
  kotlin -jvm-target 17 -classpath "$P/app:$P/fake:$P/soft:$STD:$JSON" dev/phone/Play.kt -d $P/play
  java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Duser.timezone=Asia/Dhaka -Drun=$P/run -Dlooks=$P/looks -noverify -cp "$P/play:$P/fake:$P/app:$P/soft:$STD:$JSON:$SQLITE" PlayKt 2>&1 | grep -vE '^Picked|noverify'; exit "${PIPESTATUS[0]}" ;;
esac
