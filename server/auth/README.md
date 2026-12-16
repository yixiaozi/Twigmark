# Twigmark Auth API

服务端用户库与注册 / 登录接口。密码使用 **PBKDF2-HMAC-SHA256**（默认 210000 次迭代 + 随机盐）存储；登录返回 `tm_…` 会话令牌（库中只存 SHA-256 摘要）。

## 接口

| 方法 | 路径 | 说明 |
|------|------|------|
| `POST` | `/api/auth/register` | `{username, email, password}` → `{ok, user}` |
| `POST` | `/api/auth/login` | `{username\|email, password}` → `{ok, token, expiresIn, user}` |
| `GET` | `/api/auth/me` | `Authorization: Bearer <token>` |
| `POST` | `/api/auth/logout` | `Authorization: Bearer <token>` |
| `GET` | `/api/files` | 列出当前用户的 `.mm` |
| `GET` | `/api/files/<name>` | 下载导图（服务端为最终权威） |
| `PUT` | `/api/files/<name>` | 上传/覆盖导图（原始字节） |
| `DELETE` | `/api/files/<name>` | 删除远程导图 |
| `GET` | `/health` | 健康检查 |

密码：**PBKDF2-HMAC-SHA256**（默认 210000 次迭代 + 随机盐）。会话令牌 `tm_…`，库中只存 SHA-256。导图正文落在 `FILES_ROOT/<userId>/*.mm`（真实文件，不进 SQLite）。

## 本地运行

```bash
cd server/auth
TWIGMARK_AUTH_DB=./data/users.db python3 app.py
# http://127.0.0.1:7730
```

无第三方依赖（Python 3.10+ 标准库）。

## VPS 部署

```bash
./server/auth/deploy-to-vps.sh root@HOST
./website/deploy-to-vps.sh root@HOST   # 同步静态站 + 更新 Nginx（含 /api 反代）
```

数据默认写在 `/data/twigmark/auth/users.db`。
