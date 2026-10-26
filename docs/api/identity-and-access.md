# 登录、注册和权限 API

本文路径为后端路径。浏览器通过前端同源代理访问时统一加 `/api` 前缀。
请求/响应使用 JSON，时间为 ISO 8601，ID 为正整数。

## Cookie 和 CSRF

所有写请求（POST、PUT、PATCH、DELETE，包括登录、注册和退出）必须携带会话 Cookie 以及 CSRF 请求头。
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
  "permissions": [],
  "directPermissions": [],
  "superAdmin": false
}
```

内置超级管理员可以没有邮箱，此时 `email` 为 null，`username` 固定为 `admin`，`roles` 为 `["SUPER_ADMIN"]`。`directPermissions` 表示额外授予此用户的权限，`permissions` 是其与角色权限合并后的有效权限。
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
| `POST /admin/users` | users:write | `email`、`displayName`、`password`、非空 `roleIds`；201，用户响应 |
| `PUT /admin/users/{id}/roles` | users:write | `{"roleIds":[1,2]}`；200，更新后的用户响应 |
| `PUT /admin/users/{id}/permissions` | users:write | `{"permissionIds":[1,2]}`；200，更新后的用户响应；仅替换个人额外权限 |
| `PUT /admin/users/{id}/password` | users:write | `{"newPassword":"a-long-new-password"}`；204，所有旧登录失效 |
| `PATCH /admin/users/{id}/status` | users:write | `{"enabled":false}`；200，更新后的用户响应 |
| `DELETE /admin/users/{id}` | users:write | 204，删除账号、角色关联、个人授权与登录会话 |
| `GET /admin/roles` | roles:read 或 users:write | 角色数组，每项含 id、code、name、permissions |
| `GET /admin/permissions` | roles:read 或 users:write | 权限数组，每项含 id、code、name |
| `PUT /admin/roles/{id}/permissions` | roles:write | `{"permissionIds":[1,2]}`；200，更新后的角色 |

用户分页从 1 开始，每页 1–100 条；query 最长 100 字符，按登录名、邮箱或显示名称不区分大小写进行字面子串匹配。
`%`、`_` 和反斜杠作为普通搜索字符处理，SQL 始终使用参数绑定。
用户角色替换必须非空；角色权限替换允许空数组。不存在的角色/权限 ID 会使整个操作失败，不部分保存。
ADMIN 与 SUPER_ADMIN 角色的权限固定；只有内置 admin 可以分配 ADMIN 或管理其他管理员账号。SUPER_ADMIN 不可分配给任何其他用户。内置 admin 不可删除、改名、封禁、重置密码或更改角色/个人权限；其本人通过下方自助接口维护资料和密码。已移除最后管理员计数逻辑。没有创建/删除角色接口。

授予角色权限或个人额外权限时，只能授予操作者自己当前拥有的权限。普通用户不能通过这些接口自行提升权限。

## 个人主页接口

以下接口只操作当前登录者，无需管理权限，均要求 Cookie 与 CSRF 请求头。

| 方法和路径 | 请求 | 成功响应 |
| --- | --- | --- |
| `PUT /account/profile` | `email`、`displayName`、`currentPassword` | 204，已有登录全部失效 |
| `PUT /account/password` | `currentPassword`、`newPassword` | 204，已有登录全部失效 |

邮箱与显示名称沿用注册校验规则，新密码为 12–128 字符。邮箱账号的 username 随邮箱一起更新；内置 admin 和历史独立用户名账号的登录名保持原样。客户端传入额外的 username、roles 或 permissions 不会修改这些字段。

修改资料与密码前验证当前密码，错误时返回 400 `CURRENT_PASSWORD_INVALID`，不清除会话、不写入资料。重复邮箱返回 409，整个事务回滚。
凭据版本在资料、密码、密码重置和状态修改时递增，即使并发请求保留了旧会话记录，也会在下一次访问被拒绝。

## 错误格式

```json
{"code":"FORBIDDEN","message":"没有执行此操作的权限"}
```

| 状态 | code | 含义 |
| --- | --- | --- |
| 400 | INVALID_REQUEST | JSON、字段或分页参数无效 |
| 400 | UNKNOWN_ROLE / UNKNOWN_PERMISSION | 请求包含不存在的角色或权限 |
| 400 | CURRENT_PASSWORD_INVALID | 自助修改时当前密码错误 |
| 401 | UNAUTHENTICATED | 没有有效登录会话 |
| 401 | INVALID_CREDENTIALS | 登录失败或账号不可用 |
| 403 | CSRF_INVALID | 缺少/失效的 CSRF 令牌 |
| 403 | FORBIDDEN | 已登录但权限不足 |
| 404 | USER_NOT_FOUND / ROLE_NOT_FOUND | 目标记录不存在 |
| 409 | EMAIL_EXISTS | 邮箱已注册 |
| 409 | PROTECTED_SUPER_ADMIN | 尝试管理受保护的内置 admin |
| 409 | RESERVED_ROLE | 尝试分配 SUPER_ADMIN 给其他账号 |
| 409 | BUILTIN_ADMIN | 尝试修改内置管理员权限 |
| 500 | INTERNAL_ERROR | 未预期服务异常，详情只记录在服务端 |

CSRF 在业务授权前执行，因此未登录的写请求缺少令牌时会先返回 403。
