#!/usr/bin/env bash
# 备案通过后给域名配 HTTPS（在服务器上运行，可重复运行）：
#   cd /srv/hiyori && sudo bash deploy/domain-https.sh            # 默认 api.gangbishui.cn
#   cd /srv/hiyori && sudo bash deploy/domain-https.sh 其他域名
#
# 运行前：域名控制台已加 A 记录（api → 服务器公网 IP），并且已经生效。
# 做的事：签 Let's Encrypt 域名证书（90 天，自动续期）→ 装 Nginx 域名配置 →
#         .env 的图片地址改成 https://域名/files → 重启后端 → 自检。
# IP 的 HTTPS 配置不动，换域名期间旧版小程序照样能用。
set -euo pipefail
cd "$(dirname "$0")/.."
APP_DIR="$(pwd)"
DOMAIN="${1:-api.gangbishui.cn}"
if [ "$(id -u)" != "0" ]; then echo "请用 sudo 运行：sudo bash deploy/domain-https.sh"; exit 1; fi

echo "== 1/5 检查域名解析"
MY_IP="$(curl -s --max-time 5 http://metadata.tencentyun.com/latest/meta-data/public-ipv4 || true)"
DNS_IP="$(getent ahostsv4 "$DOMAIN" | awk 'NR==1{print $1}' || true)"
if [ -z "$DNS_IP" ]; then
  echo "❌ $DOMAIN 还解析不到。去域名控制台加 A 记录：主机记录 api，记录值 ${MY_IP:-服务器公网IP}，等几分钟再运行"; exit 1
fi
if [ -n "$MY_IP" ] && [ "$DNS_IP" != "$MY_IP" ]; then
  echo "❌ $DOMAIN 解析到 $DNS_IP，但这台服务器是 $MY_IP。改好 A 记录再运行"; exit 1
fi
echo "   $DOMAIN → $DNS_IP"

echo "== 2/5 申请证书"
CERTBOT=/opt/certbot/bin/certbot          # ip-https.sh 装的新版 certbot
if [ ! -x "$CERTBOT" ]; then
  apt-get install -y -q certbot >/dev/null
  CERTBOT="$(command -v certbot)"
fi
mkdir -p /var/www/certbot
# 这时 80 端口还是 nginx-ip.conf（default_server），里面已经有 acme-challenge 验证路径
"$CERTBOT" certonly --non-interactive --agree-tos --register-unsafely-without-email \
  --webroot -w /var/www/certbot --cert-name "$DOMAIN" -d "$DOMAIN" \
  --keep-until-expiring --deploy-hook "systemctl reload nginx"

echo "== 3/5 装 Nginx 域名配置"
sed -e "s|__APP_DIR__|$APP_DIR|g" -e "s|__DOMAIN__|$DOMAIN|g" deploy/nginx-domain.conf \
  > /etc/nginx/sites-available/hiyori-domain
ln -sf /etc/nginx/sites-available/hiyori-domain /etc/nginx/sites-enabled/hiyori-domain
nginx -t -q && systemctl reload nginx

echo "== 4/5 自动续期 + 后端图片地址"
if [ "$CERTBOT" = /opt/certbot/bin/certbot ]; then
  # ip-https.sh 已经建过这条定时任务的话，它会顺带续域名证书；没有就补上
  [ -f /etc/cron.d/hiyori-cert ] || echo "17 4,16 * * * root /opt/certbot/bin/certbot renew -q" > /etc/cron.d/hiyori-cert
fi
# 系统自带的 certbot 包自带 systemd 定时器，不用另外配
if [ -f .env ]; then
  if grep -q '^APP_PUBLIC_BASE_URL=' .env; then
    sed -i "s|^APP_PUBLIC_BASE_URL=.*|APP_PUBLIC_BASE_URL=https://$DOMAIN/files|" .env
  else
    echo "APP_PUBLIC_BASE_URL=https://$DOMAIN/files" >> .env
  fi
  docker compose up -d server >/dev/null
  echo "   .env 图片地址：https://$DOMAIN/files（后端已重启）"
else
  echo "   ⚠️ 没找到 .env，跳过（先跑 deploy/server-setup.sh）"
fi

echo "== 5/5 自检"
ok=""
for i in $(seq 1 15); do  # 后端重启要几十秒
  if curl -fs --max-time 10 "https://$DOMAIN/api/categories" >/dev/null; then ok=1; break; fi
  sleep 4
done
if [ -n "$ok" ]; then
  echo "✅ 域名 HTTPS 已生效：https://$DOMAIN/api/categories"
  echo "   接下来：小程序后台 → 开发管理 → 服务器域名，request / uploadFile / downloadFile 都填 https://$DOMAIN"
else
  echo "❌ https://$DOMAIN 访问失败：检查腾讯云「防火墙」是否放行 80 和 443，或看 docker compose logs server"; exit 1
fi
