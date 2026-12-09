# Campthink

校园 AI 助手、教务学业同步与四端教学考勤系统。当前线上实例运行于 [campthink.cn](https://campthink.cn)，服务天津中德应用技术大学日常教学与考勤场景。

[![CI](https://github.com/Jasp1rC0le/zhangweiqi/actions/workflows/ci.yml/badge.svg)](https://github.com/Jasp1rC0le/zhangweiqi/actions/workflows/ci.yml)

[线上站点](https://campthink.cn) · [本地开发](#本地开发) · [检查与构建](#检查与构建) · [文档索引](docs/README.md) · [安全说明](SECURITY.md)

![Campthink 介绍页](docs/images/campus-cinematic-20261111/introduction.png)

## 产品结构

系统把校园问答、个人学业（课表、考试、成绩）和正式教学考勤收敛在同一套工作区中，四个端口按真实学籍与教务归属隔离权限：

| 端口 | 主要工作 | 权限与数据范围 |
| --- | --- | --- |
| 学生端 | 课堂签到、晚点名、学期考勤明细与旷课提醒；主动直连教务同步课表、考试安排与成绩单；提交按天请假与查看审批进度 | 仅本人已关联学籍记录；教务密码仅单次直连，不落库 |
| 教师端 | 任课名单点名（草稿暂存、单行撤销、显式保存）、筛选与批量到课、超 1/3 旷课名单查看与导出 | 仅已核验绑定的本人任课课程 |
| 辅导员 / 书记端 | 辅导员审批单次与 3 天内请假及销假；书记审批超 3 天请假；班级/学院出勤趋势、旷课阈值筛选与导出 | 仅已授权班级或学院范围；不展示管理员代点名记录 |
| 管理后台 | 课程资料关联、教学身份审核、代点名或无痕考勤调整（草稿暂存与显式保存）、知识库维护与后台同步任务管理 | 独立 `/zhongde-admin` 与 `/admin` 入口，与本人学生视图分离 |

校园助手根据当前登录身份和授权范围检索资料与业务事实，支持流式输出、来源引用和语音输入。个人每日 Token 额度默认不限，服务端保留并发与平台费用护栏。

## 技术与目录

前端使用 Vue 3、Vite、Vue Router、Pinia、Element Plus 及浏览器端 OCR / PDF Worker；后端使用 Java 17、Spring Boot 4、MyBatis、MySQL 8 与 JWT HttpOnly 会话；生产环境通过 Caddy 终止 HTTPS、systemd 托管服务、原子软链切换静态资源。

```text
campus-ai-server/   Spring Boot 4 后端源码与 JUnit/H2 测试（2,048 项）
  src/main/java/com/campusai/
    ai/             多模型调用、流式响应、并发与预算护栏
    controller/     REST API（学业同步、四端考勤、管理后台与知识库）
    jobs/           后台任务队列、自动恢复与清理
    knowledge/      校园资料导入、版本管理与检索
    material/       学籍、身份与课程名单关联
    security/       会话校验、角色鉴权与边界拦截
    teaching/       课次、点名、请假审批、晚点名与审计隔离
    timetable/      教务直连客户端（课表、考试、成绩）与课表解析
campus-ai-web/      Vue 3 前端应用与单测（1,885 项）
deploy/             Caddy / systemd 示例、增量 SQL 迁移与发布契约测试（22 项）
scripts/            每日 07:00 安全同步脚本与仓库配置工具
docs/               运行手册、设计记录与历史验收边界
```

依赖版本以 [pom.xml](campus-ai-server/pom.xml) 和 [package.json](campus-ai-web/package.json) 为准。

## 本地开发

需要 JDK 17、Maven 3.9+、Node.js `^22.18.0`（或 `>=24.12.0`）以及独立的 MySQL 8 开发库。

```bash
git clone https://github.com/Jasp1rC0le/zhangweiqi.git
cd zhangweiqi
```

建立开发库（切勿指向生产库）：

```sql
CREATE DATABASE campus_ai_dev
  CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

启动后端：

```bash
umask 077
cp deploy/development.env.example .env
# 在 .env 中填写 DB_USERNAME、DB_PASSWORD、32 字节 Base64 JWT_SECRET 及可选模型 Key
set -a && source .env && set +a
cd campus-ai-server && mvn spring-boot:run
```

> 当前完整建表文件位于 [campus-ai-server/src/main/resources/schema.sql](campus-ai-server/src/main/resources/schema.sql)；生产环境使用 `prod` 配置并关闭自动建表，升级须单独审查 `deploy/migrations/`。

启动前端：

```bash
cd campus-ai-web
cp .env.example .env.development
npm ci
npm run dev
```

## 检查与构建

```bash
# 发布与安全契约测试
node --test --test-timeout=15000 deploy/*.test.mjs

# 后端全量测试与 JAR 打包
cd campus-ai-server && mvn verify && cd ..

# 前端测试、静态检查与生产构建
cd campus-ai-web && npm ci && npm test && npx eslint src && npm run build
```

## 边界说明

- 源码能力不等于目标实例已开通全部业务：正式部署前需核对校历、课表、学籍、任课与辅导员范围，并审查增量迁移。
- 教务账号密码仅用于用户主动发起的同步会话，服务端不持久化保存。
- 本地运行日志、私密材料、生产环境文件与 `.local/` 回执均不入库。

更多运行与验收文档见 [docs/README.md](docs/README.md)。
