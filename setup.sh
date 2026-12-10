#!/usr/bin/env bash
# Svitanok — підготовка Android-проєкту.  Запуск:  bash setup.sh
set -e
PKG_DIR="android/app/src/main/java/com/feenko/svitanok"
RES="android/app/src/main/res"

echo -e "\n[1/5] Готую веб-частину..."
rm -rf web && mkdir web
cp index.html manifest.webmanifest icon-192.png icon-512.png icon-maskable-512.png web/
cp -r fonts web/
cp mascot*.png web/ 2>/dev/null || true

echo "[2/5] Ставлю залежності..."
[ -d node_modules ] || npm install

echo "[3/5] Створюю android-проєкт..."
[ -d android ] || npx cap add android

echo "[4/5] Підкладаю нативні файли..."
mkdir -p "$PKG_DIR" "$RES/values" "$RES/drawable" "$RES/mipmap-anydpi-v26"
cp android-src/*.java "$PKG_DIR/"
cp android-src/AndroidManifest.xml android/app/src/main/
cp android-src/strings.xml "$RES/values/"
cp android-src/ic_launcher.xml "$RES/mipmap-anydpi-v26/ic_launcher.xml"
cp android-src/ic_launcher.xml "$RES/mipmap-anydpi-v26/ic_launcher_round.xml"
cp android-src/ic_launcher_background.png android-src/ic_launcher_foreground.png \
   android-src/ic_stat_alarm.png "$RES/drawable/"

# adaptive-іконки вимагають Android 8+
[ -f android/variables.gradle ] && \
  sed -i.bak -E 's/minSdkVersion *= *[0-9]+/minSdkVersion = 26/' android/variables.gradle && \
  rm -f android/variables.gradle.bak

echo "[5/5] Синхронізую..."
npx cap sync android

echo -e "\nГотово. Далі:  npx cap open android"
echo -e "В Android Studio:  Build -> Build APK(s)\n"
