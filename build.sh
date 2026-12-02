#!/usr/bin/env bash
# SPMS PDA 薄壳一键构建（Windows Git Bash）
# 前置：_tools/ 下已有 jdk17-cn.zip / gradle-8.7-bin.zip / cmdline-tools.zip
set -eu

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TOOLS="$ROOT/_tools"
JDK="$TOOLS/jdk17"
GRADLE="$TOOLS/gradle-8.7"
SDK="$TOOLS/android-sdk"
PROXY_HOST="${PROXY_HOST:-sha1.sme.zscaler.net}"
PROXY_PORT="${PROXY_PORT:-443}"

log() { echo "[build] $*"; }

# 1) JDK
if [ ! -x "$JDK/bin/java.exe" ]; then
  log "unpack JDK"
  rm -rf "$TOOLS/_jdk_tmp" "$JDK"
  mkdir -p "$TOOLS/_jdk_tmp"
  unzip -q "$TOOLS/jdk17-cn.zip" -d "$TOOLS/_jdk_tmp"
  JDIR="$(find "$TOOLS/_jdk_tmp" -mindepth 1 -maxdepth 1 -type d | head -1)"
  [ -n "$JDIR" ] || { echo "JDK unpack failed"; exit 1; }
  mv "$JDIR" "$JDK"
fi
export JAVA_HOME="$JDK"
export PATH="$JDK/bin:$PATH"

# 2) Gradle（用 shell 脚本 gradle 判断，Windows 下 .bat 的 -x 检测会失败）
if [ ! -x "$GRADLE/bin/gradle" ]; then
  log "unpack Gradle"
  unzip -qo "$TOOLS/gradle-8.7-bin.zip" -d "$TOOLS"
fi

# 3) Android cmdline-tools
if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager.bat" ]; then
  log "unpack Android cmdline-tools"
  mkdir -p "$SDK/cmdline-tools"
  unzip -q "$TOOLS/cmdline-tools.zip" -d "$SDK/cmdline-tools"
  if [ -d "$SDK/cmdline-tools/cmdline-tools" ]; then
    mv "$SDK/cmdline-tools/cmdline-tools" "$SDK/cmdline-tools/latest"
  fi
fi
export ANDROID_HOME="$SDK"
export ANDROID_SDK_ROOT="$SDK"

# 4) SDK packages（sdkmanager 不读 Java 代理属性，必须显式传 --proxy_*）
if [ "${SKIP_SDK:-0}" != "1" ]; then
  log "accept licenses / install Android SDK packages (platform 34 / build-tools 34.0.0)"
  yes | "$SDK/cmdline-tools/latest/bin/sdkmanager.bat" --sdk_root="$SDK" \
    --proxy=http --proxy_host="$PROXY_HOST" --proxy_port="$PROXY_PORT" \
    --licenses > "$TOOLS/sdkmanager-licenses.log" 2>&1 || true
  yes | "$SDK/cmdline-tools/latest/bin/sdkmanager.bat" --sdk_root="$SDK" \
    --proxy=http --proxy_host="$PROXY_HOST" --proxy_port="$PROXY_PORT" \
    "platform-tools" "platforms;android-34" "build-tools;34.0.0" \
    > "$TOOLS/sdkmanager.log" 2>&1 || true
else
  log "SKIP_SDK=1: skip SDK install"
fi

# 5) Gradle build
# 代理证书是 Zscaler 动态签发的，JDK 自带 cacerts 不信任 → 直接改用 Windows 系统证书库
log "gradle assembleRelease (trustStore=Windows-ROOT)"
"$GRADLE/bin/gradle" -p "$ROOT" assembleRelease --no-daemon --refresh-dependencies \
  "-Djavax.net.ssl.trustStoreType=Windows-ROOT" \
  "-Dhttps.proxyHost=$PROXY_HOST" "-Dhttps.proxyPort=$PROXY_PORT" \
  "-Dhttp.proxyHost=$PROXY_HOST" "-Dhttp.proxyPort=$PROXY_PORT" \
  > "$ROOT/build_gradle.log" 2>&1

APK="$ROOT/app/build/outputs/apk/release/app-release.apk"
[ -f "$APK" ] || { echo "APK not found; see build_gradle.log"; exit 1; }
mkdir -p "$ROOT/dist"
cp "$APK" "$ROOT/dist/SPMS-PDA-v3.0.9-app1.apk"
log "done: $ROOT/dist/SPMS-PDA-v3.0.9-app1.apk"
