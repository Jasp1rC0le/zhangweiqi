# Campthink

面向高校真实教学场景的校园 AI 助手、一站式教务学业同步与四端教学考勤系统。当前线上实例运行于 [campthink.cn](https://campthink.cn)，服务天津中德应用技术大学日常教学、学业查询与考勤工作。

[线上站点](https://campthink.cn) · [本地开发](#本地开发) · [检查与构建](#检查与构建) · [文档索引](docs/README.md) · [安全说明](SECURITY.md)

![Campthink 首页](docs/images/campthink-20261210/landing-hero.png)

## 产品概览

Campthink 将校园知识检索、个人教务学业与正式教学考勤收敛在同一套工作区中，提供浅色与纯黑 OLED 深色双外观，并按真实学籍与教务归属严格隔离四个端口的数据权限：

| 端口 | 核心能力 | 权限与数据边界 |
| --- | --- | --- |
| 学生端 | 一次直连教务同步个人课表、近 3 天空教室、考试安排、成绩单与加权绩点；课堂签到、晚点名、按天/按课次请假与审批追踪 | 仅本人已关联学籍记录；教务密码仅单次直连，服务端不落库 |
| 教师端 | 任课名单点名（草稿暂存、单行撤销、显式保存、上课期间随时更正）、筛选与批量到课、超 1/3 旷课名单与导出 | 仅本人已核验绑定的任课课程 |
| 辅导员 / 书记端 | 辅导员审批单课与 3 天内请假及销假；书记审批超 3 天请假；班级与学院出勤趋势统计与导出 | 仅已授权班级或学院范围；不展示管理员代点名记录 |
| 管理后台 | 独立 `/zhongde-admin` 与 `/admin` 入口；课程关联、教学身份审核、代点名/无痕考勤调整、知识库维护与后台任务监控 | 与管理员本人的学生视图物理分离 |

### 校园 AI 助手与检索

助手结合当前登录用户的实时授权数据（课表、空教室、考试、成绩、考勤与请假）和校内已核对资料库（当前线上收录 198 份校内文档），采用 MySQL 8 `ngram` 全文索引与 BM25F 混合召回，输出带来源引用的结构化回答并支持流式渲染与语音输入。个人每日额度默认不限，服务端保留并发与预算护栏。

![Campthink AI 助手结构化回答](docs/images/campthink-20261210/chat-assistant-dark.png)

![Campthink 学业与成绩总览](docs/images/campthink-20261210/academic-hub-dark.png)

## 技术栈与目录

- **前端**：Vue 3、Vite、Vue Router、Pinia、Element Plus、浏览器端 OCR / PDF Worker
- **后端**：Java 17、Spring Boot 4、MyBatis、MySQL 8（`ngram` FULLTEXT）、JWT HttpOnly 会话
- **部署**：Caddy HTTPS、systemd 托管、前端原子软链发布

```text
campus-ai-server/   Spring Boot 4 后端源码与 JUnit/H2 测试（2,048 项）
  src/main/java/com/campusai/
    ai/             多模型调用、流式输出、并发与预算护栏
    controller/     REST API（学业同步、空教室、四端考勤、管理后台与知识库）
    jobs/           后台任务队列、自动恢复与清理
    knowledge/      校园资料导入、版本管理与 BM25F / ngram 混合检索
    material/       学籍、身份与课程名单关联
    security/       会话校验、角色鉴权与边界拦截
    teaching/       课次、点名、请假审批、晚点名与审计隔离
    timetable/      教务直连客户端（课表、考试、成绩、空教室）与解析
campus-ai-web/      Vue 3 前端应用与单元测试（1,890 项）
deploy/             Caddy / systemd 配置示例、增量 SQL 迁移与发布契约测试（22 项）
scripts/            每日 06:30 安全同步脚本与仓库配置工具
docs/               运行手册、设计记录与发布验收文档
```

具体依赖版本以 [pom.xml](campus-ai-server/pom.xml) 与 [package.json](campus-ai-web/package.json) 为准。

## 本地开发

环境要求：JDK 17、Maven 3.9+、Node.js `^22.18.0`（或 `>=24.12.0`）以及独立的 MySQL 8 开发库。

```bash
git clone https://github.com/Jasp1rC0le/zhangweiqi.git
cd zhangweiqi
```

初始化本地开发库（切勿指向生产库）：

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

> 完整建表脚本见 [schema.sql](campus-ai-server/src/main/resources/schema.sql)；生产环境默认关闭自动建表，表结构升级须单独审查 `deploy/migrations/`。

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

# 前端单元测试、静态检查与生产构建
cd campus-ai-web && npm ci && npm test && npx eslint src && npm run build
```

## 边界与隐私说明

- 源码能力不等于目标部署实例默认开通全部业务，上线前需核对校历、课表、学籍与审批范围。
- 教务账号密码仅用于用户本人主动发起的单次同步请求，服务端不持久化保存。
- 本地运行日志、私密材料、生产配置与 `.local/` 回执均被忽略，不进入仓库。

更多文档索引见 [docs/README.md](docs/README.md)。
