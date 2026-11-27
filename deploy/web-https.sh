#!/usr/bin/env bash
# 给网站域名（gangbishui.cn + www）配 HTTPS 并装好 Nginx（在服务器上运行，可重复运行）：
#   cd /srv/hiyori && sudo bash deploy/web-https.sh
#
# 前提：域名控制台 @ 和 www 两条 A 记录都指向这台服务器；网站文件已经传到 /srv/hiyori-web
#       （在电脑上运行 hiyori-web/deploy.sh 会传）。
set -euo pipefail
cd "$(dirname "$0")/.."
APP_DIR="$(pwd)"
DOMAIN="${1:-gangbishui.cn}"
WEB_DIR="${2:-/srv/hiyori-web}"
if [ "$(id -u)" != "0" ]; then echo "请用 sudo 运行：sudo bash deploy/web-https.sh"; exit 1; fi

echo "== 1/4 检查域名解析"
MY_IP="$(curl -s --max-time 5 http://metadata.tencentyun.com/latest/meta-data/public-ipv4 || true)"
for h in "$DOMAIN" "www.$DOMAIN"; do
  ip="$(getent ahostsv4 "$h" | awk 'NR==1{print $1}' || true)"
  [ -n "$ip" ] || { echo "❌ $h 解析不到，先在域名控制台加 A 记录"; exit 1; }
  if [ -n "$MY_IP" ] && [ "$ip" != "$MY_IP" ]; then echo "❌ $h 解析到 $ip，不是这台服务器 $MY_IP"; exit 1; fi
  echo "   $h → $ip"
done
[ -f "$WEB_DIR/index.html" ] || { echo "❌ $WEB_DIR/index.html 不存在，先在电脑上运行 hiyori-web/deploy.sh"; exit 1; }

echo "== 2/4 申请证书（$DOMAIN + www.$DOMAIN）"
CERTBOT=/opt/certbot/bin/certbot
[ -x "$CERTBOT" ] || { apt-get install -y -q certbot >/dev/null; CERTBOT="$(command -v certbot)"; }
mkdir -p /var/www/certbot
"$CERTBOT" certonly --non-interactive --agree-tos --register-unsafely-without-email \
  --webroot -w /var/www/certbot --cert-name "$DOMAIN" -d "$DOMAIN" -d "www.$DOMAIN" \
  --keep-until-expiring --deploy-hook "systemctl reload nginx"

echo "== 3/4 装 Nginx 网站配置"
sed -e "s|__APP_DIR__|$APP_DIR|g" -e "s|__WEB_DIR__|$WEB_DIR|g" -e "s|__DOMAIN__|$DOMAIN|g" deploy/nginx-web.conf \
  > /etc/nginx/sites-available/hiyori-web
ln -sf /etc/nginx/sites-available/hiyori-web /etc/nginx/sites-enabled/hiyori-web
nginx -t -q && systemctl reload nginx

echo "== 4/5 允许网站跨域调用接口（登录管理后台、保存商品会用到 POST / PUT）"
ORIGINS="https://$DOMAIN,https://www.$DOMAIN"
if [ -f .env ]; then
  cur="$(grep '^APP_CORS_ORIGINS=' .env | cut -d= -f2- || true)"
  if ! printf '%s' "$cur" | grep -q "https://$DOMAIN"; then
    new="${cur:+$cur,}$ORIGINS"
    if grep -q '^APP_CORS_ORIGINS=' .env; then sed -i "s|^APP_CORS_ORIGINS=.*|APP_CORS_ORIGINS=$new|" .env; else echo "APP_CORS_ORIGINS=$new" >> .env; fi
    docker compose up -d server >/dev/null
    echo "   APP_CORS_ORIGINS=$new（后端已重启，等它起来）"
    for i in $(seq 1 30); do curl -fs --max-time 5 http://127.0.0.1:8080/api/categories >/dev/null && break; sleep 3; done
  else
    echo "   已包含 https://$DOMAIN"
  fi
fi

echo "== 5/5 自检"
sleep 1
code_home="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "https://$DOMAIN/")"
code_deep="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "https://$DOMAIN/item/p112")"
code_api="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "https://$DOMAIN/api/categories")"
# 带上 Origin 发一个 POST：密码随便填，返回 400（密码不对）说明跨域放行了，403 说明被拦
code_cors="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 -X POST "https://$DOMAIN/api/auth/owner-pin" -H "Origin: https://$DOMAIN" -H 'Content-Type: application/json' -d '{"pin":""}')"
echo "   首页 $code_home / 详情页 $code_deep / 接口 $code_api / 跨域 $code_cors"
if [ "$code_home" = 200 ] && [ "$code_deep" = 200 ] && [ "$code_api" = 200 ] && [ "$code_cors" != 403 ]; then
  echo "✅ 网站已上线：https://$DOMAIN"
else
  echo "❌ 有地址打不开，看 sudo tail /var/log/nginx/error.log"; exit 1
fi
