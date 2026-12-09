# 中德考勤功能迁移对照

规范入口为 `/zhongde-attendance`。旧 `/teaching` 是同一路由的兼容别名，保留 query/hash 与登录守卫，不复制业务实现。导航工具、聊天动作、自然语言教学工作流、统一周历、变更通知及身份页的考勤跳转均已改为规范地址。

| 现有功能 | 新入口中的实现 | 核验方式 |
| --- | --- | --- |
| 学生本人课程与考勤 | TeachingView 的 STUDENT 视图、TeachingService.scope | 既有前后端权限测试 |
| 教师本人任课名单、未注册学生 | TeachingView、TeachingService.detail/Page | JWT HTTP 测试与浏览器真实保存回读 |
| 逐人点名、按页保存、批量草稿、撤销、完成全课 | TeachingView、rollCallPageDraft、TeachingService.mark/Page | 完整前端套件及教学服务测试 |
| 更正原因、并发版本、保存结果重读 | 同一保存接口与修订号机制 | 既有冲突/重试/审计测试 |
| 日期、课程筛选、分页、搜索学生 | TeachingView、TeachingScopePicker、TeachingRosterPicker | 既有分页/范围测试；合成桌面/手机验收 |
| 考勤汇总、分布、待点名、缺勤人数 | AttendanceCockpit、AttendanceDistribution | 原组件复用与视觉验收 |
| 辅导员班级、书记学院范围 | TeachingService grants/scopes | TeachingServiceTest 与身份工作流测试 |
| 课程变更通知、已读和回到原课表 | TeachingChangeNotices、lessonChangeNotices、calendarReturnContext | 通知跳转及返回上下文测试 |
| 逐课审计与保留期限 | TeachingAuditPanel | 既有审计与分页测试 |
| 课表及考勤证据导出 | ScheduleExportPanel、TeachingGovernancePanel | 既有导出/授权/过期证据测试 |
| 管理员班级、课程、账号关联与明确选课 | AdminTeachingPanel | 既有控制器/身份/花名册测试 |
| 退课、恢复选课、离校、复学 | TeachingWithdrawalPanel、TeachingLifecyclePanel | 既有生命周期与重新选课测试 |
| 整班/选课模式复核 | TeachingCourseModePanel | 既有模式审核测试 |
| 正式调课、取消、恢复及通知 | TeachingLessonChangesPanel | 既有调课与通知测试 |
| 教学负责范围转交/撤销 | TeachingResponsibilityPanel | 既有责任移交测试 |
| 管理操作历史 | TeachingAdministrativeAuditPanel | 既有管理审计测试 |
| 新增中德资料导入、核验、发布 | TeachingIntakePanel → TeachingIntakeController/Service | H2/JWT/事务测试及管理员浏览器发布流程 |

账号页保留身份申请和安全设置；管理后台保留管理组件入口。它们不是另建的一套考勤数据。主考勤工作流全部在中德入口复用原实现，未删除历史功能。私人课表仍位于课表页，个人导入不冒充学校正式教学。

新导入链路不按姓名授予权限：管理员先审核教学身份，再提供独立工号核验记录、明确时间与逐人选课关系。发布调用原 `TeachingService.createRosterCourse`，因此点名、审计、分页、角色范围均走既有服务。体育/并行候选不自动整班选课；时间或选课未核验不能发布。已确认课次中教师或学生发生重叠时拒绝并回滚。

## 本次新增路径

学籍核验申请、管理员绑定及体育选班在同一中德考勤入口，由 TeachingSelectionPanel / TeachingSelectionService 提供。管理员通过 TeachingIntakePanel 开放体育选班、确认合班、发布及补入已选学生。所有发布和补入都复用正式课程名单，补入只影响未来课次。生产不包含开发模拟及设计审查入口。
