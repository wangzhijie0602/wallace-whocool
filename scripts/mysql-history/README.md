# PostgreSQL V81 → MySQL V13 开发库历史导入

独立 Python 命令，仅支持一次性全量导入。源和目标的库名固定为 `wallace-whocool-dev`，连接后再次校验。只连接 `127.0.0.1`，使用两个本机实例或经过身份验证的安全隧道。远端必须先确认隧道指向开发实例，库名相同无法证明实例身份。MySQL 要求 TLS，未验证服务端证书身份。PostgreSQL 可通过本机明文连接，隧道出口应在数据库主机。

## 准备

1. 先备份并验证恢复。停止源端写入、任务领取及目标应用。确认无在途任务、运行中的 AI 消息和调用、待处理 AI 动作。核对[兼容性审计](../../docs/development/mysql-compatibility-audit.md)及两端预检结果。
2. 使用仅可读取源开发库的账号。目标为独立 MySQL 8.4 开发副本，先由 Flyway 执行 V1–V13，保留 3 个角色、22 项权限、15 项授权和 2 个应用锁。不要启动管理员初始化。写入账号只需要目标开发库的读取、插入及补全用户创建人的更新权限。启用 --preserve-role-names 时还需更新 app_roles.name 的权限。工具不执行 DDL、清表、业务 upsert 或 Flyway。默认不删除记录。仅下述已撤销角色模式需在目标开发副本额外授予 app_roles 和 app_role_permissions 的 DELETE 权限。
3. 在仓库根目录建立独立环境。通过安全方式注入下列变量，工具不读取 Spring 配置文件。不要在命令行、仓库或日志中保存密码和密钥。

```bash
venv_dir="$(mktemp -d)"
python3 -m venv "$venv_dir"
source "$venv_dir/bin/activate"
cd scripts/mysql-history
python -m pip install -r requirements.txt
python -B -m unittest
```

| 环境变量 | 用途 |
| --- | --- |
| `PG_DEV_PORT`、`PG_DEV_USER`、`PG_DEV_PASSWORD` | PostgreSQL V81 源端的本机端口与凭据 |
| `MYSQL_DEV_PORT`、`MYSQL_DEV_USER`、`MYSQL_DEV_PASSWORD` | MySQL V13 目标端的本机端口与凭据 |
| `MANYIBAO_ENCRYPTION_KEY` | 存在门店绑定时需要原应用的 Base64 密钥，验证 v1 密文和账号归属。目标应用须使用同一密钥 |

## 操作顺序

默认 `python -B migrate.py` 等同于 `plan`。仅在源端和目标端均为开发副本、已确认保留范围后执行写入。

```bash
python -B migrate.py plan
python -B migrate.py apply --confirm wallace-whocool-dev
python -B migrate.py verify
```

- **plan** 在两端只读事务内检查版本、表列、目标主键和初始化状态，扫描业务键、长度、日期、定点数、原生 JSON 数值、账号绑定和待办版本。无法代替实际写入时的唯一键、外键和 CHECK 校验。
- **apply** 重新取得源端只读一致快照，在目标单个事务内锁定应用锁及目标表范围。按[固定清单](schema.py)每批读取 100 行。按主键回读所有迁移字段并核对总数、资料初始版本和非空表自增值，全部通过后提交。任何表失败都中止，不分模块提交。大文件需留足客户端内存、事务空间和 MySQL 数据包上限。
- **verify** 在应用重新开放前重新连接两端，只读比较同一套转换结果。源端各次运行使用独立快照，期间的新增或更改可能导致差异。退出码 0 表示本阶段成功，日志只列出表、计数及脱敏诊断。逐行相等不保证业务汇总、界面和权限行为正确，仍需联调。

提交前失败会回滚目标事务，已分配的自增值可能留空。提交时断线应先运行 verify，检查目标状态。不要清表重试。成功导入后再次 apply 会拒绝已有业务数据。若需重新演练，使用另一份全新开发副本。

## 转换范围

- 37 张表覆盖账号、权限、门店、货物资料、单据、台账、分析记录、工时排班、任务历史和 AI。按源 ID 保留引用，内置角色及权限须与源端编号、编码和名称相符，授权必须是源端子集。自定义角色、委派与新增授权随源迁入。若仅 ADMIN 或 USER 显示名不同，可在 plan 和 apply 显式指定 `--preserve-role-names`。仅当目标三项角色仍为 V2 默认值、编号和编码匹配、超级管理员未改名时，按源端名称更新。verify 始终逐字段核对。遇到已撤销的种子权限或编号冲突时停止，人工复核后再决定处理方式。
- 用户先插入再补创建人。绑定保留原密文、所有者和用户名。终态任务清空租约和执行令牌。跳过两张 Spring Session 表、共享缓存、每日销售缓存和代理绑定，需重新登录、重建缓存并单独配置代理。锁、视图、生成列和 Flyway 历史由目标维护。
- 对商品、物料、配送规格、配送供应商及供应商物料按完整业务键检查待办。V18 仅含编码的配送键从原数据补单位，NULL 和空串分开。拒绝数字键、未知键、重复键和新增冲突。更新须匹配源端正式行 xmin，再读取目标正式行 row_version。不会将过期草稿直接改为新版本。
- 时间点转 UTC，业务日保留，UUID 写规范字符串，文件按字节回读。JSONB 使用文本传递和精确数值比较，原生 JSON 如发生精度损失则中止。未实现增量追平或跨库分布式事务。

## 开发副本备份与恢复

以下操作只用于同名隔离开发库。准备 PostgreSQL 18 客户端并将 pg_dump、pg_restore 加入 PATH。使用前述源端环境变量及可信隧道，另准备权限为 0700 的私有工作目录。备份包括会话和账号凭据，备份、清单、密钥和客户端配置均不可入库。

```bash
umask 077
python -B pg_snapshot.py "$work/source"
mysqldump --defaults-file="$mysql_dev_config" --no-login-paths --ssl-mode=REQUIRED \
  --single-transaction --quick --skip-lock-tables --skip-add-locks --no-tablespaces \
  --column-statistics=0 --set-gtid-purged=OFF --hex-blob --default-character-set=utf8mb4 \
  --skip-dump-date wallace-whocool-dev > "$work/mysql.sql"
```

使用全新的目录和输出文件。提前用只读连接确认 MySQL 开发实例、DATABASE() 及表引擎，导出期间停止 DDL。任一命令失败均不可使用部分备份。PostgreSQL 只备份 public，MySQL 仅导出指定库。两端均不含实例账号、全局配置和跨库一致性保证。

1. 在两个全新的本机实例中各建空的 `wallace-whocool-dev`。校验主机、端口、实际库名和空表状态。严禁将恢复命令指向原开发实例，MySQL 导出文件含 DROP TABLE。
2. 使用 pg_restore 的 `--single-transaction --no-owner --no-acl --exit-on-error` 恢复 pg.dump 到隔离 PostgreSQL。若 public 已存在且确认空库，按下方示例只略过重复创建 public 的目录项。MySQL 使用本机专用账号，仅授予同名空库权限。对本次 5 个 SQL SECURITY INVOKER 视图仅在临时副本中移除原 DEFINER，保留 INVOKER。复导核对表结构、视图和数据，比较时忽略等价的显式默认字符集声明。
   ```bash
   pg_restore -l "$work/source/pg.dump" > "$work/all.list"
   grep -v ' SCHEMA - public ' "$work/all.list" > "$work/restore.list"
   pg_restore -h 127.0.0.1 -p "$local_pg_port" -U "$local_pg_user" -d wallace-whocool-dev \
     --single-transaction --no-owner --no-acl --exit-on-error \
     --use-list="$work/restore.list" "$work/source/pg.dump"
   ```

3. 将脚本两端端口和凭据切换到本机恢复实例。依次运行下列命令，每次都使用源快照附带的原始清单。只接受自己生成并验证来源的清单，清单本身不能证明来源。

```bash
python -B migrate.py plan --preserve-role-names --restored-manifest "$work/source/pg.json.manifest"
python -B migrate.py apply --confirm wallace-whocool-dev --preserve-role-names --restored-manifest "$work/source/pg.json.manifest"
python -B migrate.py verify --restored-manifest "$work/source/pg.json.manifest"
```

pg_snapshot.py 在 REPEATABLE READ 只读事务中导出快照给 pg_dump，并记录每张基表的行数、排序后的行摘要及更新待办与正式行的原始版本。逻辑恢复会改变 xmin。指定清单时，工具在读取恢复数据的同一事务中验证整库表摘要、待办 ID、旧版本与原始 xmin 相等，再用恢复副本当前版本定位正式行。此模式仅支持已审计的配送供应商更新，其他更新类型拒绝放行。默认模式仍直接检查源 xmin。清单不覆盖序列和 DDL，需独立核对。恢复后禁止启动应用或执行清理任务。

### 源端已撤销 ADMIN 和 USER

先核实源端确已撤销这两种角色且没有复用其编号或编码。若仅改名，仍使用上面的改名模式。若两种角色都已撤销，在隔离副本的 plan 和 apply 中将 `--preserve-role-names` 换为 `--retired-default-roles`，仍须提供同快照的 `--restored-manifest`。verify 无需角色选项。

该模式拒绝非空目标业务表、非标准 V2 角色或授权、权限目录差异、源端空账号以及保护角色变化。plan 仅报告预计操作。apply 在同一个目标事务内先删除 15 条默认授权和 2 条已撤销角色，保留超级管理员角色及权限目录，再迁入源端角色、授权、委派和用户关系。任何回读或绑定校验失败都会回滚。禁止对现有业务库直接执行清理语句。

### 本地加密保管

`backup_file.py` 适合能装入内存的小型开发备份。对 pg.dump、pg.json.manifest 和 mysql.sql 分别执行。首次 seal 创建随机 32 字节密钥，后续复用同一密钥，每次生成独立随机数。使用 AES-256-GCM，输出文件必须不存在。解密后用 cmp 与源文件比对，再清理明文和临时实例。密钥须单独安全保管，遗失后无法还原。本机同盘保存不能防止设备损坏。

```bash
python -B backup_file.py seal "$key" "$work/source/pg.dump" "$archive/pg.dump.aes"
python -B backup_file.py open "$key" "$archive/pg.dump.aes" "$work/restored.dump"
cmp "$work/source/pg.dump" "$work/restored.dump"
```
