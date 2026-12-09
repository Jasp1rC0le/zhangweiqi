# 课表日期切换验收

模式：full。范围：`UnifiedWeekCalendar.vue`、`VisualTimetable.vue`、`unifiedTimetable.js` 的日期、周次、读取状态与空周。Vue 3，沿用组件原生 CSS 与现有主题变量，没有新增动效依赖。

## 切换方案

- 同周：复用已验证数据，移动日期选中背景，不重读接口。本周按钮也复用当前已加载周。
- 跨周：旧课程、旧周标题和旧选中日期一起保留。新响应通过校验后一次更新；不卸载整张课表。
- 等待：工具栏内显示读取标记，课程区只进行 140 ms 透明度过渡，不插入导致布局变化的提示段落。
- 连点：周次按钮保持可操作，取消旧请求，最后一次意图生效；旧响应无法覆盖新结果。
- 空周：保留日期栏和学校节次轨道。晚课不会因常规周高度不足被删掉。
- 出错：暂时失败保留原日期的数据并提示；账号、身份、班级变化或权限拒绝立即清除旧范围。读取中不开放点名、复制与导出。

## 覆盖记录

| 类别 | 实际检查的证据 | 结果 |
| --- | --- | --- |
| Typography | 周区间、日期标签、节次的组件 CSS；保留 tabular-nums | 无新增排版问题；手机渲染未验证 |
| Surfaces | 空周、有课周、晚课的轨道计算；组件状态测试 | 按学校作息保留轨道，空周不替换为短文字面板 |
| Animations | 日期指示器 transform、课程 opacity、按钮按压、减弱动态效果规则 | 可中断的短 CSS 过渡；移除整张课表重复入场 |
| Icons | 原周次箭头、焦点样式、44 px 触控区域 | 保留原图标系统与键盘入口 |
| Performance | 同周跳转、本周复用、跨周取消、无重挂载的状态测试 | 同周零新增课表读取；迟到响应不覆盖 |

## 修改记录

| Severity | Location | Before | After | Why |
| --- | --- | --- | --- | --- |
| HIGH | `campus-ai-web/src/utils/unifiedTimetable.js:174`；`campus-ai-web/src/components/UnifiedWeekCalendar.vue:88` | 改周先清空内容，标题先切到尚未返回的新周 | 同一授权范围保留旧周；标题、选中日期和数据对应；范围变化仍清空 | 保持上下文，避免空白与错误日期暗示 |
| MEDIUM | `campus-ai-web/src/components/UnifiedWeekCalendar.vue:56` | 同周日期、本周按钮重复重读；等待时周次按钮不可点 | 复用当前周；跨周连续点按取消旧读取并采用最新结果 | 及时反馈，避免网络延迟叠加 |
| MEDIUM | `campus-ai-web/src/components/UnifiedWeekCalendar.vue:303`；`campus-ai-web/src/components/VisualTimetable.vue:23` | 刷新文字插入正文；整张课表每次入场；日期背景跳变 | 原位状态标记、140 ms 透明度、160 ms 日期背景位移；显式静态选中态与 reduced-motion | 动效克制、布局稳定、可中断，反馈不只依赖动画 |
| MEDIUM | `campus-ai-web/src/components/VisualTimetable.vue:10` | 空周移除日期栏，轨道随课程最高节次变化 | 保留学校节次与日期栏，空状态放在网格内；过期详情关闭 | 减少空周和晚课切换时的高度跳变，防止旧课程详情残留 |

## 考虑但未采用

| Location | Candidate | Rejected because |
| --- | --- | --- |
| 周切换 | 整页左右滑动、模糊或逐卡片错峰 | 高频操作会反复吸引注意，且增加绘制与等待 |
| 数据层 | 长时间缓存其他周、自动预取多个周 | 考勤与授权可变化，本次先消除多余读取，不引入旧权限数据缓存 |
| 等待态 | 人为添加最短加载时间以保证动画播完 | 增加真实等待，快响应应立即显示 |

## 验证与边界

- `npm test`：1433 通过，0 失败；新增真实编译组件状态测试和数据资源乱序/隔离测试。
- `npm run check`：ESLint、Oxlint 通过。
- `npm run build -- --outDir <private-runtime>/web --emptyOutDir`：生产构建通过。
- 普通、空周、晚课、同周跳转、快速跨周、乱序返回、离线、拒绝授权、换账号等状态由组件或数据层测试覆盖。
- 浏览器渲染和 10% 速度动效检查：**Not verified**。本次浏览器工具连接超时；没有据此宣称手机视觉验收完成。
- Verdict：源码与状态检查 **Approve**；未验证项为手机/桌面实际渲染和慢速动效回放。公网版本与功能回执保存在本次私有发布目录，单独核对。
- 2026-11-04 15:21 CST 发布 `timetable-motion-ocr-20261104-v1`。真实 Caddy HTTPS 验证 149 个构建资源字节一致；独立公网学生账号读取第 9、16、17 周及返回第 9 周均与已导入内容一致。
