# 登录、注册和权限 API

本文路径为后端路径。浏览器通过前端同源代理访问时统一加 `/api` 前缀。
请求/响应使用 JSON，时间为 ISO 8601，ID 为正整数。

## Cookie 和 CSRF

所有写请求（POST、PUT、PATCH，包括登录、注册和退出）必须携带会话 Cookie 以及 CSRF 请求头。
先请求 `GET /auth/csrf`：

```json
{"headerName":"X-CSRF-TOKEN","token":"令牌内容"}
```

用返回的 `headerName` 和 `token` 设置请求头，同时保留 `WALLACE_SESSION` Cookie。
登录和退出会轮换/清除令牌，下一次写请求前重新获取。前端 Axios 客户端已自动处理。

## 用户响应

```json
{
  "id": 1,
  "username": "member@example.com",
  "email": "member@example.com",
  "displayName": "示例用户",
  "enabled": true,
  "createdAt": "2026-10-25T12:00:00Z",
  "roles": ["USER"],
  "permissions": []
}
```

管理员可以没有邮箱，此时 `email` 为 null，`username` 为 `admin`。
响应从不包含密码、密码哈希或会话标识。

## 认证接口

| 方法和路径 | 请求 | 成功响应 |
| --- | --- | --- |
| `GET /auth/csrf` | 无 | 200，CSRF 请求头名与令牌 |
| `POST /auth/register` | 见下文 | 201，用户响应；不自动登录 |
| `POST /auth/login` | `account`、`password` | 200，用户响应，设置登录会话 |
| `GET /auth/me` | 已登录 Cookie | 200，当前用户及实时权限 |
| `POST /auth/logout` | Cookie、CSRF 请求头 | 204，无响应体 |

注册请求：

```json
{"email":"member@example.com","displayName":"示例用户","password":"a-long-example-password"}
```

邮箱必填且最长 254 字符，去首尾空白并转小写；显示名称去首尾空白后 2–40 字符；密码 12–128 字符，不做 trim。
角色固定为 USER，客户端不能指定管理员身份。

登录请求：

```json
{"account":"admin","password":"your-initial-password"}
```

普通用户将 `account` 设为注册邮箱。账号不存在、密码错误、账号禁用均返回相同的 401 错误内容。

## 管理接口

| 方法和路径 | 权限 | 请求或响应 |
| --- | --- | --- |
| `GET /admin/users?page=1&size=20&query=` | users:read | `{items,total,page,size}`；items 为用户响应数组 |
| `PUT /admin/users/{id}/roles` | users:write | `{"roleIds":[1,2]}`；200，更新后的用户响应 |
| `PATCH /admin/users/{id}/status` | users:write | `{"enabled":false}`；200，更新后的用户响应 |
| `GET /admin/roles` | roles:read 或 users:write | 角色数组，每项含 id、code、name、permissions |
| `GET /admin/permissions` | roles:read | 权限数组，每项含 id、code、name |
| `PUT /admin/roles/{id}/permissions` | roles:write | `{"permissionIds":[1,2]}`；200，更新后的角色 |

用户分页从 1 开始，每页 1–100 条；query 最长 100 字符，按登录名、邮箱或显示名称不区分大小写进行字面子串匹配。
`%`、`_` 和反斜杠作为普通搜索字符处理，SQL 始终使用参数绑定。
用户角色替换必须非空；角色权限替换允许空数组。不存在的角色/权限 ID 会使整个操作失败，不部分保存。
禁止修改 ADMIN 的权限，禁止移除或禁用最后一位启用管理员。禁止删除/创建角色的接口尚未提供。

## 错误格式

```json
{"code":"FORBIDDEN","message":"没有执行此操作的权限"}
```

| 状态 | code | 含义 |
| --- | --- | --- |
| 400 | INVALID_REQUEST | JSON、字段或分页参数无效 |
| 400 | UNKNOWN_ROLE / UNKNOWN_PERMISSION | 请求包含不存在的角色或权限 |
| 401 | UNAUTHENTICATED | 没有有效登录会话 |
| 401 | INVALID_CREDENTIALS | 登录失败或账号不可用 |
| 403 | CSRF_INVALID | 缺少/失效的 CSRF 令牌 |
| 403 | FORBIDDEN | 已登录但权限不足 |
| 404 | USER_NOT_FOUND / ROLE_NOT_FOUND | 目标记录不存在 |
| 409 | EMAIL_EXISTS | 邮箱已注册 |
| 409 | LAST_ADMIN | 操作将导致无可用管理员 |
| 409 | BUILTIN_ADMIN | 尝试修改内置管理员权限 |
| 500 | INTERNAL_ERROR | 未预期服务异常，详情只记录在服务端 |

CSRF 在业务授权前执行，因此未登录的写请求缺少令牌时会先返回 403。
