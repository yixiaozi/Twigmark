# Twigmark 官网（twigmark.com）

静态多页落地站，部署到 VPS `/var/www/twigmark`。

| 路径 | 说明 |
|------|------|
| `/` | 首页 |
| `/features.html` | 功能一览 |
| `/about.html` | 介绍与上手 |
| `/changelog.html` | 更新历史 |
| `/register.html` | 账号注册 |

注册表单提交到同域 `/api/auth/register`（Nginx 反代到本机 `127.0.0.1:7730` 的 auth 服务，见 `server/auth/`）。

## 本地预览

```bash
# 终端 1：认证 + 文件同步 API
TWIGMARK_AUTH_CORS=http://127.0.0.1:8765,http://localhost:8765 python3 server/auth/app.py

# 终端 2：静态站
cd website && python3 -m http.server 8765
# 打开 http://127.0.0.1:8765/register.html
# 本地联调可在页面控制台设：window.TWIGMARK_API_BASE='http://127.0.0.1:7730'
```

## 部署

```bash
./server/auth/deploy-to-vps.sh root@HOST
./website/deploy-to-vps.sh root@HOST
```

需本机可 SSH 到目标机；首次会配置 Nginx 并用 Certbot 申请证书（域名需已解析到该机）。Nginx 会把 `/api/` 反代到 auth 服务。
