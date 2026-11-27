#!/usr/bin/env bash
# 在你自己的电脑上运行：把源码 + 商品图同步到服务器，服务器上编译并重启后端。
#
#   ./deploy/upload.sh ubuntu@服务器IP
#
# 第一次运行后，按提示登录服务器执行一次 server-setup.sh；以后每次改完代码 / 补了图片，再跑这一条就行。
# rsync 只传有变化的文件，所以第二次起很快；中途断了重跑这一条会接着传（--partial）。
# 芬兰 → 上海直连每秒只有约 20KB，第一次传约 110MB 商品图要一个多小时，耐心等它跑完。
set -euo pipefail

TARGET="${1:?用法：./deploy/upload.sh ubuntu@服务器IP}"
REMOTE_DIR="${2:-/srv/hiyori}"
HERE="$(cd "$(dirname "$0")/.." && pwd)"
cd "$HERE"

echo "== 1/2 同步到 $TARGET:$REMOTE_DIR"
ssh "$TARGET" "command -v rsync >/dev/null || sudo apt-get install -y -q rsync; sudo mkdir -p '$REMOTE_DIR' && sudo chown \$(whoami): '$REMOTE_DIR'"
# macOS 自带的是 openrsync，不认 --info=progress2，这里只用通用参数
# uploads/202611/ 这类按月份的目录是店主在小程序里上传的照片，只在服务器上有：
# 排除掉，--delete 才不会把它们删了（电脑上只管 uploads/products/ 这批导入的商品图）
rsync -az --partial --delete \
  --exclude target/ --exclude dist/ --exclude logs/ --exclude .env --exclude backups/ \
  --exclude .DS_Store --exclude catalog/review/ \
  --exclude 'uploads/[0-9]*/' \
  "$HERE/" "$TARGET:$REMOTE_DIR/"

echo "== 2/2 在服务器上编译并重启后端（第一次要下载依赖，约 2-5 分钟）"
if ssh "$TARGET" "test -f '$REMOTE_DIR/.env'"; then
  ssh "$TARGET" "cd '$REMOTE_DIR' && docker compose up -d --build server && docker image prune -f >/dev/null"
  echo "✅ 已更新。几十秒后生效。"
else
  echo
  echo "第一次部署，还要初始化服务器（只需一次）："
  echo "  ssh $TARGET"
  echo "  cd $REMOTE_DIR && sudo bash deploy/server-setup.sh"
fi
