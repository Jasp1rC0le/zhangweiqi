> 这是初次本地交付的历史记录。后续合入、体育选班与公网发布结果以 [2026-11-03试点交付](zhongde-pilot-2026-11-03.md) 为准。

# 中德考勤：集成本地交付 · 2026-11-03

隔离目录：`/Users/zhangweiqi/Documents/Codex/2026-11-03/task/campus-ai-attendance`。从原项目当前工作目录复制，保留其原有未提交工作；原项目基线 `2d7effd9e744e47f5eb652a5851193d025104617`。未合入独立 OCR 候选，未修改原仓库、提交、推送、部署、生产写入或发送邀请。

## 已完成的软件实现

1. **资料与学籍入库。** 五份 Library 原件已用当前官方脚本物化到 `.local/private/sources`，保留来源元数据、设为只读。离线 Python 解析 HTML XLS 和 XLSX，白名单仅姓名、学号、班级及必要课表字段。SQLite 候选库和应用 H2 运行库都已实际导入：124 人学籍，活跃成员 31/30/31/31 共123；四班候选41/42/43/44共170、13课程、47教学班代码、39教师原始标签；583对重叠仅待复核。真实人员数据未写入源码、网页资源或截图。
2. **转班与幂等。** 按最新更正唯一确认的学生保留学籍，二班关系 `transfer_out`；目的班与生效日期 NULL。重复导入不恢复关系；姓名或班级发生未审核变化会拒绝。导入在应用事务内，错误会回滚。旧整班/逐人建课、名单预览与班级人数也按活跃成员关系过滤，旧恢复选课路径不能恢复已转出成员。已发布名单的转出使用现有 `withdrawMember`，退出未来未记录课次并保留历史证据。
3. **后端集成。** 新增 `TeachingIntakeController`、`TeachingIntakeService`、手动迁移 SQL。导入直接使用现有 `teaching_classes`、`teaching_students`；新成员关系、待核验课表、待认领教师标签及辅导员范围放在同一应用数据库。白荣为待认领辅导员、四班范围 pending。标签不是唯一身份。
4. **审核后发布。** 管理员必须核实已批准的教学身份、唯一工号、证据引用、首周日期、钟点及逐人选课名单。工号与账号不能绑定冲突；不能自审或按姓名授予权限。发布复用原 `TeachingService.createRosterCourse`，正式点名/汇总/审计/通知继续走原服务。教师或已选学生时间重叠时拒绝并回滚；无时间、未确认选课、转出成员都不能发布。
5. **真实前端核验。** `TeachingIntakePanel` 支持导入最小化 JSON、查看 pending 数量、逐人核验和发布；账号或角色切换同步清空并中止旧请求。已授权教师不反复显示权限提示；未分配人员明确看到核验说明。候选与成员读取只对本校管理员开放。
6. **考勤功能迁移。** `/zhongde-attendance` 为规范入口，`/teaching` 保留完整兼容别名。工具菜单、聊天动作、教学工作流、周历、变更通知、身份页跳转已迁到新地址。全部现有功能继续复用原组件与服务，详见 `zhongde-feature-migration.md` 的逐项对照。
7. **全站主要工作区视觉。** 使用 MotionSites 方向统一工作区底色、光线、边框、标题和焦点，保留语义状态色。沿用本地校园素材；无新增远程字体/视频/动画库。校园助手、课表、考勤、校园墙、食堂、项目、仪器、学习、账号、反馈、管理后台均做桌面/手机检查。账号和项目在真实工作区壳内复查，不以脱离布局的单组件截图代替。
8. **无需真实凭据的演示。** `/zhongde-demo` 仅开发环境可用，模拟教师A/B和辅导员，全部合成数据；不创建登录账户，不调用后端，不写持久存储。生产构建移除演示路由与数据。

## 验证证据

- 前端完整测试 **1379/1379**，`npm run check`、Vite生产构建通过。
- Python合成测试 **10/10**：重复、转班、未注册名单、越权、同名标签、未审核班级变化、跨行HTML、未知格式拒绝及重叠不自动选课。
- 后端教学与安全相关测试 **180 项通过、16 项按条件跳过、失败0**，打包通过；精确总数见 `.local/qa/backend-test-summary.json`。专用MySQL/容量/人工预览测试按环境条件跳过，不冒充运行。
- `TeachingIntakeHttpTest` 使用真实JWT拦截器、Spring MVC控制器、事务代理和独立H2：未授权401、非管理员/跨校403、跨教师拒绝、未注册名单、导入幂等、转班后未来名单退出、重复批次回滚、工号冲突、缺时间/选课拒绝、正式课次冲突回滚。
- 真实原件经同一接口写入独立文件H2，并重复导入验证。私有位置见 `.local/private/runtime/receipt.json`；原件和两个数据库均被Git忽略、限制本机访问。真实候选保持170 pending，正式发布0、已核验真实教师账号0。
- 浏览器→本机HTTP→Spring MVC测试Servlet→真实应用服务→H2：教师页面保存“按时”后回读数据库；跨教师/跨校均拒绝。证据 `.local/qa/backend-browser.json`。
- 管理员浏览器逐人选择、填写合成核验信息并发布；数据库状态为PUBLISHED，另一合成教师只能看到其新课次。证据 `.local/qa/admin-browser.json`。
- 11页×桌面1440×1000/手机390×844，共22视图：无横向溢出、无页面JS异常、键盘焦点可达、reduced-motion下无持续动画、合成夹具真实API请求0。证据 `.local/qa/logged/report.json` 和同目录截图。未进行人工屏幕阅读器朗读验收；保留语义标签、输入label、ARIA状态与可见焦点。
- 旧入口兼容及全部前端跳转测试通过。私有数据库 `/@fs` 访问403，普通路径返回SPA HTML而非数据库。

说明：端到端HTTP使用本机测试Servlet适配器，鉴权/业务/事务未mock；登录会话存活查询是合成测试夹具，凭据仅在进程内存。不是完整生产Spring Boot启动验收，也不是MySQL生产验收。曾尝试后端全套时，无关的MerchantGalleryTest导致本机原生JVM退出134；之后启用headless运行教学与安全相关套件并成功打包，不声称整个仓库后端全套通过。

## 本地继续运行

前端引用原项目已安装依赖，只写隔离目录的缓存与输出。当前保留的前端只监听本机：

```sh
cd /Users/zhangweiqi/Documents/Codex/2026-11-03/task/campus-ai-attendance/campus-ai-web
node node_modules/vite/bin/vite.js --configLoader runner --host 127.0.0.1 --port 5187 --strictPort --mode localqa
```

演示 `http://127.0.0.1:5187/zhongde-demo`；完整合成工作区 `http://127.0.0.1:5187/design-review.html?page=teaching&view=TEACHER`。这些不是持久账号。点名HTTP验收服务在交付前关闭，内存测试会话随之销毁。

```sh
# 仓库根目录：原件重复导入、最小化应用导出
/Users/zhangweiqi/.cache/codex-runtimes/codex-primary-runtime/dependencies/python/bin/python3 tools/zhongde/import_local.py --sources .local/private/sources --db .local/private/zhongde.sqlite3
python3 tools/zhongde/export_intake.py
python3 -m unittest discover -s tools/zhongde -v
# 前端运行时，合成全站视觉检查
node tools/zhongde/qa_logged_pages.cjs
```

后端测试需用本机已有Mockito agent（避免自附加限制）：

```sh
cd campus-ai-server
mvn -o '-Dtest=Teaching*Test,SecurityHttpBoundaryTest' '-DargLine=-Djava.awt.headless=true -javaagent:/Users/zhangweiqi/mvn_repo/org/mockito/mockito-core/5.23.0/mockito-core-5.23.0.jar' package
# 可选：将真实最小化资料写入一个全新的私有文件H2，不发布
ZHONGDE_PRIVATE_INTAKE=true mvn -o '-Dtest=TeachingIntakeHttpTest#privateOriginalsEnterIsolatedApplicationDatabase' '-DargLine=-Djava.awt.headless=true -javaagent:/Users/zhangweiqi/mvn_repo/org/mockito/mockito-core/5.23.0/mockito-core-5.23.0.jar' test
# 可选：纯合成HTTP预览，明确禁止同时载入真实数据，最多运行12分钟
ZHONGDE_PREVIEW=true mvn -o '-Dtest=TeachingIntakeHttpTest#syntheticLoopbackPreview' '-DargLine=-Djava.awt.headless=true -javaagent:/Users/zhangweiqi/mvn_repo/org/mockito/mockito-core/5.23.0/mockito-core-5.23.0.jar' test
```

预览启动后从仓库根运行 `node tools/zhongde/qa_teacher_browser.cjs` 与 `node tools/zhongde/qa_admin_browser.cjs`。数据在同一进程内供两个检查使用，不应重复发布同一已发布候选。

## 未完成的软件/环境工作（与现实数据缺口分开）

- 未合并回原仓库，未提交、推送或部署，均遵守本次范围。补丁已提供供审阅。
- 未在MySQL运行该新迁移，也未启用完整Spring Boot生产配置；当前验证为同一应用服务的独立H2运行库。上线前应在授权的隔离MySQL上跑迁移和完整部署验收。
- 最终全仓复跑已完成：968项通过、19项条件跳过、失败0、错误0。下方最终复核替代前述历史失败状态。
- 未创建真实持久凭据、邀请或外发通知；真实身份核验后若需要创建访问凭据，须先报告父线程并等待确认。

## 原始数据仍待确认

- 教师唯一工号/身份与每条任课候选的对应关系；39个原始标签不能当成39个已识别个人，同名或多教师标签需人工拆分/核验。
- 体育与其他分组/选课的逐人关系。583对重叠候选不是583个正式冲突。
- 学期第1周周一日期、节次钟点、调课/补课规则。
- 已转班学生的目的班和生效日期；当前保持NULL，不编造。

软件已能接收核验结果并发布正式课次，以上缺口只阻止真实候选发布，不阻止实现或合成验收。全部真实候选仍pending，没有将合成审核结果写到真实运行库。

## 最终复核与演示身份切换

全仓987项：968通过、19按条件跳过、失败0、错误0，共169个套件。初次 MerchantGalleryTest 崩溃的 macOS 诊断栈是 RegisterApplication → JRSAppKitAWT → NSApplicationAWT，信号 SIGABRT、退出134。现有 JDK 17.0.20.1 加 `-Djava.awt.headless=true` 后不再崩溃；沙箱内随后遇到回环套接字和 sysctl 限制，获准执行本机测试后全仓通过。未安装软件、未修改系统配置。证据：`.local/qa/backend-whole-final.log`、`backend-whole-summary.json`。19项条件跳过不能当作已执行。

本机 `http://127.0.0.1:5187/zhongde-demo` 已重新确认HTTP 200。“模拟身份”下拉可选教师A、教师B、辅导员；教师只见自己的合成课次，辅导员可切换两班且点名只读。无密码或持久会话，刷新重置演示。

完整教师工作区：`http://127.0.0.1:5187/design-review.html?page=teaching&view=TEACHER`；辅导员将view改为COUNSELOR。管理员视觉演示：`http://127.0.0.1:5187/design-review.html?page=workspace&qaRoute=/admin&teachingAdmin=1`。均为合成夹具，不授予真实权限；实际接口的合成验收运行方法见上文。

交付截图 `zhongde-synthetic-preview.png` 仅包含模拟学生编号，不包含真实名单。
