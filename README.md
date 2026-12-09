<div align="center">

# Campthink

**面向高校真实教学场景的 AI 校园助手与四端教学考勤平台**

[![Live](https://img.shields.io/badge/Live-campthink.cn-0071E3?style=flat-square&logo=safari&logoColor=white)](https://campthink.cn)
[![CI](https://github.com/Jasp1rC0le/zhangweiqi/actions/workflows/ci.yml/badge.svg)](https://github.com/Jasp1rC0le/zhangweiqi/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-17%20%7C%20Spring%20Boot%204-248A3D?style=flat-square)](campus-ai-server/pom.xml)
[![Vue](https://img.shields.io/badge/Vue%203-Vite%20%7C%20Apple%20HIG-1D1D1F?style=flat-square)](campus-ai-web/package.json)
[![Tests](https://img.shields.io/badge/Automated%20Tests-3%2C950%2B-5856D6?style=flat-square)](#检查与构建)

[在线访问](https://campthink.cn) · [架构总览](#系统架构) · [角色与能力](#四端协同能力) · [本地开发](#本地开发) · [检查与构建](#检查与构建) · [安全说明](SECURITY.md)

</div>

---

Campthink 将 **校园 AI 问答**、**个人课表 / 考试 / 成绩同步** 与 **四端教学考勤系统** 整合为统一工作区，当前生产实例服务于天津中德应用技术大学真实教学与日常考勤场景。全站采用统一 **Apple Human Interface Guidelines (HIG)** 浅色视觉体系，强调清晰的权限边界、可核验的考勤审计与防误触操作手感。

![Campthink 校园助手与考勤介绍页](docs/images/campus-cinematic-20261111/introduction.png)

> 公开介绍页中的卡片仅为交互示意，不包含任何真实学生数据。

## 核心亮点

- **全站 Apple HIG 视觉与防误触交互**：统一 `#F5F5F7` 画布、`#FFFFFF` 18px 细边卡片、Apple Blue 主色、毛玻璃吸底栏与语义色胶囊；教师与管理员点名均采用 **草稿暂存 → 单行撤销 → 显式保存** 流程，杜绝误点即写。
- **学生端「考勤与学业」一体化**：支持课堂签到、校内晚点名、按天请假与进度跟踪，并支持用户主动直连学校教务系统一次性同步 **课表、考试科目时间与历年成绩单**（含平时/期末分项与加权均分，系统不保存教务密码）。
- **四端严格权限隔离**：学生端、教师端、辅导员/书记领导端、管理员独立后台四端路由与接口严格鉴权；管理员本人学生模式与后台管理彻底分离，代点名与更正记录仅管理员可见。
- **权限感知的 AI 校园助手**：支持流式回答、语音输入、知识来源引用与基于当前登录身份范围的课表/考勤/审批查询；默认开放无个人每日额度限制，同时保留服务端并发与平台预算护栏。
- **工程化质量保障**：前后端与部署契约累计 **3,950+ 自动化测试**（Spring Boot / H2 集成测试 + Node 前端单测 + 静态检查 + 发布契约回归），配合 Caddy HTTPS、systemd 与增量 SQL 迁移实现原子发布。

## 系统架构

```mermaid
flowchart LR
    U[Browser / Mobile SPA<br/>Vue 3 + Vite + Apple HIG] -->|HTTPS / TLS| C[Caddy Reverse Proxy]
    C -->|/api/*| S[Spring Boot 4 API<br/>Java 17 + MyBatis + JWT]
    C -->|Static SPA| W[/srv/campus-ai-web<br/>Atomic Symlink Release]
    S --> AI[Multi-Model AI & RAG<br/>Streaming · Citations · Spend Guard]
    S --> T[Four-Portal Teaching Engine<br/>Roll Call · Leave · Analytics · Audit]
    S --> A[Academic Sync Client<br/>Timetable · Exams · Grades]
    S --> DB[(MySQL 8.0)]
    U -.->|In-Browser Local OCR| OCR[Tesseract.js Worker]
```

## 四端协同能力

| 角色端口 | 核心操作 | 权限与数据边界 |
| --- | --- | --- |
| **学生端** | 课堂签到、晚点名打卡、学期考勤明细与旷课预警；教务直连同步课表、考试时间与成绩单；提交事假/公假/病假 | 仅限本人已关联学籍记录；教务密码仅单次直连，不落库 |
| **教师端** | 任课名单草稿点名与显式保存/撤销；按状态筛选与查学生；批量到课确认；查看本课旷课超 1/3 名单与导出 | 仅限已核验绑定的本人任课课程与名单 |
| **领导端（辅导员 / 书记）** | 辅导员审批单次及 3 天内请假与销假；书记审批超 3 天请假；跨班级/学院出勤趋势、旷课阈值筛选与明细导出 | 严格按已授权班级 / 学院范围隔离，无法查看管理员代点名日志 |
| **管理后台（独立入口）** | 课程资料关联、账号激活与身份审核、代点名/无痕考勤调整（草稿暂存 + 显式保存）、知识库维护与运行审计 | 独立 `/zhongde-admin` 与 `/admin` 控制台，与本人学生视图完全分离 |

## 技术栈

- **前端**：Vue 3、Vite 8、Vue Router、Pinia、Element Plus、浏览器端 Tesseract OCR / PDF 解析 Worker
- **后端**：Java 17、Spring Boot 4、MyBatis、MySQL 8.0、JWT HttpOnly Refresh Session、Apache Tika、SMTP
- **质量与 CI**：JUnit 5 / MockMvc / H2、Node Test Runner、ESLint / Oxlint、GitHub Actions
- **部署运维**：Caddy 自动 HTTPS、systemd 服务、增量 SQL 迁移、只读备份与发布契约校验

具体依赖版本详见 [pom.xml](campus-ai-server/pom.xml) 与 [package.json](campus-ai-web/package.json)。

## 目录结构

```text
campus-ai-server/           Spring Boot 4 后端服务与 2,000+ 单元/集成测试
  src/main/java/com/campusai/
    ai/                     多模型调用、流式输出、并发与平台预算护栏
    controller/             REST API（含学生学业同步、四端考勤与管理后台）
    knowledge/              校园知识导入、版本控制与语义检索
    teaching/               课次、点名、请假审批、统计分析、晚点名与审计隔离
    security/               JWT 会话、角色鉴权与请求边界拦截
    timetable/              教务同步客户端（课表/考试/成绩）与 OCR 课表解析
    material/               学籍、教学身份与课程名单关联
campus-ai-web/              Vue 3 前端应用、Apple HIG 样式层与 1,880+ 前端测试
deploy/                     Caddy / systemd 示例、增量迁移与发布契约测试
scripts/                    每日 07:00 安全同步与 GitHub 仓库/主页自动化脚本
docs/                       架构设计、运行手册与验收边界文档
```

## 本地开发

### 1. 环境准备

- JDK 17、Maven 3.9+
- Node.js `^22.18.0` 或 `>=24.12.0`
- MySQL 8.0+（独立开发库，切勿指向生产库）

```bash
git clone https://github.com/Jasp1rC0le/zhangweiqi.git
cd zhangweiqi
```

### 2. 初始化开发库与后端

```sql
CREATE DATABASE campus_ai_dev
  CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

```bash
umask 077
cp deploy/development.env.example .env
# 编辑 .env 填入 DB_USERNAME、DB_PASSWORD、32 字节 Base64 JWT_SECRET 及可选模型 Key
set -a && source .env && set +a
cd campus-ai-server && mvn spring-boot:run
```

> 完整建表结构见 [campus-ai-server/src/main/resources/schema.sql](campus-ai-server/src/main/resources/schema.sql)；生产环境使用 `prod` Profile 并关闭自动建表，所有结构升级通过 `deploy/migrations/` 审查执行。

### 3. 启动前端

```bash
cd campus-ai-web
cp .env.example .env.development
npm ci
npm run dev
```

## 检查与构建

```bash
# 1. 部署与安全契约测试
node --test --test-timeout=15000 deploy/*.test.mjs

# 2. 后端全量测试与 JAR 打包
cd campus-ai-server && mvn verify && cd ..

# 3. 前端单元测试、静态检查与生产构建
cd campus-ai-web && npm ci && npm test && npx eslint src && npm run build
```

## 运行与安全边界

- 源码能力不等于目标环境已全部开通：正式使用前需完成校历、课表、学籍、任课及辅导员范围核验，并审查增量迁移。
- 教务账号密码仅用于本人主动触发的一次性同步会话，系统不落库保存凭据。
- 所有本地私密材料、生产环境配置、运行日志与 `.local/` 回执均由 `.gitignore` 与每日同步前置安全扫描严格拦截，不进入代码仓库。
- 更多运行手册与历史验收边界请查阅 [文档索引](docs/README.md) 与 [安全说明](SECURITY.md)。
