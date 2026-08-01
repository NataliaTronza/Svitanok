# Svitanok — підготовка Android-проєкту
# Запуск:  powershell -ExecutionPolicy Bypass -File setup.ps1

$ErrorActionPreference = "Stop"
$pkg = "com.feenko.svitanok"
$javaDir = "android\app\src\main\java\" + ($pkg -replace '\.','\')
$resDir  = "android\app\src\main\res"

Write-Host "`n[1/5] Готую веб-частину..." -ForegroundColor Cyan
if (Test-Path web) { Remove-Item web -Recurse -Force }
New-Item -ItemType Directory -Path web | Out-Null
Copy-Item index.html, manifest.webmanifest, icon-192.png, icon-512.png, icon-maskable-512.png web\

Write-Host "[2/5] Ставлю залежності..." -ForegroundColor Cyan
if (-not (Test-Path node_modules)) { npm install }

Write-Host "[3/5] Створюю android-проєкт..." -ForegroundColor Cyan
if (-not (Test-Path android)) { npx cap add android }

Write-Host "[4/5] Підкладаю нативні файли..." -ForegroundColor Cyan
New-Item -ItemType Directory -Force -Path $javaDir, "$resDir\values", "$resDir\drawable", "$resDir\mipmap-anydpi-v26" | Out-Null

Copy-Item android-src\*.java                    $javaDir -Force
Copy-Item android-src\AndroidManifest.xml       android\app\src\main\ -Force
Copy-Item android-src\strings.xml               "$resDir\values\" -Force
Copy-Item android-src\ic_launcher.xml           "$resDir\mipmap-anydpi-v26\ic_launcher.xml" -Force
Copy-Item android-src\ic_launcher.xml           "$resDir\mipmap-anydpi-v26\ic_launcher_round.xml" -Force
Copy-Item android-src\ic_launcher_background.png,`
          android-src\ic_launcher_foreground.png,`
          android-src\ic_stat_alarm.png         "$resDir\drawable\" -Force

# adaptive-іконки вимагають Android 8+
$vars = "android\variables.gradle"
if (Test-Path $vars) {
  (Get-Content $vars) -replace 'minSdkVersion\s*=\s*\d+', 'minSdkVersion = 26' | Set-Content $vars
}

Write-Host "[5/5] Синхронізую..." -ForegroundColor Cyan
npx cap sync android

Write-Host "`nГотово. Далі:  npx cap open android" -ForegroundColor Green
Write-Host "В Android Studio:  Build -> Build APK(s)`n" -ForegroundColor Green
