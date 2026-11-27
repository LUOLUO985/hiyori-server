#!/usr/bin/env bash
# 备案前给服务器 IP 配 HTTPS（在服务器上运行，可重复运行）：
#   cd /srv/hiyori && sudo bash deploy/ip-https.sh
#
# 为什么要：iPhone 上的微信只加载 https 图片，http://IP 的商品图在手机上不显示。
# 证书是 Let's Encrypt 的 IP 短期证书（约 6 天有效），每天自动检查续期，不用管。
# 备案拿到域名后，按 README 换成域名证书即可，这个可以留着也可以删。
set -euo pipefail
cd "$(dirname "$0")/.."
APP_DIR="$(pwd)"
if [ "$(id -u)" != "0" ]; then echo "请用 sudo 运行：sudo bash deploy/ip-https.sh"; exit 1; fi

IP="${1:-$(curl -s --max-time 5 http://metadata.tencentyun.com/latest/meta-data/public-ipv4)}"
[ -n "$IP" ] || { echo "拿不到公网 IP，请手动传入：sudo bash deploy/ip-https.sh 1.2.3.4"; exit 1; }

echo "== 1/4 安装 certbot（系统自带的版本太旧，不支持 IP 证书；走腾讯云 PyPI 镜像）"
if ! /opt/certbot/bin/certbot --help all 2>/dev/null | grep -q -- --ip-address; then
  apt-get install -y -q python3-venv >/dev/null
  python3 -m venv /opt/certbot
  /opt/certbot/bin/pip install -q -U -i https://mirrors.cloud.tencent.com/pypi/simple certbot
fi
/opt/certbot/bin/certbot --version

echo "== 2/4 申请证书（$IP）"
mkdir -p /var/www/certbot
sed "s|__APP_DIR__|$APP_DIR|g" deploy/nginx-ip.conf > /etc/nginx/sites-available/hiyori
nginx -t -q && systemctl reload nginx
/opt/certbot/bin/certbot certonly --non-interactive --agree-tos --register-unsafely-without-email \
  --webroot -w /var/www/certbot --cert-name ip --ip-address "$IP" \
  --preferred-profile shortlived --keep-until-expiring \
  --deploy-hook "systemctl reload nginx"
# 短期证书：剩 3 天时续期（默认的 30 天会导致每次检查都重签）
grep -q '^renew_before_expiry' /etc/letsencrypt/renewal/ip.conf \
  || sed -i '1i renew_before_expiry = 3 days' /etc/letsencrypt/renewal/ip.conf

echo "== 3/4 打开 443（HTTPS）"
sed "s|__APP_DIR__|$APP_DIR|g" deploy/nginx-ip-https.conf > /etc/nginx/sites-available/hiyori-https
ln -sf /etc/nginx/sites-available/hiyori-https /etc/nginx/sites-enabled/hiyori-https
nginx -t -q && systemctl reload nginx

echo "== 4/4 每天两次自动续期"
cat > /etc/cron.d/hiyori-cert <<CRON
17 4,16 * * * root /opt/certbot/bin/certbot renew -q
CRON

ok=""
for i in 1 2 3 4 5; do  # 刚 reload 完 Nginx 可能要等一两秒
  if curl -fs --max-time 10 "https://$IP/api/categories" >/dev/null; then ok=1; break; fi
  sleep 2
done
if [ -n "$ok" ]; then
  echo "✅ HTTPS 已生效：https://$IP/api/categories"
  echo "   小程序 utils/config.js 的 test 地址改成：https://$IP"
else
  echo "❌ https 访问失败：检查腾讯云控制台「防火墙」是否放行了 443 端口"; exit 1
fi
