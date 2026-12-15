# AGENTS.md

## 编码规范

- 本项目和对应目录的约定优先。涉及代码格式时，遵循仓库配置，Java 使用 4 个空格缩进。
- 修改或审查 `backend/` 中的 Java、Spring、MyBatis 和相关 SQL 前，读取 [`alibaba-java-coding-guidelines-skill`](.agents/skills/alibaba-java-coding-guidelines-skill/SKILL.md)，并读取 [`java-coding-standards`](.agents/skills/java-coding-standards/SKILL.md) 补充 Java 和 Spring 的实践。两者对同一问题有不同要求时，先遵循本项目约定，其次以阿里 Java 规约为准。
- 后端业务数据访问统一通过 MyBatis 或 MyBatis-Plus Mapper。短小的固定 SQL 优先使用 Mapper 注解，复杂查询、动态条件和批量语句可放在 `backend/src/main/resources/mapper/` 下的 XML 中。Service 负责业务逻辑与事务边界。业务参数使用 `#{...}` 绑定，动态表名和列名只允许来自服务端白名单。
- 修改或审查 `frontend/` 中的 TypeScript、JavaScript 和 Vue 单文件组件中的脚本逻辑前，读取 [`coding-standards`](.agents/skills/coding-standards/SKILL.md)，沿用项目的 Vue、Vue Router、Pinia 和工具配置。
- 交付前检查本次改动涉及的注释。新增或更改公共接口契约、异常与空值语义、特殊分支、算法、临界值、兼容逻辑、事务或并发约束时，补写或更新就近注释，说明原因和必须保持的行为。Java 注释用中文，接口契约使用 Javadoc。前端公共 API 使用 JSDoc。

## 页面适配

- 项目中的所有页面都应同时适配桌面端和移动端。新增或修改界面时，按屏幕宽度调整导航、表单、表格、弹窗和抽屉的布局，确保两端的关键信息可读、主要操作可用，移动端按钮便于触控，并避免页面整体横向溢出。交付前分别检查桌面和手机视口下受影响页面的排版与主要操作。
