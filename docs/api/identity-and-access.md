# 登录、用户和权限 API

本文路径为后端路径。浏览器通过前端同源代理访问时统一加 `/api` 前缀。
请求/响应使用 JSON，时间为 ISO 8601，ID 为正整数。

## Cookie 和 CSRF

所有写请求（POST、PUT、PATCH、DELETE，包括登录和退出）必须携带会话 Cookie 以及 CSRF 请求头。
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
  "username": "member",
  "enabled": true,
  "createdAt": "2026-10-25T12:00:00Z",
  "roles": ["USER"],
  "permissions": [],
  "permissionNames": {},
  "directPermissions": [],
  "superAdmin": false
}
```

超级管理员的 `roles` 为 `["SUPER_ADMIN"]`。`username` 是当前登录名。`permissions` 列出有效权限的代码，`permissionNames` 提供这些代码对应的显示名称。兼容字段 `directPermissions` 返回空数组。
响应从不包含密码、密码哈希或会话标识。

## 认证接口

| 方法和路径 | 请求 | 成功响应 |
| --- | --- | --- |
| `GET /auth/csrf` | 无 | 200，CSRF 请求头名与令牌 |
| `POST /auth/login` | `account`、`password` | 200，用户响应，设置登录会话 |
| `GET /auth/me` | 已登录 Cookie | 200，当前用户及实时权限 |
| `POST /auth/logout` | Cookie、CSRF 请求头 | 204，无响应体 |

公开注册已关闭。旧 `/auth/register` 地址及其子路径对所有身份、所有请求方法均由安全配置拒绝，后端已移除注册控制器方法和账号创建服务。携带有效 CSRF 时，匿名请求返回 401，已登录请求（包括管理员）返回 403；缺少 CSRF 的写请求返回 403。新账号使用受授权保护的 `POST /admin/users` 创建。

登录请求：

```json
{"account":"admin","password":"your-initial-password"}
```

登录时将 `account` 设为用户名。账号不存在、密码错误、账号禁用或密码校验期间凭据发生变化时，均返回相同的 `401 INVALID_CREDENTIALS`。

## 管理接口

| 方法和路径 | 权限 | 请求或响应 |
| --- | --- | --- |
| `GET /admin/users?page=1&size=20&query=` | users:manage | `{items,total,page,size}`，超级管理员可看到有归属账号的 `owner: {id,username}`。 |
| `POST /admin/users` | users:manage | `username`、`password`、`roleIds`。初始角色可为空，账号管理员可从清单内选择。 |
| `GET /admin/users/eligible-owners` | 超级管理员 | 返回可接管普通账号的启用管理员列表，每项包含 `id`、`username`。 |
| `PUT /admin/users/{id}/owner` | 超级管理员 | `{"ownerId":2}` 转移普通账号的管理归属，接收方须为启用的管理员。超级管理员可指定自己的账号 ID。成功返回 204。 |
| `PUT /admin/users/{id}/roles` | users:manage | `{"roleIds":[1,2]}`。账号管理员替换清单内的角色，清单外的已有角色保留。 |
| `PUT /admin/users/{id}/password` | users:manage | `{"newPassword":"a-long-new-password"}`。204，旧登录失效。 |
| `PATCH /admin/users/{id}/status` | users:manage | `{"enabled":false}`。200，更新后的用户响应。 |
| `DELETE /admin/users/{id}` | users:manage | 204，删除账号、角色关联与登录会话。 |
| `GET /admin/roles` | 超级管理员或 users:manage | 超级管理员查看所有角色和配置。账号管理员获取可分配角色。 |
| `GET /admin/permissions` | 超级管理员 | 可配置的权限清单。 |
| `PUT /admin/roles/{id}/permissions` | 超级管理员 | `{"permissionIds":[1,2]}`。200，更新后的角色。 |
| `POST /admin/roles` | 超级管理员 | `{"name":"盘点员","permissionIds":[1,2],"assignableRoleIds":[]}`。201，创建的角色。 |
| `PUT /admin/roles/{id}` | 超级管理员 | 同创建角色请求。200，更新后的角色。省略可分配清单时保留已有清单。 |
| `DELETE /admin/roles/{id}` | 超级管理员 | 204。 |

用户分页从 1 开始，每页 1–100 条。query 最长 100 字符，按用户名进行不区分大小写的字面子串匹配。
`%`、`_` 和反斜杠作为普通搜索字符处理，SQL 始终使用参数绑定。
用户角色和角色权限替换均允许空数组。不存在的角色或权限 ID 会使整个操作失败。
SUPER_ADMIN 固定分配给唯一的超级管理员账号，该账号受删除、封禁、密码重置和授权变更保护。ADMIN 和 USER 是数据库初始化提供的角色，适用同样的角色编辑、删除和授权规则。

角色名称最长 80 个字符，去除首尾空白后按不区分大小写校验唯一性。SUPER_ADMIN 和已分配给用户的角色受删除保护。用户响应中的 `roleNames` 将角色代码映射到当前角色名称。

账号管理员仅能查看、搜索和管理当前归自己管理的普通账号，分页总数也按该范围计算。管理其他归属或未分配归属的账号时返回 `404 USER_NOT_FOUND`。创建账号时默认归创建人管理，超级管理员可查看所有账号并调整普通账号的归属。管理类角色仅由超级管理员分配。角色升级为管理类角色时，会同步移除其他角色清单中对该角色的分配资格。
V49 将已有个人直授迁入补充角色。用户响应中的 `directPermissions` 为空，`permissions` 由当前角色计算。V50 合并用户管理权限，已有角色分配清单继续生效。

## 个人主页接口

以下接口只操作当前登录者，无需管理权限，均要求 Cookie 与 CSRF 请求头。

| 方法和路径 | 请求 | 成功响应 |
| --- | --- | --- |
| `PUT /account/profile` | `username`、`currentPassword` | 204，已有登录全部失效 |
| `PUT /account/password` | `currentPassword`、`newPassword` | 204，已有登录全部失效 |

用户名去除首尾空白后转为小写，最长 254 字符，内部不含空白或控制字符。新密码为 12–128 字符。

修改用户名与密码前验证当前密码，错误时返回 400 `CURRENT_PASSWORD_INVALID`，保留原资料和会话。重复用户名返回 409，整个事务回滚。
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
| 409 | USERNAME_EXISTS | 用户名已被占用 |
| 409 | PROTECTED_SUPER_ADMIN | 尝试管理受保护的超级管理员 |
| 409 | RESERVED_ROLE | 尝试分配 SUPER_ADMIN 给其他账号 |
| 409 | BUILTIN_ADMIN | 尝试修改超级管理员角色 |
| 409 | BUILTIN_ROLE / ROLE_IN_USE | 尝试删除超级管理员角色或仍有用户使用的角色 |
| 409 | ROLE_NAME_EXISTS | 角色名称已被占用 |
| 500 | INTERNAL_ERROR | 未预期服务异常，详情只记录在服务端 |

CSRF 在业务授权前执行，因此未登录的写请求缺少令牌时会先返回 403。
