#!/usr/bin/env bash
# SPMS PDA App 发布归档（可复用）
# 用法：bash 发布归档.sh
# 动作：
#   1. 从 dist/ 里的 APK 读取 versionName（如 3.0.9-app1）
#   2. 取主版本号（去掉 -appN 后缀）→ 3.0.9 → 定位 D:\project\release\备件仓库系统v3.0.9\
#   3. 复制 APK + 使用说明.md 到该文件夹（目标同名文件已存在且哈希一致则跳过）
#   4. sha256 校验复制前后内容完全一致（不改动文件内容）
#   5. 清理 release 根目录的散落 APK（仅当与版本文件夹内副本哈希一致时）
set -eu

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
RELEASE="/d/project/release"
AAPT=$(find "$ROOT/_tools/android-sdk/build-tools" -name aapt2.exe 2>/dev/null | head -1)

# 1) 找到唯一 APK
APK=$(find "$ROOT/dist" -maxdepth 1 -name '*.apk' | head -1)
[ -n "$APK" ] || { echo "dist/ 下没有 APK"; exit 1; }
BASENAME=$(basename "$APK")

# 2) 读 versionName → 主版本号 → 目标文件夹
VER=$("$AAPT" dump badging "$APK" 2>/dev/null | grep -o "versionName='[^']*'" | head -1 | sed "s/versionName='//;s/'//")
[ -n "$VER" ] || { echo "无法从 APK 读取 versionName"; exit 1; }
MAIN_VER=$(echo "$VER" | sed 's/-app[0-9]*$//')
TGT="$RELEASE/备件仓库系统v$MAIN_VER"
echo "[归档] APK 版本=$VER  主版本=$MAIN_VER  目标=$TGT"
[ -d "$TGT" ] || { echo "目标文件夹不存在：$TGT（请先确认版本对应关系）"; exit 1; }

# 3) 复制（哈希一致则跳过，避免无谓写盘）
copy_checked() {
  src="$1"; dst="$2"
  if [ -f "$dst" ] && [ "$(sha256sum "$src" | cut -d' ' -f1)" = "$(sha256sum "$dst" | cut -d' ' -f1)" ]; then
    echo "[归档] 跳过（已存在且一致）：$(basename "$dst")"
  else
    cp -f "$src" "$dst"
    echo "[归档] 已复制：$(basename "$dst")"
  fi
}
copy_checked "$APK" "$TGT/$BASENAME"
copy_checked "$ROOT/使用说明.md" "$TGT/SPMS-PDA-使用说明.md"

# 4) 校验
H1=$(sha256sum "$APK" | cut -d' ' -f1)
H2=$(sha256sum "$TGT/$BASENAME" | cut -d' ' -f1)
[ "$H1" = "$H2" ] || { echo "[归档] ERROR：APK 哈希不一致"; exit 1; }
echo "[归档] 校验通过 sha256=$H1"

# 5) 清理 release 根目录散落 APK
STRAY="$RELEASE/$BASENAME"
if [ -f "$STRAY" ]; then
  if [ "$(sha256sum "$STRAY" | cut -d' ' -f1)" = "$H2" ]; then
    rm -f "$STRAY" && echo "[归档] 已清理根目录散落副本"
  else
    echo "[归档] 根目录同名文件哈希不一致，未删除（请人工确认）"
  fi
fi

echo "[归档] 完成：$TGT/$BASENAME"
