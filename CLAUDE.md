# 能力测评系统

> 岗位能力模型 + 测评任务 + 个人测评报告，与泛微 e-cology 平台集成
> **本文件只放每次会话都必须知道的东西；细节按需查 `.claude/rules/`，一条不丢。**

## 必读红线（违反会出事故）

1. **改代码必须重新构建再重启**（前后端均跑产物，存盘不生效）：前端 `pnpm build` + `systemctl --user restart ability-frontend`；后端 `deploy.sh`（jar 原子替换）+ 重启。**服务 ExecStart 跑的是 `backend/app.jar`，不是 target/*.jar**——mvn package 会原地重写 target jar（同 inode），运行中 JVM 懒加载会 NoClassDefFoundError。
2. **长驻服务走 systemd user unit，禁止在会话里直接跑**（mvn spring-boot:run / pnpm dev 会被 zd-code.service 重启连坐杀掉）。前端 unit：`ability-frontend.service`；后端 unit：`ability-backend.service`。
3. **Maven 不在 PATH**：用 `~/apache-maven-3.9.16/bin/mvn`；pnpm 用 `~/.nvm/versions/node/v20.20.2/bin/pnpm`。禁止 `sudo apt install`。
4. **密钥样字符串会被工具显示掩码成 `***`**：照抄显示值写文件会毁掉真实字面量（踩过：SSO 401 死循环）。写前用 `awk 'NR==x{print length($0)}'` 按字节核验。
5. **泛微库只读**（JdbcTemplate 查 `Hr*` 表不写入）；文档与代码不一致时以代码为准并同步文档。

## 项目速览

- **技术栈：** Spring Boot 3.2 + MyBatis-Plus 3.5 + Java 21 / Vue 3 + Element Plus + Vite 5 + TypeScript（pnpm）
- **数据库：** SQL Server，与泛微共用库 `ecology`；业务表 `uf_pa_*`（方案 17 岗位能力模型，2026-11-21 起现行）
- **登录：** 泛微 OAuth2 SSO + JWT（2h），`assess.auth.enforced=true` 强制鉴权
- **数据隔离：** 维度（类租户）`dimension_id`，租户拦截器 + `X-Dimension-Id` 请求头；「先删后插」写路径必须显式带 `dimension_id`
- **常用命令**（构建/测试/服务管理）与目录结构：读 `.claude/rules/dev-commands.rules`
- **当前主线：** 人才发展（IDP）——`/api/v1/idp/**` 骨架 + `sql/79` 10 张表已建，文档在 `/home/wgd/ws/project/2027/人才发展/`

## 按需规范文件（做对应的事之前先读）

| 文件 | 何时读 |
|------|--------|
| `.claude/rules/dev-commands.rules` | 构建、跑测试、重启服务、发布前 |
| `.claude/rules/architecture.rules` | 架构改动、写算分/报告逻辑、动维度隔离、权限判定前 |
| `.claude/rules/feature-modules.rules` | 开发/修改任何功能模块前（模块→接口/页面落点表） |
| `.claude/rules/database.rules` | 写 SQL、动表结构、直接查业务数据前 |
| `.claude/rules/import-ai.rules` | 动能力结构导入（AI 识别）功能前 |
| `.claude/rules/config-sso.rules` | 改环境配置、联调登录、排查认证问题前 |
| `.claude/rules/known-issues.rules` | 排查问题、写测试、动报告封存逻辑前 |

## 文档与提交

- 项目文档：`/home/wgd/ws/project/能力测评/`（需求 01 / 架构 02 / 选型 03 / 测试 05 / 计算 06 / 钩子 07 / 对接 08；**当前主线方案：`17-岗位能力模型重构方案.md`**）
- 提交信息：`type(scope): description`，类型 feat/fix/docs/style/refactor/test/chore
- 原始完整版 CLAUDE.md 备份：`.claude/CLAUDE-full-backup.md`（瘦身的原文，勿删）
