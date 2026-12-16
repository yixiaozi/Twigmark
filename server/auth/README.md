# Twigmark Auth API

服务端用户库与注册 / 登录接口。密码使用 **PBKDF2-HMAC-SHA256**（默认 210000 次迭代 + 随机盐）存储；登录返回 `tm_…` 会话令牌（库中只存 SHA-256 摘要）。

## 接口

| 方法 | 路径 | 说明 |
|------|------|------|
| `POST` | `/api/auth/register` | `{username, email, password}` → `{ok, user}` |
| `POST` | `/api/auth/login` | `{username\|email, password}` → `{ok, token, expiresIn, user}` |
| `GET` | `/api/auth/me` | `Authorization: Bearer <token>` |
| `POST` | `/api/auth/logout` | `Authorization: Bearer <token>` |
| `GET` | `/api/files` | 列出当前用户工作树（物化 checkout） |
| `GET` | `/api/files/<rel>` | 按相对路径下载文件 |
| `PUT` | `/api/files/<rel>` | 上传/覆盖文件（兼容旧客户端） |
| `DELETE` | `/api/files/<rel>` | 删除远程文件 |
| `GET` | `/api/sync/head` | 当前 commit（自研增量同步 HEAD） |
| `GET` | `/api/sync/history` | 最近 commits |
| `GET` | `/api/sync/tree` | 分页 path→blob（`commit`/`limit`/`cursor`） |
| `POST` | `/api/sync/blobs/check` | `{hashes}` → `{missing}` |
| `PUT`/`GET` | `/api/sync/blob/<sha256>` | 上传/下载内容寻址 blob（按用户隔离） |
| `POST` | `/api/sync/commits` | 提交树（fast-forward）并物化 checkout |
| `GET` | `/health` | 健康检查 |

密码：**PBKDF2-HMAC-SHA256**（默认 210000 次迭代 + 随机盐）。会话令牌 `tm_…`，库中只存 SHA-256。  
同步主路径为自研 **blob + commit 树**（非 Git 传输）；checkout 物化到 `FILES_ROOT/<userId>/`。真 Git 仅可作为独立备份手段。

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
