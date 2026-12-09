---
name: "Campthink"
description: "当前暖色日光系统：淡黄纸面、暖白阅读面、棕灰正文与真实校园任务；2026-11-06 源码合并，历史另存。"
colors:
  warm-paper: "#f5efdf"
  warm-face: "#fffdf7"
  warm-recess: "#eee5d2"
  warm-line: "#dcd1bc"
  warm-ink: "#36342d"
  warm-muted: "#70695c"
  warm-accent: "#89602d"
  warm-selected: "#eddbb3"
  cinema-nav: "#eee5d5"
  cinema-paper-field: "#f0e7d6"
  cinema-muted: "#706b5f"
  cinema-line: "#8c7e68"
  cinema-accent-hover: "#6c461c"
  cinema-accent-soft: "#f0dfba"
  cinema-night: "#f1e8d7"
  cinema-night-panel: "#e9dcc2"
  cinema-night-ink: "#3d3528"
  cinema-night-muted: "#675e4e"
  cinema-sand: "#e7c78e"
  cinema-on-sand: "#48371f"
  cinema-success: "#28614c"
  cinema-success-soft: "#dce9df"
  cinema-warning: "#80500b"
  cinema-warning-soft: "#eee0c6"
  cinema-danger: "#9b3543"
  cinema-danger-soft: "#f1dcda"
  attendance-success: "#176449"
  attendance-success-soft: "#e7f3ec"
  attendance-warning: "#855200"
  attendance-warning-soft: "#fbf1df"
  attendance-danger: "#aa3043"
  attendance-danger-soft: "#fbecef"
  leave-surface: "#e9e6df"
  leave-text: "#62615a"
  leave-control: "#dfddd5"
  leave-selected: "#cfcdc4"
typography:
  home-display:
    fontFamily: "-apple-system, BlinkMacSystemFont, 'SF Pro Display', 'SF Pro Text', 'Helvetica Neue', 'PingFang SC', sans-serif"
    fontSize: "clamp(60px, 5.7vw, 86px)"
    fontWeight: 600
    lineHeight: 1.12
    letterSpacing: "-0.035em"
  home-display-mobile:
    fontFamily: "-apple-system, BlinkMacSystemFont, 'SF Pro Display', 'SF Pro Text', 'Helvetica Neue', 'PingFang SC', sans-serif"
    fontSize: "clamp(38px, 10.3vw, 48px)"
    fontWeight: 600
    lineHeight: 1.14
  title:
    fontFamily: "-apple-system, BlinkMacSystemFont, 'PingFang SC', 'Microsoft YaHei', sans-serif"
    fontSize: "clamp(26px, 2.8vw, 34px)"
    fontWeight: 650
    lineHeight: 1.25
    letterSpacing: "-0.035em"
  body:
    fontFamily: "-apple-system, BlinkMacSystemFont, 'PingFang SC', 'Microsoft YaHei', sans-serif"
    fontSize: "16px"
    lineHeight: 1.6
  answer:
    fontFamily: "-apple-system, BlinkMacSystemFont, 'Segoe UI', 'PingFang SC', 'Microsoft YaHei', sans-serif"
    fontSize: "16px"
    lineHeight: 1.85
  label:
    fontSize: "14px"
    fontWeight: 500
  metric:
    fontSize: "clamp(32px, 4vw, 47px)"
    fontWeight: 450
    lineHeight: 1.15
    letterSpacing: "-0.04em"
rounded:
  status: "7px"
  control-compact: "10px"
  control: "12px"
  field: "14px"
  surface-sm: "16px"
  list-item: "18px"
  surface-md: "20px"
  picker: "22px"
  surface-lg: "24px"
  home-cta: "999px"
spacing:
  tight: "6px"
  inline: "8px"
  action: "10px"
  field: "12px"
  compact-inset: "14px"
  surface-inset: "16px"
  claim-inset: "18px"
  section-inset: "20px"
  panel-inset: "24px"
  home-gutter: "clamp(24px, 4.5vw, 72px)"
components:
  button-primary:
    textColor: "#fffdf6"
    typography: "{typography.label}"
    rounded: "{rounded.control}"
    padding: "9px 13px"
  button-secondary:
    textColor: "#564d39"
    typography: "{typography.label}"
    rounded: "{rounded.control}"
    padding: "9px 13px"
  evidence-input:
    backgroundColor: "{colors.warm-face}"
    textColor: "{colors.warm-ink}"
    rounded: "{rounded.control-compact}"
    padding: "0.6rem"
    width: "100%"
  analytics-nav:
    backgroundColor: "{colors.warm-recess}"
    rounded: "{rounded.surface-sm}"
    padding: "4px"
  analytics-nav-button:
    textColor: "{colors.warm-ink}"
    rounded: "{rounded.control}"
    padding: "10px 6px"
  status-approved:
    backgroundColor: "{colors.attendance-success-soft}"
    textColor: "{colors.attendance-success}"
    rounded: "{rounded.status}"
    padding: "4px 8px"
  claim-card:
    backgroundColor: "{colors.warm-face}"
    textColor: "{colors.warm-ink}"
    rounded: "{rounded.surface-sm}"
    padding: "{spacing.claim-inset}"
  approved-leave-row:
    backgroundColor: "{colors.leave-surface}"
    textColor: "{colors.leave-text}"
    rounded: "{rounded.field}"
  class-trend-row:
    rounded: "17px"
    padding: "16px 20px"
    width: "100%"
  home-cta:
    textColor: "#4a371c"
    rounded: "{rounded.home-cta}"
    padding: "12px 22px 12px 26px"
---

# Design System: Campthink

## 2026-12-09 三暖色 Apple 材质与驾驶舱统计端

保留三个暖色功能区配色（AI 助手藕荷暖白、课表暖沙焦糖棕、考勤与统计淡丁香紫），默认与账户页维持瓷白墨蓝。移除 `page-palettes.css` 与 `surface-lighting.css` 中写死的顶部纯白内阴影和双色渐变，避免深色模式下的塑料白边与生硬 3D 感；侧栏选中项保持纯白浮起行，主按钮与日历选中日统一为纯色强调填充加柔和环境影（`campthink-system.css`）。

统计端（书记、辅导员）按驾驶舱结构排布：范围与时间分段器（近 7 天、近 30 天、本学期、自定义）→ 口径说明 → 五张可点击 KPI 卡片（旷课率、到课率、迟到早退、请假、点名完成，点击直接跳转对应状态的真实点名名单）→ 可点击的已点名状态构成与旷课率走势 → 各班旷课率对比条形图与旷课课时预警 → 课次、学生、教师明细。全站统一用“旷课”称呼 ABSENT 状态。


## 2026-11-19 界面配色和立体材质

工作区采用瓷白阅读面、浅雾蓝底和墨蓝正文。助手、任课点名和签到用蓝色，课表用暗玫瑰色，辅导员用暖铜色，书记统计与管理入口用蓝紫色。单日课表、整周课表和课次详情沿用原有课程配色和卡片样式。到课、保存和审批结果用文字、图标与状态色表达。聊天考勤结果、请假表单和名单的主要阅读面采用中性色。

工作面的层次来自亮上沿、接触阴影和柔和投影。任课点名和签到的墨蓝标题区与白色操作面形成层次，选中的签到方式使用内阴影、单选指示和明确的边框。介绍页的宽倒角、蓝钢反光、暖铜边光和底座落影来自同一个立体模型。浏览器无法绘制 WebGL 时加载用同一模型渲染的静态 WebP。点名演示按需加载。

现行界面令牌见 `campus-ai-web/src/styles/page-palettes.css` 和 `campus-ai-web/src/styles/landing-cinematic.css`。下文记录此前的暖色设计。

## Overview

**Creative North Star: "Campthink · 暖色日光工作区"**

淡黄色纸面、暖白阅读面和棕灰文字组成全站连续的日光环境。艺术电影感来自克制的明暗、真实内容的编排、柔和接触阴影与保留的品牌立体几何；用户明确不要奢华表达。系统字体沿用用户既定选择，不为本次换色新增字体或图片依赖。

公开介绍、聊天、课表及不同教学角色共享这一材料体系。角色决定可见任务和数据范围，不决定页面色调；课程颜色、考勤语义色与既有蓝色品牌标志保留各自用途。任务直接可见，说明按需展开，真实权限、错误、核验依据和保存状态保持明确。

**当前权威（2026-11-06）**：这是用户已授权的全站配色 MERGE/REFRESH，取代旧深蓝候选及历史分域配色约束。业务权限、真实数据与既定系统字体继续保留。`campus-ai-web/src/main.js` 最后导入 `warm-unified.css`；它与 `campus-cinema.css` 的实际层叠结果拥有当前色彩权威。`attendance-material.css`、`attendance-studio.css` 和组件样式提供具体几何及状态。正文末尾的完整旧文是历史快照，原文中的“当前”、frontmatter、ship 和上线声明只指其原批次。

本次核对还包括 `TeachingAnalyticsPanel.vue`、`TeachingSelectionPanel.vue`、`CollegeWeekAgenda.vue`、`LandingDepthScene.vue`、`TeachingView.vue`、`TeachingAdminWorkbenchView.vue`、`chat-viewport.css`、`cinema-controls.css`、`control-motion.css` 和 `landing-depth.css`。色值与形状按有效覆盖记录，未将被覆盖的深蓝默认值登记为当前规则。

**Key Characteristics:**

- 淡黄纸面、暖白阅读面、棕灰正文，角色切换不换肤。
- 柔和定向阴影和轻微渐变，保留品牌静态景深。
- 系统字体与等宽数字，首屏一个标题和直接任务。
- 44px 操作目标；窄屏重排、减少动态效果和真实状态反馈。

### 证据与本批状态

- 核对父任务提供的原生 MySQL 合成三角色流程与当前组件源码；没有把合成账号或学校示例视为真实用户验收。
- `../frontend-full-final.log`：1,579 项通过。`../review-matrix.json`：73 项响应式检查；`../touch-acceptance.json`：30 项 Chromium / WebKit 触控检查；`../site-final.json`：10 项站点检查；`../unified-acceptance.json`：7 项统一流程检查。文档代理读取记录，没有重跑应用测试。
- `../review.md` 的初审为 fix。F1–F4 已修正：暖色正常混合章节栏及收尾强调、四列趋势动作、无多余外框的审核区、标题下方学期信息。父任务随后确认同一 reviewer 已复核 F1–F4 通过；此记录处理 F5 文档同步，最终 ship 仍待文档纳入后确认。
- 当前尚无本批生产部署回执，不声明上线或最终 ship。物理设备键盘、iOS / 微信输入体验和真实学校用户流程未测试；模拟可见视口不代替这些验收。

## Colors

当前色板以暖纸和深棕灰形成可读层次。frontmatter 是原始颜色的唯一规范值；sidecar 的八级 OKLCH 色阶仅供面板展示，不是新增 CSS 令牌。

### Primary

- **暖棕动作**（`warm-accent`）：共享操作、选中状态、焦点及趋势链接；深一阶使用 `cinema-accent-hover`。工作区主要按钮以暖棕渐变形成压感，公开首页主要按钮为浅砂色渐变，具体值保留在 sidecar。
- **浅砂与选中面**（`cinema-sand`、`cinema-on-sand`、`warm-selected`、`cinema-accent-soft`）：浅底按钮、选中背景和用户消息。它们不替代考勤状态色。

### Secondary

- **正常绿、待核对琥珀、异常红**（`cinema-success` / `warning` / `danger` 及其 soft）：共享业务状态。考勤请求使用 `attendance-*` 的对应状态值；批准、待审、拒绝始终带文字。
- **获批请假灰**（`leave-surface`、`leave-text`、`leave-control`、`leave-selected`）：已获批记录及不可操作的五个点名按钮。选中请假仍可辨认，禁止靠降低整体透明度掩盖状态。

### Neutral

- **淡黄纸面**（`warm-paper`）、**暖白面**（`warm-face`）和**凹入底层**（`warm-recess`）：页面、阅读与选择容器。
- **棕灰正文**（`warm-ink`）、**暖灰说明**（`warm-muted`）和**柔和分隔**（`warm-line`）：共享层级；导航用 `cinema-nav`。原组件仍直接消费 `cinema-muted` 与 `cinema-line`，不要把相近值误记为同一个令牌。
- **浅暖兼容面**（`cinema-night` / `night-panel` / `night-ink` / `night-muted`）：历史变量名保留兼容性，值已经是暖浅色。字段用 `cinema-paper-field`；`ct-*`、`assistant-*`、`home-*`、`auth-*` 通过源码映射消费这些暖色。

**The One Warm World Rule.** 页面底色、导航和读取面使用当前暖色令牌；历史 night、blue 命名不授权恢复深蓝页面。

**The Status Has Meaning Rule.** 色彩只辅助已有状态文字；未点名不算缺勤，获批请假是灰色锁定状态，不能当作可改点名项。

## Typography

**Display Font:** 用户已选定的 Apple 系统字体栈，见 `home-display`。
**Body Font:** 本地系统无衬线，中文回退到 PingFang SC / Microsoft YaHei；聊天保留其 Segoe UI 回退栈。

尺寸和空间建立层级，数据使用 `font-variant-numeric: tabular-nums`。不新增 Web Font，不把界面字改成奢华衬线体。

### Hierarchy

- **Display**：公开首页标题消费 `home-display`；767px 以下消费 `home-display-mobile`，359px 以下为 38px。1100px 以下的中等桌面与短视口仍有 64px 局部覆盖。
- **Title**：教学页主标题消费 `title`。管理员标题仍有局部 28–38px 规则；学期信息在标题下方，以普通 13px / 1.5 元信息呈现。
- **Body / Answer**：教学表单与阅读正文采用 `body`；聊天回答采用 `answer`。证据输入保持 16px。
- **Label / Metric**：按钮用 `label`，统计大数字用 `metric`；700px 以下指标为 32px。次级状态与范围通常 12–13px，不能取代正文。

**The Inherited Type Rule.** 沿用用户确认的系统字体。小号统计明细、装饰性眉题与局部紧凑课表文字不升级为全站正文规范。

## Layout

桌面保留持续侧栏和右侧工作面。教学页最大宽度 1240px，内边距 28px 40px 48px；普通表面间距沿用 8 / 12 / 16 / 20 / 24px 节奏。公开首页最大测量宽度 1280px，边距用 `home-gutter`，手机为 22px，359px 以下为 18px。这些布局值不强制取代各功能的有效几何。

- **1440px 检查面**：侧栏及工作面并置，标题和主要任务同时可见；班级趋势行四列为身份、缺勤、请假、趋势动作。动作文字与 SVG 箭头在同一 `inline-flex` 中，不换行。
- **768px 检查面**：仍在 760px 工作区断点以上；名单在 1100px 以下已改为单列，不能把 768px 直接当手机抽屉规则。
- **390px / 320px 检查面**：760px 以下工作面去外圆角、抽屉保留右侧圆角，申请卡与学院日程堆叠。700px 以下筛选单列、趋势行用自适应数字列；360px 以下进一步收紧管理页内边距。四个检查宽度是验证矩阵，不是四个 CSS 断点。
- **触达与滚动**：普通动作、分页、日期触发器至少 44px，直接点名按钮至少 48px；日期字段保留可读日期及独立 44px 触发器。长课程、班级和教师名允许换行。每日趋势明细横向滚动，分页显式显示范围。
- **聊天视口**：760px 以下以测得的可见高度和顶部偏移固定聊天壳；页面背景保持暖纸色，消息内部滚动。键盘出现时收紧输入器留白、隐藏辅助元信息，输入器本身保持可见。

**The Stable Task Rule.** 读取期间保持已显示内容和操作高度；授权范围与新数据成功返回后再提交视图，错误就地说明。

## Elevation & Depth

共享暖白表面采用轻微高光与定向接触阴影，浮层增加扩散距离；不是厚重边框或硬偏移阴影。公开品牌保留原始挤出几何与静态透视，页面表面不跟随指针旋转。按钮按压通过明暗和接触阴影表达，触达区域不随独立 scale 属性缩小。

### Shadow Vocabulary

- **共享表面**（`--warm-shadow`）：`inset 0 1px 0 #fff,0 1px 2px #5e49200a,0 8px 20px -13px #5e492032`。
- **浮层**（`--warm-floating`）：`inset 0 1px 0 #fff,0 3px 6px -2px #5e492014,0 22px 48px -24px #5e492045`。
- **桌面工作面**：`inset 0 1px 0 #ffffffa6,0 12px 36px -28px #5e492030`。
- **暖棕主按钮**：`inset 0 1px 0 #ffffff70,0 1px 2px #62441f20,0 8px 14px -8px #62441f6b`。
- **考勤局部卡面**（`--attendance-shadow`）：`inset 0 1px 0 #ffffff,0 1px 3px #4b433208,0 10px 24px -16px #4b433236`。

共同控件过渡为 180ms、`cubic-bezier(.22,.8,.24,1)`；连续选中背景平移为 340ms、宽高为 300ms。手机侧栏遮罩为 360ms。进度条为 160ms ease-out。品牌入口保留 850ms / 800ms 局部展开；桌面指针只影响镜头 4px / 3px 平移，手机可见状态有 7s / 5px 轻微上下漂移。这些品牌参数不推广到工作控件。

`prefers-reduced-motion: reduce` 关闭共用过渡、选中背景动画、进度条补间及品牌动态；强制颜色使用 Canvas / CanvasText / Highlight，并保留状态和焦点的可见边界。

**The Contact Light Rule.** 阴影描述表面接触、浮层和按压。指针只允许品牌镜头的小幅平移，不驱动透视旋转；减少动态效果时取消位移和过渡。

## Shapes

共享表面以 16–24px 圆角为主，普通控件以 10–12px 为主；日期与选择字段保留 14px、浮层保留 22px，状态标签为 7px。桌面外壳为 24px，手机工作面为 0，侧栏为 `0 22px 22px 0`。统计主平面最后覆盖为 20px。点名模块仍有 26px 的局部来源值，不能据此把全部表面升级为更大的圆角。

边线通常为 1px；字段边界比表面分隔更强。圆形仅服务头像和单图标动作，公开主 CTA 保留胶囊轮廓。审核区本身开放，内部申请卡才拥有边线、暖白面和 16px 圆角。

## Components

### Buttons

主要动作明确，次要动作安静。工作区主按钮用 `linear-gradient(160deg,#a0783f,#805522)` 和暖白文字；次按钮使用浅面渐变。公共首页主动作使用 `linear-gradient(150deg,#f1d9a6,#dfbc79)` 和深棕文字。普通教学按钮为 12px 圆角、9px 13px 内边距；最小高度 44px。焦点为 2–3px 轮廓、3px 偏移。禁用状态保留文案与可识别原因，获批请假使用下述专用灰色规则。

### Chips

批准、待审、拒绝标签使用对应语义前景及浅背景，7px 圆角、4px 8px 内边距、12px / 1.5 文字。它们不是交互按钮，不能承担唯一的状态说明。

### Cards / Containers

暖白面承载实际内容，阴影用于分离层次。班级、课程和申请卡可拥有自身边界；不要在申请卡外重复增加强圆角框。统计数字与常显趋势组成同一平面，细分隔线代替每项数字再套卡片。角色读取中保持工作台完全可见。

### Inputs / Fields

字段保持标签、16px 输入文字、原生表单语义与真实禁用状态。日期和选择控件使用共同可见外壳，触发器与焦点清楚。核验依据绑定单个申请人，提交前 trim 并校验；为空时显示具体错误并聚焦该人的输入框，提交带该申请的修订号。不能用一个全局依据误批另一位申请人。

### Navigation

共享侧栏突出“考勤”，食堂入口归工具；导航色彩不随教师、辅导员、教学秘书或管理员改变。角色及统计选项沿用连续选中背景，未选项保持安静。公开首页章节栏使用正常混合模式、暖浅底、可辨认标记；收尾标题强调与探索入口沿用暖棕。

### 直接点名与获批请假

每位学生直接呈现按时、迟到、旷课、早退、请假五个文字动作；保留当前状态、保存中、已保存、未保存反馈。获批请假行使用专用灰面，五个动作全部禁用且取消阴影和位移，仍显示“请假已获批”。颜色与禁用来自同一真实批准状态，不允许视觉规则绕过授权或并发写入保护。

### 常显授权趋势

班级、课次、学生、教师四种下钻范围共享常显概览与趋势。切换先请求、验证数据，再提交新视图；等待时旧内容保留，查询范围明确。每个班级行只有四个实际网格单元，末格的“趋势”和 SVG 箭头保持同行。未点名和未开课不当缺勤，缺勤率以已点名为分母；缺记录日期断开线段，不补成平滑历史。

### 学院课程日程

多班课程按日期分组，行内保留起止时间、课程、班级、教室、教师和状态；手机重排为时间与课程两列。总量始终可见，超过每页数量时显示当前起止范围并保留分页。个人七日图形课表继续是个人课表；导入只影响个人安排，不授予学籍绑定、选课或考勤权利。

## Do's and Don'ts

### Do:

- **Do** 以本文件当前令牌和最后生效的暖色覆盖为新页面基准，保留历史记录的原日期与验收范围。
- **Do** 让主要操作、日期选择、分页和弹层关闭保持至少 44px 触达；焦点使用可见轮廓。
- **Do** 保留逐人核验依据、真实授权范围、获批请假锁定、请求中和失败反馈。
- **Do** 将趋势与实际筛选范围一起呈现；无记录日期保留缺口，学院列表显示总量及当前分页范围。
- **Do** 用 320、390、768、1440px 检查内容重排、长标签、触达和滚动；尊重减少动态效果与强制颜色设置。

### Don't:

- **Don't** 把历史深蓝背景、蓝色动作或旧分域规则重新作为当前全站令牌；蓝色品牌资产和数据语义色不用于页面换肤。
- **Don't** 增加奢华装饰、编造统计、重复标题、标题上方眉题，或在独立申请卡外再套一层无意义卡框。
- **Don't** 为缩短流程删除权限、核验、错误和未保存状态，也不把个人课表导入当作学籍绑定或教学授权。
- **Don't** 在异步切换时清空趋势、淡掉整个工作台，或把请求发出当作保存成功。
- **Don't** 将源码记录、合成 MySQL / 浏览器检查或历史 ship 写成当前生产部署、真实学校用户或物理 iOS / 微信键盘验收。

**未规范化、未在此修复**：趋势逐日明细仍存在 10px 日期和说明，是已知阅读弱点，不纳入全站文字层级；源码中的旧深蓝默认值及残余旧字号由最终覆盖约束，不作为新页面范例。物理键盘、真实设备帧率、完整无障碍与生产部署没有本批文档证据。用户已明确选择的系统字体属于确认保留项，不列为缺陷。

### 历史设计快照（保留原日期，非当前令牌权威）

以下保留合并前正文，历史措辞与局部交付事实不回写。标题仅下调层级以维持当前八节格式；其中旧配色、旧导航数量、旧分域禁令以及旧“当前”规则，均须按其日期理解，不能覆盖 2026-11-06 当前规范。原文提到的旧 frontmatter 不指上方已更新令牌。

<details>
<summary>展开 2026-10-11 至 2026-11-04 历史记录</summary>

### Design System: Campthink

<!-- Local candidate, 2026-11-04: campus-cinema.css is the candidate authority for shared navy navigation/hero and warm reading surfaces. Earlier published palette records below remain historical. This candidate has not been published and has no native browser acceptance. -->

本地考勤候选使用深蓝灰导航与主视觉、暖灰阅读区和克制的砂金操作色。深浅区域分别保留可读文字，状态色保留含义；不新增图片、字体依赖或常驻动画。新增 cinema token 仅描述当前隔离候选，尚未上线。

统计采用“课次 / 班级 / 个人”与日期、班级筛选，缺勤趋势对无数据保留空值。缺勤率以已点名为分母，未点名、未开课不记缺勤，详细口径折叠。教师激活页沿用相同材质；本人设密前须有独立管理员核验，服务默认关闭。

已完成 token 对比度、组件交互、业务权限和构建检查。原生浏览器工具不可用，手机/桌面像素、实体键盘及读屏验收仍未完成，不能以自动化源码检查替代。

<!-- Source scan: 2026-10-11. Evidence: PRODUCT.md; campus-ai-web/src/App.vue; campus-ai-web/src/main.js; campus-ai-web/src/styles/campthink.css (shared colors 1–11, workspace 133–191, soft surfaces 491–518); workspace-shell.css; readability.css; views/ChatView.vue; views/TimetableView.vue; components/TimetableTeaser.vue; docs/design/timetable-surface.md. This is a source-backed system record, not a browser visual acceptance or shipping verdict. -->
<!-- Chat-only additive scan: 2026-10-12. Evidence: .impeccable/surfaces/chat-assistant.md; campus-ai-web/src/styles/chat-assistant.css; views/ChatView.vue; components/AssistantAvatar.vue; components/CampMark.vue; components/ChatAttachmentPreview.vue. .impeccable/review/chat-assistant/{desktop.jpg,mobile.jpg,user-1280.jpg,mobile-tools.jpg,desktop-empty.jpg} are synthetic development fixtures for review, not shipping raster assets or real user content. This pass inspects source and does not assert browser acceptance. No new shipping raster assets. -->
<!-- Approved scoped merge: 2026-10-13. User selected C / Apple; source authority is the last imported apple-workspace.css over chat-assistant.css and workspace-calm.css in views/ChatView.vue. Current scope is .workspace:is(.chat-focused,.calm-workspace): chat presentation and shared authenticated shell, not every feature layout. Fresh finish disposition ship and supplied acceptance evidence are in .impeccable/review/apple-2026-10-13/finish-review.md and .impeccable/surfaces/chat-assistant.md. Historic acceptance above and below remains dated evidence, not a current whole-product verdict. -->
<!-- Scoped functional-source merge: 2026-10-14, for the Apple pages batch dated 2026-10-13. Final sources: workspace-calm.css and apple-workspace.css; finish/verdict/verification evidence: .impeccable/review/apple-pages-2026-10-13/. Palette and primitive scales unchanged. Existing dated acceptance counts remain history; this merge records current canvas, focus, segmented-control and bounded responsive rules, not a new whole-product acceptance. -->

<!-- Approved public-home merge: 2026-10-14. Final source: campus-ai-web/src/styles/landing-apple.css, imported after landing-polish.css in views/LoginView.vue; scope .landing.apple-home only. Fresh FULL centered finish review: .impeccable/review/apple-home-centered-2026-10-14/finish-review.md (ship). User-reference.png overrides asynchronous option-letter mapping; generated compositions are critique references, not shipping raster. No comp, plate or pixel pass. -->

<!-- Approved public-home scoped refresh: 2026-10-28, documenting the user's 2026-10-27 authorization. Current sources: LoginView.vue landing before Teleport, landing-apple.css, HomeLifeScene.vue. Surface authority: .impeccable/surfaces/homepage-renewal-20261027.md. Supersedes October14 centered/88px-orb composition and its home controls only; app/auth domains remain separate. Source documentation only; current finish disposition is owned by .impeccable/review/homepage-renewal-20261027/finish-review.md. -->

<!-- Approved auth/viewport scoped merge: 2026-10-30, for the user's fullscreen-auth-keyboard-20261028 batch. Sources: LoginView.vue authentication helpers and Teleport only; ChatView.vue visible-viewport hookup; utils/visualViewport.js; styles/auth-fullscreen.css and chat-viewport.css. Earlier dated statements that auth remained unchanged are historical scope boundaries, superseded only by this separately authorized auth/viewport exception. This source documentation is not a fresh finish verdict, physical iOS/WeChat keyboard certification or deployment claim. -->

<!-- Approved voice/admin scoped merge: 2026-10-30. Sources: HoldToTalk.vue and holdToTalk/voiceConsent; AdminView.vue and TeachingIdentityPanel; admin-workbench.css, admin API/workbench helper and AdminBackgroundJobController. Local gesture/preview/consent, identity-module discovery and runtime-state expression only. Finish ship is file-based synthetic evidence, not physical ASR, reminder, production-release or identity-approval certification. -->

<!-- Approved canteen/community scoped merge: 2026-10-31. Sources: CanteenView, AdminCanteenPanel, MerchantPublisher and merchantPublishing; WallView/AdminWallPanel; canteen/wall services and CommunityTextPolicy. Preserve the incumbent Apple work area. Immediate locally checked social publication supersedes prior pre-moderation only for new reviews, wall posts and replies; it does not change identity or knowledge approval. Source documentation and synthetic finish evidence are not a public-release, physical-device or comprehensive-compliance verdict. -->

<!-- Campus-morning source-only merge: 2026-10-31. Sources: CanteenView, MerchantPhotoViewer, merchantCategories, AccountView, SchoolInvoiceInfo, schoolInvoice and workspaceNavigation. Surface: .impeccable/surfaces/campus-morning-20261031.md. Gallery controls, category shortcuts and invoice copy inherit the existing workspace. The 02:40 backend/import receipt keeps frontendChanged=false; Work browser tools remain disabled. No rendered QA, fresh visual ship, physical-device acceptance or new-UI deployment is claimed. No primitive tokens were added. -->

#### Overview

**Creative North Star: "Campthink"**

沿用用户确认的 Campthink 品牌：明亮的阅读面、深色正文、明确动作、柔和圆角和既有彩球。2026-10-27 获准更新的公开首页沿用独立 Apple 覆盖，以珍珠白、深墨色正文、明确蓝色动作、实体彩球、墨黑能力画廊与暖色校园生活形成节奏；这是用户确认的首页品牌扩展。登录弹窗、注册与 Pro 保留各自既有设计边界。登录后的聊天和共享外壳采用用户于 2026-10-13 选定的 C / Apple 方向，以珍珠白、深灰和低饱和灰蓝形成层次。色彩与形状来自当前实现，不另起视觉命名。

桌面工作区保持同一个左侧导航，在右侧内容容器切换页面；手机将内容变为单列并使用抽屉导航。本文件只提取可重复使用的规则；课表的首次导入构图、私有图片、独有配色与尺寸仍归其页面说明。2026-10-11 课表记录取得空态和合成已保存态的桌面/手机两轮截图，审阅结论为fix。首次表单和手机信息区已按结论修改，首次表单通过真实应用DOM复核；该记录的最新手机修改未重复截图，因此不声明课表最终视觉验收通过。

聊天页先作为用户确认的局部试点，2026-10-12 获准扩展到功能工作区。当前 Apple 覆盖以 `apple-workspace.css` 为最终来源，作用域仅为 `.workspace:is(.chat-focused,.calm-workspace)`：聊天采用开放回答、统一几何头像和单行浮动输入框，共享外壳采用同一配色与柔和桌面内框。其他模块的数据、内容语义、布局和交互沿用现有实现；首页不受工作区覆盖，而由下述独立批准范围约束，登录弹窗、注册和 Pro 继续受保护。

后续独立获准的全屏认证以完整窗口呈现品牌和表单，手机将品牌压缩为一行；手机聊天由当前可见视口约束输入区域。以下较早记录中的“登录／注册视觉不变”保留为当时的历史边界，由 2026-10-28 全屏认证／键盘批次的局部授权取代。它不扩展到首页、联系、Pro、角色、法律或产品能力定义。

2026-10-30 的语音与管理操作增量沿用上述工作区视觉，只修正持按目标、转写预览、首次同意记忆、身份审核入口和任务状态表达。录音中不使用会移动持按目标的缩放或内容折叠；暂停、未知、已排队和成功分别表达。它不更新首页、认证面或 Pro，也不把界面复审当成生产启用或真机语音证明。

2026-10-31 的商家与社区增量继续沿用当前工作区：商家图片和文字分区，横图／竖图完整显示；直接录入与批量发布替代主路径的OCR／草稿链，已有高级编辑保留。评价以明确按钮、时间和即时公开状态表达，规则拦截与举报后处理分开。旧的社区先人工审核文案保留为历史边界，仅被本次明确授权的评价／校园墙发布规则取代；身份审核、知识发布、首页和认证面不在此变更中。

##### Approved Apple chat and shared shell — 2026-10-13

- 最终优先级：Apple 覆盖高于下列历史试点与功能扩展记录；frontmatter 的 `assistant-*` 是此作用域当前消费的值，保留的 `ct-*`、`work-*` 是作用域外的既有默认值。
- 桌面外壳：保留 244px 可收起侧栏，外侧留 14px，右侧白色阅读／工作容器使用 24px 曲线；手机取消外留白、内框曲线与内框阴影，继续使用覆盖抽屉。
- 聊天：760px 阅读上限，开放回答，圆形 44px 附件和发送／停止控件，紧凑三列输入器。按钮按下以 140ms 响应缩至 0.96；减少动态效果时取消动画、过渡与缩放。
- 证据：独立 finish review disposition 为 `ship`，覆盖当前聊天及共享外壳；1440、870、390px 开发截图用于审阅。540/540 前端测试、定向 ESLint/Oxlint 与构建通过属于本轮提供的验证记录，文档合并不重复执行。后端、真实认证、模型计费、物理键盘和屏幕阅读器未在本轮重新验收。

##### Historical Apple public-home scope exception — 2026-10-14

- 用户明确授权公开首页扩展，取代早先“首页排除”规则的这一局部范围；最终选择以用户附图为准，不以异步生成文件的 A/B 名称为准。
- 当时来源为最后导入的 `landing-apple.css`，只约束 `.landing.apple-home`。登录弹窗、注册、Pro、角色／管理员发现、路由与后端契约保持原有边界。
- 当时的构图、阅读顺序与 Persuade 模式归 `.impeccable/surfaces/apple-home.md`。居中、小彩球及原生选择器构图已被下述 2026-10-27 首页更新取代；此处验收仅是历史记录。
- 新的 FULL finish review 为 `ship`。本轮提供的 26 项定向／565 项完整前端测试、严格局部 lint 和构建均通过；本次文档合并仅核对既有证据与源码，不重跑应用验证。两轮居中核验与原生图像尺寸差异已披露，真机、物理键盘、屏幕阅读器、FPS 和 10% 动画回放未验。
- 使用示例明确标注非实时；没有新增能力、机构、指标或上线事实。生成图仅作审阅参考，没有新增上线位图。旧 comp gate 失败仍为失败，已披露为被本次代码实现取代。

##### Approved public-home renewal — 2026-10-27; documented 2026-10-28

- 用户授权参考 Nanfu.global、Apple 和九月版本，恢复有视觉主体、功能实物与明暗节奏的公开介绍。它取代 2026-10-14 的居中／88px 彩球规则；不改变登录后应用系统。
- 当前权威为 `.impeccable/surfaces/homepage-renewal-20261027.md`。源码为 `LoginView.vue` 中 Teleport 之前的 landing、最后导入的 `landing-apple.css` 和 `HomeLifeScene.vue`；`home-*` 仅约束 `.landing.apple-home`。
- 实现材料为原有 CSS 动态彩球、原生问答／提纲／代码视觉示意与 SVG 校园工具；保持非实时示例声明，没有新增上线位图或第三方品牌资产。
- 本次仅合并源码设计记录。当前 finish 结论归 `.impeccable/review/homepage-renewal-20261027/finish-review.md`，不把旧 `ship` 或源码提取当作本轮验收。全屏认证、真实键盘与新批次认证改造未记录为已交付。

##### Approved fullscreen authentication and mobile visible viewport — 2026-10-28; documented 2026-10-30

- 用户在首页批次之后独立要求全屏登录、平滑进入退出，并修正所给 iPhone／微信截图中的聊天输入位置。范围仅为认证 Teleport、共享视口几何及手机聊天输入容器；首页批次当时未交付认证的记录继续保留为历史证据。
- `auth-fullscreen.css` 在认证域覆盖旧弹窗几何，保留原品牌／彩球；`chat-viewport.css` 仅为聊天补充输入高度和手机视口所有权。它们不改变联系窗口、Pro、认证载荷、同意／重试／关闭锁、账户角色与审核、管理员发现、私有草稿、路由／API／后端及法律定义。
- 桌面认证保留品牌与表单两栏，手机改为紧凑品牌行与内部滚动表单；手机打开认证后将焦点放在关闭控件，不自动唤起输入键盘。当前键盘几何按可见高度和相对布局的顶部偏移共同更新，原生捏合缩放继续由浏览器处理。
- 本次只合并源码文档。父任务提供的当前验证为 1229 项前端 JS 测试、严格检查与构建通过，文档代理未重跑。首次 finish 的 `fix` 保留为历史记录；两项修复后的独立续审为 `ship`，依据为 `.impeccable/review/fullscreen-auth-keyboard-20261028/finish-review-resumed-20261030.md`，只覆盖该认证与手机输入批次。
- 桌面 1440×900／1280×800、手机 390×844／393×852、短视口、顶部偏移、布局缩短及输入高度证据为开发几何夹具。它们不能证明物理 iOS／微信键盘、真实账户提交、动画帧率、屏幕阅读器或部署验收。

##### Historical functional workspace extension — 2026-10-12

- 范围：校园墙、实验与作业、课表、食堂、项目、仪器、协作审阅、意见反馈、个人信息和管理后台。通过同一父工作区路由切换，不改 API、账户角色和权限契约。
- 配色：复用 `assistant-*`；仅在 `.calm-workspace` 内重映射 `ct-*` 和 `work-blue`。评分星级、风险提示、危险操作和课表语义颜色保持独立，不全局改为灰蓝。
- 布局：244px 可收起桌面侧栏；右侧去掉厚外框。页头 80px，手机 68px。通常内容最大 1120px，账户 1040px，所有显式宽度含内边距；桌面边距 40px，1100px 以下 28px，760px 以下 20px。后台桌面模块导航横向滚动，手机保留原生选择器。
- 字体：系统无衬线；主要页标题 28px/600、手机 25px，正文与输入 16px。统计数字也用系统字体。减少装饰性眉题和编号，不删功能说明。
- 形状：普通按钮和输入 12px，导航 10px，面板 16px；不把所有控件做成胶囊。白色面板、1px 浅边线，无厚阴影。手机主要操作至少 44px。
- 动效：侧栏 200ms，右侧进场 180ms 淡入和 4px 位移，退场 120ms 淡出；按键以 160ms 色彩反馈，不漂浮。`prefers-reduced-motion` 在该工作区取消动画和过渡。Pro 位于此作用域之外。
- 验收和已知限制见 `.impeccable/surfaces/workspace-calm.md`；截图使用开发模拟资料，不是生产数据或新校园事实。

##### Four-destination navigation — 2026-10-13

- 主导航固定为「校园助手、校园墙、课表、评分」，聊天和功能页一致；保留新对话、历史搜索和最近对话。
- 页头右侧常驻文字入口「工具」，收纳实验与作业、我的项目、仪器资料、收到的审阅；在这些页面高亮工具入口。助手的附件与模型菜单仍独立位于输入框。
- 左下角账户菜单收纳个人信息、管理后台（仅现有 ADMIN 权限）、提交意见、原 Pro 弹窗和退出。管理员副标题为「账户与管理」，普通用户为「账户与设置」。不改变授权与路由契约。
- 同一个 244px 侧栏在页面切换时保留收起状态。菜单 180ms 淡入/4px 位移，侧栏 200ms；手机遮罩不做模糊。减少动效优先。
- 菜单与账户入口采用已有灰蓝、轻阴影或单层细边框，统一 18–20px 线性图标；工具菜单宽度 300px、窄屏两侧至少 12px。
- 设计参考与本轮证据见 `.impeccable/surfaces/workspace-navigation.md`。本节覆盖旧导航入口数量与跨页重置行为，不影响首页、登录和 Pro。

**Key Characteristics:**

- 品牌页面保留浅色阅读面、明确动作与既有彩球；获准首页以蓝色 CTA、实体彩球、深色能力画廊和暖色生活场景形成节奏。
- 登录后共享外壳采用珍珠白、深灰与低饱和灰蓝。
- 按用途区分柔和内框、控件与圆形聊天动作。
- 固定左侧导航与右侧切页，手机单列与抽屉导航。
- 保留现有彩球与已确认的动画表达。
- 聊天采用无框回答、浅色用户气泡、统一助手头像与单行浮动输入框。
- 全屏认证保留品牌与内部表单滚动，手机聊天以可见视口保留多行输入空间。

#### Colors

既有品牌页面保留纸白和品牌蓝；获准公开首页采用珍珠白、墨黑和暖杏色的章节材料，主要动作为蓝色；当前聊天、共享外壳仍保留各自系统。既有杏色继续用于彩球暖色部分。frontmatter 保留源码的 CSS 色值，并按作用域应用。

sidecar 的八级色阶由这些颜色生成，供面板展示明暗变化；它们不是源码色板或新增 CSS token。

##### Primary

- **Campthink 蓝**（`ct-blue`）：作用域外的既有品牌标点、共享链接与焦点提示；当前首页标题使用 `home-ink`；`.calm-workspace` 内已映射到 `assistant-accent`。
- **工作页蓝**（`work-blue`）：保留既有工作按钮的默认值；已批准的 `.calm-workspace` 内由 `workspace-calm.css` 映射到 `assistant-accent`。
- **浅蓝**（`ct-blue-soft`）：历史首页内容分区及作用域外与蓝色动作相关的浅色表面；当前首页使用独立 `home-*` 材料。
- **助手动作蓝**（`assistant-accent`）：2026-10-15用户获准加强登录后动作层级，应用于主要动作、头像、图标与键盘焦点；**助手深蓝**（`assistant-accent-hover`）用于悬停发送、链接与选中文字。
- **助手浅蓝**（`assistant-soft`）：聊天用户气泡、助手头像底色及聊天／共享外壳的当前导航状态。作用域为登录后的Apple外壳，不覆盖公开首页蓝色动作。
- **正常绿、核对琥珀和异常红**（`assistant-success`／`assistant-warning`／`assistant-danger`）：考勤的按时、待点名/迟到、已记录旷课状态；底色分别使用相应`-soft`值。始终同时显示状态文字和单位，不靠颜色单独判断。绿不用于推断未点名者已经到场。
- **首页动作蓝**（`home-accent`／`home-accent-hover`）：独立公开首页的主要动作、链接、图标与浅底可见焦点；**首页浅蓝**（`home-soft`）用于示例模式的悬停和选中。深色能力区使用浅蓝焦点。
- **认证动作蓝**（`auth-accent`／`auth-accent-hover`）：仅供全屏认证主要提交动作及悬停，值按认证源码独立记录，不将首页胶囊轮廓或工作区交互跨域带入。

##### Tertiary

- **杏色**（`ct-apricot`）：既有首页与登录彩球中的暖色。延续原有装饰，不扩展为数据状态；首页生活章节另有下述局部暖色材料。

- **首页暖纸／生活场景**（`home-life-paper`／`home-life-stage`）：校园生活的并置材料；**生活棕**（`home-life-action`／`home-life-action-hover`）用于该章节主要入口及次级文字入口，不转为应用语义色。

##### Neutral

- **纸白**（`ct-paper`）：作用域外的既有页面底色；`.calm-workspace` 内映射到 `assistant-bg`。
- **暖白**（`ct-white`）：面板、表单、弹窗及次要按钮。
- **深墨**（`ct-ink`）：品牌及现有共享界面的主要文字。
- **柔灰**（`ct-muted`）：现有次级文字；正文按具体阅读组件使用已建立的深色值，不将淡色装饰文字提升为正文规则。
- **浅灰边线**（`ct-line`）：页面、区域与导航的轻分隔。
- **助手珍珠白**（`assistant-bg`）：聊天与共享外壳的外层底色；**助手白面**（`assistant-surface`）用于右侧容器、聊天页头、输入器及新对话按钮。
- **助手浅层**（`assistant-panel`）：来源、附件、建议入口和附件圆形控件；**助手悬停层**（`assistant-hover`）用于共享导航、会话与账户悬停。
- **助手深灰**（`assistant-ink`）与**助手次级灰**（`assistant-muted`）：当前聊天与共享外壳的正文和辅助文字；**助手浅边线**（`assistant-line`）用于聊天页头与次级工具分隔。
- **首页珍珠白**（`home-paper`）与**首页白面**（`home-surface`）：公开首页背景与示例表面；**首页深灰**／**首页次级灰**（`home-ink`／`home-muted`）区分正文与说明，**首页浅边线**（`home-line`）用于示例分隔。
- **首页墨夜**（`home-night`）、**夜间正文**（`home-night-ink`）与**夜间次级灰**（`home-night-muted`）：仅供能力画廊和校园工具区形成深色阅读面。
- **认证白面／字段面**（`auth-surface`／`auth-field`）：全屏认证背景与表单控件；**认证深灰／次级灰**（`auth-ink`／`auth-muted`）用于标题、说明和启用字段占位文字。输入与 Element Plus 选择器的占位色只在认证作用域生效，联系与全局占位规则沿用。**认证品牌浅层**（`auth-brand`）用于手机品牌行。

左栏和工作表单已有偏灰绿的中性色层次，侧栏选中项使用浅蓝底。组件中列出的这些源码值属于各自共享组件，不能据此把整个产品改成另一套主色。

**The Quiet Workspace Scope Rule.** 工作区 Apple 配色和外壳规则只约束 `.workspace:is(.chat-focused,.calm-workspace)`；2026-10-27 另行批准更新的首页系统只约束 `.landing.apple-home`，保留原有彩球动态及独立明暗章节材料。登录弹窗、注册和 Pro 继续保留原有视觉与动画。旧共享组件默认值在 `.calm-workspace` 中受现有映射与覆盖约束，聊天气泡和输入器不推广到其他模块。

#### Typography

**Body Font:** 现有 macOS／中文无衬线回退栈，见 frontmatter 的 `body`。

正文、表单和导航沿用现有系统无衬线栈。层级主要通过尺寸、字重、行距及空间区分。公开首页的 Apple 系统字体由用户明确选定，仅在获准的 `home-display` 范围记录，不建立其他新页面的展示字体规则，也不新增字体资源。

##### Hierarchy

- **Title**：共享工作页标题（30px，行高 1.25，字距 -0.03em）；手机降为 26px。课表自身的标题尺寸不替换这条共享规则。
- **Body**：工作页说明、表单正文和内容（16px，行高 1.7）。已有工作页说明的最大行长为 55ch，按具体内容使用。
- **Label**：桌面导航与常规动作文本（14px）；表单标签保持现有 15px、600 字重。辅助说明使用 14px 和 1.7 行高。
- **Answer / Assistant Body**：聊天回答在桌面与手机均使用 16px、1.85 行高；`answer` 保留原有桌面尺寸记录，`assistant-body` 记录试点字体栈与双端规则。旧手机 14px、1.8 行高不再适用于聊天试点。
- **Assistant Compose / Heading**：聊天输入为 16px、1.7 行高；回答内部标题为 18px、600 字重、1.6 行高。用户消息为 16px、1.75 行高；它与助手正文共同保持可读尺寸。
- **Home Display / Action**：使用源码中的 Apple 系统栈和实色深墨色标题；桌面标题为 `home-display`，1100px 以下为 `clamp(44px, 5.3vw, 64px)`，760px 以下为 `clamp(39px, 10.5vw, 64px)`，行高均为 1.17。主要动作桌面为 `home-action`，手机为 15px；副标题为 18px／1.85，1100px 以下 16px，760px 以下 15px／1.8。示例问题与结果为 14px，模式为 14px，非实时说明为 11px；原生代码示意为 12px／1.9 等宽栈，详情见 sidecar。
- **Auth Input / Heading**：认证输入与提交文字使用 `auth-input`，手机也保持相同输入字号；标题使用 `auth-heading`，手机降为 30px。标签为 14px，说明为 15px／1.7；沿用既有系统栈，不新增字体。选择器由其实际内嵌输入继承认证字号。

桌面阅读尺寸由后加载的可读性样式调整（起于 1024px），不能把前面样式中的更小字号当作桌面当前值。装饰性的微小文字、kicker 和 eyebrow 不纳入可复用文字层级。

聊天试点由独立样式覆盖上述旧阅读密度，使用 `assistant-body` 的系统无衬线栈，不新增字体资源。页头名称为桌面 16px、手机 15px；导航 14px，次级操作 12–13px。这些辅助文字不替代双端正文尺寸。

#### Layout

获准公开首页的独立容器上限为 1400px，边距使用 `home-gutter`，760px 以下为 24px；它不继承工作区侧栏或 pane。桌面采用文案与彩球并置，手机依次阅读标题／动作和完整视觉舞台；深色能力区与暖色生活区保留不同材料。首屏、章节与示例的具体编排由 `.impeccable/surfaces/homepage-renewal-20261027.md` 拥有，不能据此替换任务页布局。

以下两段是作用域外的既有默认记录；当前 `.chat-focused` 与 `.calm-workspace` 采用下文 244px／24px 的 Apple 外壳。既有桌面工作区采用左导航与右内容的两列框架；默认导航列为 254px，宽屏（起于 1500px）为 275px。导航内部可滚动，切换右侧页面时继续保留侧栏。已有“展开工作区”动作可隐藏侧栏，返回后恢复。

作用域外的既有右侧内容放在圆角容器中，工具栏保持在滚动内容之外。默认共享工作页居中，最大宽度为 1120px，桌面内边距为 36px 40px 64px；在 1100px 以下采用 28px 24px 48px，在 760px 以下采用 24px 18px 44px。手机容器占满视口，并取消外框的圆角、边线和外边距。

共享布局中，行内图标与文字间隔为 8px，动作组间隔为 10px，表单行间隔为 18px，表单面板内边距为 24px。动作组允许换行，筛选组可横向滚动。数值是这些现有组件的尺寸，不构成全站强制等距网格。

右侧切页采用短暂淡入和轻微纵向移动；进入 220ms、离开 110ms，工作区出现为 260ms。遵守现有减少动态效果媒体查询。首页、登录和 Pro 的动画保留各自实现，不用右侧切页参数覆盖它们。

当前聊天和共享外壳保留 244px 侧栏，可收起至 0；桌面外侧留白使用 `assistant-desktop-inset`，右侧白色容器使用 `assistant-frame-radius`。聊天回答与输入区最大宽度均为 760px，阅读区桌面左右留 32px。页头为 80px，手机为 68px，包含助手身份与新对话动作。760px 以下取消外侧留白、内框曲线与内框阴影，侧栏为覆盖式抽屉（`min(290px, 84vw)`），阅读区左右留 20px，输入区左右留 12px并考虑底部安全区与可见视口高度。用户消息最大占阅读区的 85%，手机为 92%。

全屏认证独占可见窗口，桌面两栏比例为 `.95fr 1.05fr`，表单宽度上限为 560px；自身无外边距、外框曲线、边线或投影。表单占满可用高度并在内部纵向滚动，长注册不推动外部文档。760px 以下变为品牌行与表单单列，品牌行常态 80px、键盘打开时 60px，隐藏装饰彩球和大文案；表单宽度上限为 480px，并保留安全区内边距。关闭控件始终位于独立上层。

可见视口观察器把高度、相对布局顶部偏移与键盘状态合并到每帧一次的更新，只有几何／状态变化才通知。失焦和宽度变化重建高度基线；捏合缩放时不把缩放几何解释为键盘，也不接管原生缩放。认证与聊天卸载时停止观察器并移除监听、取消待执行帧。认证进出及焦点恢复使用自身生命周期，不借用工作区切页动画。

手机聊天根固定在可见高度与顶部偏移构成的窗口内，不对键盘驱动的根高度／位置更新添加动画；消息区独立滚动。仅在手机聊天路由存在时限制 html／body 文档平移，切到课表等其他页面后作用域自动失效，恢复文档滚动。输入框采用 `flex: 0 0 auto`，使既有实测高度生效；高度至少 44px，最高为 138px 与可见视口四分之一取小值且不低于 44px，超过上限后在输入框内部滚动，不裁掉最后输入行。

**The Visible Viewport Ownership Rule.** 认证与手机聊天分别拥有自身可见视口；高度与顶部偏移必须成对更新，输入框必须遵守实测高度和内部滚动上限，监听与文档滚动约束必须随所属页面释放。合成几何通过不替代物理手机键盘验收。

聊天消息组间距为桌面 32px、手机 28px；头像与回答相隔 14px、手机 10px。聊天消息出现与输入高度变化使用 180ms、侧栏使用 200ms；缓动为 `assistant-ease`，见 sidecar。新对话、页头小动作与发送按钮使用 140ms 色彩及缩放过渡，按下为 0.96；不把按下缩放应用到每个导航行。减少动态效果时取消聊天和功能工作区动画、过渡与按下缩放，并使用即时滚动。仅在读者停留底部时跟随流式回答，上翻后保留阅读位置；“回到最新回答”位于整个输入停靠区上方（`bottom: calc(100% + 12px)`），包含附件预览造成的高度变化。

当前功能页让白色 pane 拥有画布：课表、评分、项目与后台页面根透明，内容面板仍可用白色、细线或语义表面分组。1100px 以下仪器布局改为单块内容，目录成为可横向滚动的条带，目录按钮固定基准宽度 175px；项目下一步区域使用 `repeat(auto-fit, minmax(min(100%, 280px), 1fr))`，文字列最小宽度为 0，按钮允许换行且不超出区域。760px 以下项目目录采用 `minmax(0, 1fr) auto` 的紧凑两列，间距 8px 12px、内边距 16px 20px；标题、项目选择器和空态跨整行，归档过滤与刷新各有位置。

手机历史行把选择和删除分开：`minmax(0, 1fr) 44px` 两列、4px 间距，选择控件高 44px，删除为静态定位的 44px 方形触区。父行在普通、悬停与选中时均透明且无阴影；选中与悬停只由既有 12px 圆角子按钮承载。

#### Elevation & Depth

主要深度来自纸白、暖白与浅色底层之间的色调变化及细边线。工作表单、常规内容面板和导航没有统一的重阴影。弹窗使用扩散阴影；历史首页卡片曾保留轻微上移反馈；当前获准首页的主要动作与开放能力项不沿用该反馈。聊天建议入口只改变浅色背景，不再上移。彩球中的渐变、内阴影和光感属于现有品牌材料，不能把它们误写为全站禁止项。

##### Shadow Vocabulary

- **弹窗**：扩散阴影（`0 25px 90px #25324624`），用于现有联系、会员与删除等对话容器。
- **选中筛选**：轻微分离（`0 2px 6px #2833440c`），仅用于共享工作筛选组中的选中项。
- **复合字段焦点**：外层字段获得一个完整焦点面（`0 0 0 2px var(--ct-blue) inset, 0 0 0 3px #334bdb12`）；内嵌文字输入不重复绘制第二个焦点框。
- **Apple 输入器**：低对比扩散阴影（`0 1px 2px rgb(27 42 60 / 4%), 0 8px 28px rgb(27 42 60 / 5%)`）；该 `assistant-shadow` 已由输入器消费。焦点组合为 `0 0 0 2px var(--assistant-accent), var(--assistant-shadow)`。
- **聊天工具浮层**：两层扩散阴影（`0 4px 8px rgb(27 42 60 / 6%), 0 16px 40px rgb(27 42 60 / 10%)`）；回答、用户气泡与发送按钮保持无阴影。
- **新对话动作**：轻分离（`0 1px 3px rgb(27 42 60 / 4%)`）；**桌面内框**使用单层细线效果（`0 0 0 1px rgb(27 42 60 / 4%)`），手机取消。
- **首页示例停靠面**：扩散阴影（`0 26px 65px -20px #29385540`），用于彩球前景的单个白色示例面；首页背景、主要动作和能力卡外层无阴影。
- **首页彩球**：内光与扩散光（`inset -26px -24px 54px #3453992e, 0 36px 64px -28px #3c4f7d4d`），只属于实体彩球。
- **首页生活应用图形**：下方柔影（`0 26px 40px -16px #5d3c2f38`），仅用于暖色生活场景里的三个倾斜图形。

管理员登录的硬偏移阴影是现有页面的待审实现，未纳入共享阴影词汇。

**The Open Answer Rule.** 聊天回答直接排在白色阅读面，不加回答容器边线、圆角、填充或阴影；来源与附件按各自浅色容器区分层次。

#### Shapes

以下两段保留作用域外的既有默认记录。共享控件圆润（`ct-radius-control`），面板更柔和（`ct-radius-panel`）；当前 `.calm-workspace` 的内容组件仍受其已有覆盖约束，聊天与共享外壳使用下面独立的最终覆盖规则。

作用域外的默认共享按钮与筛选项采用胶囊形（`pill`），表单字段采用独立的柔和圆角（`work-field`），右侧工作框使用已有 22px 曲线。圆形图标和移动端铺满屏幕的容器保留其已有轮廓；当前 Apple 内框为 24px。

当前聊天建议入口、来源区和共享主导航使用 `assistant-radius-md`；输入器使用 `assistant-radius-lg`，手机使用 `assistant-radius-lg-mobile`。共享内框使用 `assistant-frame-radius`，新对话使用 `assistant-control-radius`。用户气泡保留右下角收紧的轮廓（20px 20px 8px 20px）；附件披露与发送／停止均为 44px 圆形，模式选项保留 10px 曲线。页头助手头像为 40px、14px 圆角；回答头像为 36px、13px 圆角，手机为 32px、11px 圆角。360px 以下隐藏页头头像以保留文字空间。既有标志通过内联 SVG 复用，无新增位图。

当前功能页的分段筛选采用 14px 外层（`assistant-control-radius`）与 10px 内项，外层内边距和项间距均为 4px；不套用旧胶囊筛选的轮廓。复合搜索外层为 12px 曲线，内部输入透明；手机历史删除保留原有 8px 曲线和小图标，只扩大独立触区。

获准公开首页的主 CTA 与收尾按钮采用 `home-cta` 胶囊，前景示例与能力预览使用 `home-example` 曲线，示例模式按钮使用 `home-example-mode`。能力入口为 44px 圆形触区，能力卡外层无框；生活场景的三个图形使用 29% 曲线与局部倾斜。不能把这些首页轮廓推广到工作区。

全屏认证的字段与主提交动作采用 `auth-control` 曲线，包装和主动作最小高 50px；外层认证面铺满窗口且无圆角。它们是认证域的独立轮廓，不替换联系或 Pro 容器。

#### Components

以下 Buttons、Chips、Cards / Containers、Inputs / Fields 与 Navigation 保留既有共享组件的默认记录；`.calm-workspace` 的内容组件继续受其已有覆盖约束。当前共享外壳和聊天以本节末尾的 Apple 规则为准；功能页保留原有模块结构，窄屏目录和下一步区域采用 Layout 中已实现的局部规则。

##### Buttons

动作清楚、圆润，沿用现有胶囊工作按钮。

- **Shape:** 胶囊形，使用 `pill`。
- **Primary:** 工作页蓝、白色文字，内边距 11px 20px，图标间隔 8px。
- **Secondary:** 暖白表面、深色文字及细灰绿边线，与主按钮共享轮廓与内边距。
- **Hover / Focus:** 现有工作按钮悬停使用 `brightness(.96)`；键盘焦点为 2px 蓝色外框、3px 偏移。按钮禁用态使用 0.55 不透明度与不可点击光标。
- **Compatibility:** 首页与登录的按钮沿用其既有形状和反馈，不套用工作页按钮改造它们。

##### Chips

轻量的胶囊筛选组，在已有工作页表达选择。

- **Style:** 灰绿组底色，透明默认项；组内留 5px，项内边距 10px 17px。
- **State:** 选中项为暖白底、蓝色文字和轻微阴影；使用 `aria-pressed`。手机内边距为 9px 14px，组可横向滚动。

##### Cards / Containers

内容优先，暖白表面、柔和轮廓和细边线。

- **Corner Style:** 共享面板圆角；右侧工作框保留独立 22px 曲线。
- **Background:** 暖白或页面已有浅色层。
- **Shadow Strategy:** 常规工作表单没有额外阴影；弹窗和选中筛选按 Elevation & Depth 使用。
- **Border:** 1px 的现有灰绿细边线。
- **Internal Padding:** 共享工作表单使用 24px；手机降为 18px。

##### Inputs / Fields

浅色字段，文字保持清楚，焦点只绘制一层。

- **Style:** 共享工作字段使用浅灰绿底、深色文字、1px 边线、14px 圆角和 12px 14px 内边距；正文为 16px。
- **Focus:** 原生工作字段使用外框提示；登录与联系复合字段把焦点放在外层包装，内部输入不重复描边。
- **Error / Disabled:** 工作页错误与状态文本使用现有独立状态面。字段的禁用和错误行为沿用其实际组件，不从课表导入表单推广新的全站状态。

##### Navigation

导航持续在左侧，当前页用浅蓝底和蓝色文字标识，普通悬停为更深一层的灰绿底。导航项高度为 42px、左右内边距 12px，使用共享控件圆角；桌面文字为 14px。图标采用现有 18px 线性 SVG，来自当前导航图标组件。

在 760px 以下，左栏使用已有抽屉与遮罩；桌面保持常驻。右侧页面通过现有内容过渡切换，不能再套一层全页左栏。

##### Apple Chat and Shared Shell

正文居中、身份轻量、工具按需展开；复用当前 Campthink 标志和功能行为。

2026-10-13文字渲染勘误：聊天使用私有Marked实例，为含汉字、以标点结尾的成对双星号提供有限加粗支持；沿用原生代码、转义、表格及链接解析，仍先经过现有DOMPurify和安全链接处理。不是更换主题、字体或Markdown引擎，也不是全CJK方言支持。真实公开问答的桌面/手机模拟证据见 `.impeccable/review/noon-2026-10-13/chat-emphasis-*-final.jpg`；两轮视觉核验已结束，原始HTML行为边界由回归测试另核，不宣称真机或整个聊天流程重新验收。

- **Identity / Navigation:** 同一个 `AssistantAvatar` 用于页头、空态与回答；回答中的 Campthink 身份标签视觉裁切但保留可访问文本。共享侧栏可收起，主导航使用 14px 文字、16px 圆角、10px 14px 内边距和至少 48px 高度；当前项为助手浅灰蓝底、深灰蓝文字，悬停使用 `assistant-hover`。
- **Messages:** 助手回答无框；用户消息使用 `assistant-user-message` 的浅色气泡。来源折叠在回答下方，采用浅层底色与 16px 圆角；复制、重试和反馈为轻量次级动作，手机按钮最小高度为 44px。
- **Composer:** 紧凑三列（`44px minmax(0, 1fr) 44px`）将附件披露、多行文字和发送／停止放在同一行；桌面内边距与列间距均 10px，手机均 8px。白色无边线输入器与阅读区等宽，使用已消费的 `assistant-shadow`。输入正文 16px、1.7 行高、44px 最小高度和 8px 2px 内边距；键盘帮助视觉裁切，并由 `aria-describedby` 连接输入框。发送／停止双端均为 44px 灰蓝圆形按钮；悬停加深，禁用态为浅层背景、次级灰和不透明状态。
- **Secondary Tools:** 附件、模型模式、草稿设置与额度收纳在工具菜单；菜单宽 340px，24px 圆角、12px 内边距，左对齐附件披露并位于其上方 56px，按视口限制宽高并可滚动。模式以 `aria-pressed` 标识选中状态。附件先呈现可编辑的本地文字预览，确认后才加入输入框；发送仍由用户另行触发。
- **Focus / Motion:** 普通独立控件键盘焦点为 2px 助手灰蓝外框、3px 偏移；输入器用外层 2px 焦点阴影与原有扩散阴影组合，内嵌输入不重复描边。搜索包装与滚动组采用下节的单一焦点归属和向内偏移。菜单和消息保持短促淡入与 3px 纵移；小动作的 140ms 按下响应和减少动态效果规则见 Layout 与 sidecar。

##### Fullscreen Authentication and Visible Typing — 2026-10-28 batch

- **Surface / Fields:** 认证 Teleport 使用全屏两栏／手机品牌行，内部表单滚动，字段与提交动作使用 `auth-field`／`auth-submit`。启用的输入和选择器占位文字使用认证次级灰；该局部修复不改变联系字段。标题、输入与动作层级见 Typography。
- **Focus / Retention:** 桌面进入后聚焦当前认证模式首个输入；手机进入后只聚焦关闭按钮并阻止由聚焦引起的文档滚动。保留 Tab 约束、标签页键盘操作、关闭时返回入口焦点、忙碌关闭锁、失败草稿与原有认证行为。手机聚焦输入越出可见区域时仅滚动内部表单；提交动作能与输入同时容纳时才尝试一并露出。
- **Entry / Exit:** Vue 认证生命周期等待进入 520ms、退出 260ms；CSS 容器位移分别为 480ms、240ms，进入从下移 28px 到原位，退出下移 16px。外层与透明度过渡按 sidecar 独立记录，不套用联系窗口的时长。减少动态效果使 Vue 等待为 0，取消此认证过渡与位移。
- **Chat Textarea:** 保留现有多行测高、可见高度上限、超限内部滚动和草稿语义；只在聊天作用域解除继承的 flex 拉伸／压缩，让输入实测高度生效。手机聊天的固定根与独立消息滚动遵守 Layout 中的视口所有权；后续语音、身份或后台工作不由本记录声明已交付。

##### Voice and Administrative Operation State — 2026-10-30

- **Stable Hold / Preview:** `HoldToTalk` 沿用 `assistant-*`、原有麦克风图标与正常／取消语义色。录音目标不随 hover／active 缩放；固定读出区及始终保留的次级动作行避免开始录音时的几何跳动。预览保存定稿与临时文字并在内层滚动，发送仍只取浏览器定稿文字；浏览器未返回临时结果时不伪造文字。
- **Consent / Cancellation:** 首次明确同意后，只在当前浏览器按账号／学校保存版本化布尔选择；无音频、转写正文、凭据或令牌。再次点击语音仅展开待录音控件，持按或键盘手势才启动识别。语音设置可撤销选择；存储不可用／损坏不当作同意。上滑、失焦、页面隐藏、身份／作用域变化及录入上限仍结束本次录入，不自动重启。
- **Identity Review:** 管理后台桌面提供直接“身份审核”模块，手机复用原模块选择器；`/admin?tool=identity-review` 只表达定位意图，仍经过正常管理身份核验。已打开的审核面在切换模块时保留核验说明与忙碌状态，并提供返回入口；既有离开确认、逐项复核与权限边界保留。
- **Task Runtime / Attempts:** 失败任务保留记录和原因，用“已尝试 N 次／自动重试已用尽”表达次数。配置明确启用后才允许手动重新排队；暂停或读取未知均禁用动作，后端在暂停时先拒绝再避免队列写入。启用配置不是执行器心跳，重新入队也不代表成功；失败回执不删除记录或自动重试。手机任务动作沿用至少 44px 高度。

##### Merchant Publication and Community Feedback — 2026-10-31

- **Media / Scan:** 图片、名称／位置与评分各有独立区域；横竖照片使用 `contain` 保留完整内容，并提供完整照片链接。桌面商家列表采用双列扫描，手机单列；继承现有系统字体、暖色评分动作与蓝色管理动作，不增加全局视觉世界或图标家族。
- **Direct Publication:** 主入口为选照片、填名称和位置、明确点击发布；每张照片对应一家，1–10家一次提交。单一已发布食堂可默认，多食堂必须明确归属。照片、资料与可见状态同一事务提交；失败／不确定回执保留填写，不自动重复提交。可选文档整理和详细编辑继续保留原草稿与离开保护。
- **Stable Controls:** 列表刷新保持内容挂载，操作状态在固定工具栏内变化；未保存提示保留固定槽位。星级按钮是非提交动作，只有明确发布才写入。管理资料列和操作组按可用容器换行，单个操作不缩成逐字列；手机重置列基准，触区至少44px，录入字段16px。
- **Immediate Social State:** 已登录同校账户可评价；新安全评价、动态和回复经本地有限规则检查后直接公开，显示时间。普通差评可保留，公开文本不展示账户名。举报与后续隐藏独立于首次发布；历史待审／隐藏内容不批量重新公开。有限规则不等于全面合规认证，不将社区内容自动加入知识库或交给模型。
- **Scope:** 上述立即发布只覆盖社区内容。教学身份仍须核验，知识资料仍按原审核发布；正式教学／名单／任务执行开关的边界不变。源码／合成证据与真实发布、学校权限和物理微信键盘验收分开记录。

##### Merchant Menus and School Invoice — 2026-10-31 morning candidate

- **Photo Access:** 列表以保比例的轻量封面和“查看菜单”按钮进入原生模态查看器；同一家商家的多张菜单仍共用同一评价对象。查看器保留完整图片、页数、上一张／下一张、缩略图选择与新页面放大；加载失败、图片失败及下架回执各有文字反馈。关闭、方向键与可见焦点沿用原生对话框及既有图标，账户／学校切换或卸载时关闭并取消读取。
- **Quick Filters:** 单一食堂不重复显示食堂选择；“全部／吃饭／面食／热锅／小吃／饮品”使用横向可滚动按钮和明确选中态，可与搜索、排序组合。分类来自名称／说明的有限匹配，允许一店多类，不表示学校官方分类、完整菜单或实时供应。该暖色筛选与图片舞台仅属于食堂面，不提升为全站令牌。
- **Invoice Entry:** 工作区工具与账户目录定位到“学校开票”。抬头、税号、财务处来源和核对日期分层显示；桌面并列、窄屏上下排列。复制成功给回执；剪贴板不可用时提供只读文本与全选，读取失败给重试，本校未收录给明确空态。账号／学校切换、页面隐藏及卸载清理复制状态，不将另一学校的数据复用为本校信息。
- **Source / Acceptance:** 控件沿用系统字体、暖色食堂动作及 `assistant-*` 账户语义；候选源码保留至少44px动作高度、16px手动复制字段与减少重复位置文字。数值是本页实现记录，不是新增共享规范。Work浏览器工具禁用，尚无本轮渲染截图、双端几何或视觉ship；生产已导入照片及提供后端API不代表候选界面已部署。策略与待验收状态见 `.impeccable/surfaces/campus-morning-20261031.md`。

##### Compact Ratings, Home and Mobile Auth — 2026-10-31 daytime

用户新授权覆盖前述九点候选的列表密度与当前手机认证转场。保留各域配色、系统字体和原有行为；上线版本`ui-density-20261031-v1`，不借用此前视觉ship。

- **Ratings:** 自适应最小300px栏，间距12px，店铺内边距16px；方形/竖向预览80px在左，横图112px置顶并contain。名称18px、真实均分26px；星级触控44px，极窄容器允许换行。选星只改草稿，保存仍显式；短评默认收纳，展开解除精选长文截断。
- **Home/Copy:** 四个26px图标与主要标签形成入口；来源、时间及非实时同步说明在日程来源披露，设置/产品更新在More。公开首页与认证删重复介绍，不删除示例标识、隐私或授权后果。
- **Auth Motion:** 手机620ms连续曲面揭示与480ms+100ms表单到达、300ms退出；真实请求中的按钮收拢及加载标志与原生ViewTransition 620ms／元素回退520ms的工作台到达衔接。减弱动态效果取消动画，原键盘/焦点/错误恢复语义保留。不使用参考视频的品牌或配色。
- **Admin History:** 首5条紧凑失败记录、完整错误/全部历史按需展开；暂停/未知执行状态仍无重试入口，重试次数不作为完成进度。
- **Evidence:** 独立源码五节复核、1242项最终前端测试、静态/构建及132份公网HTTP指纹通过。新版渲染QA0轮、真机流畅度/CLS未测；用户图片/视频只作参考，没有新增上线位图或视频。范围和回执见 docs/ui-density-2026-10-31.md。

##### Minimal Chat and Connected Motion — 2026-10-31 public acceptance

本批用户新要求取代前述Compact段的聊天日程/More展示与相关动效参数。仅主标题、4个图标入口保留在空态；入口名称由aria/title和辅助文本承担。聚焦手机聊天输入框后无记录只标题、有记录保持消息；不隐藏整个welcome，也不丢其他任务的表单状态。

- **Motion:** 手机认证620ms整屏translate3d到达、300ms退出；成功工作台原生新内容到达620ms（既有容器几何组780ms）/元素回退480ms；功能面板280ms到达和160ms退出；公共根页面300ms/160ms，手机16px横移只在no-preference生效。减少动态效果、离场inert及导航失败恢复保持。它们是源参数，不是设备帧率认证。
- **Voice:** 初次同意与原生系统许可分开；空闲已结束实例可同scope复用，活动录入不因保留缓存而继续。权限框中断手势或启动前松手后不发送迟到文字，正常隐藏/取消/scope变化关闭。浏览器仍决定是否再询问，未设置“永久允许”假状态。
- **Copy:** 去聊天首页日程/更新/More/欢迎段和通用底部介绍；评分只保留实际输入、发布动作及有后果的条件提示，语音无空闲占位转写大框。错误、权限与真实提交后果仍保持可访问。
- **Evidence:** 本批1251项前端、严格静态、一次生产构建及132份公网指纹通过；独立源码五节评审完成，渲染QA0，用户公网真机验收尚不由本回执宣告通过。见 docs/chat-minimal-motion-2026-10-31.md。

##### Apple Functional Controls

- **Canvas / Fields:** 页面根透明，白色 pane 是画布；评分搜索外层为白色、1px 浅边线与 12px 圆角，内层输入透明、高 44px。历史搜索保留原有输入密度。历史与评分复合搜索由外层 `:focus-within` 绘制 2px 灰蓝焦点、向外偏移 2px；内层 `input:focus-visible` 无 outline 和 box-shadow，不再套独立字段的背景规则。
- **Scrolling Focus:** 历史选择、仪器目录、项目列表、项目页签、工作页签、评分筛选与后台模块导航的键盘焦点保持 2px 灰蓝线，`outline-offset: -2px`，让焦点留在滚动目标内部。
- **Segments:** 工作页签与评分筛选采用 `assistant-segment`／`assistant-segment-item` 轮廓；选中项使用助手浅灰蓝底、深灰蓝文字、透明边线和无阴影。手机工作／评分／项目页签最小高度为 44px。
- **Mobile History:** 独立选择与删除的几何规则见 Layout；删除仍用原有内联小图标、标签、危险悬停色与确认流程，禁用不透明度为 0.45，不把删除控件叠放在选择触区内。

##### Apple Public-Home Controls — 2026-10-27

- **CTA:** 蓝色实面、白字、无边线或阴影；`home-cta` 记录胶囊主入口和收尾动作。主入口最小高度桌面 54px、手机 48px；手机内边距 12px 22px。悬停加深，按下以 180ms 缩至 0.97；浅底可见焦点为 2px 蓝色外框、5px 偏移，深色能力区改为浅蓝焦点。减少动态效果时取消过渡与缩放。
- **Example Dock:** 一个白色前景面承载问答／论文／代码三个原生按钮，以 `aria-pressed` 表示选中，group 通过 `aria-describedby` 关联“使用示例 · 非实时回答”。模式最小高 44px，问句与结果分层，中间用浅线分隔；已移除旧原生 select。手动切换使用 `aria-live="polite"`，播放时关闭播报。面板快照不模拟模型、路由或自动回答。
- **Demonstration Playback:** 播放由用户触发，每步 4500ms，三步结束；可暂停，手选模式停止播放。页面隐藏、示例离屏、非首章节、开弹窗或减少动态效果时停止；减少动态效果隐藏播放按钮。进度和问句切换使用当前局部规则，不推广为全站轮播。
- **Capability / Life Media:** 三个能力项使用原生代码绘制问答来源、提纲和代码示意，统一注明“功能示意 · 不会自动发送问题”；入口通过既有登录流程选择功能。生活章节使用 `HomeLifeScene` 的原生 SVG 图形、轨道和暖色材料，图像角色提供简明标签；图形不是可点击应用、真实截图或实时校园数据。
- **Navigation / Motion Ownership:** 顶部导航、章节定位与正常文档滚动共存；章节索引在 1100px 以下隐藏，不截获滚轮。`landing-polish.css` 拥有原有入场和 `auth-orb-current 16s linear infinite` 内部动态；首页根据隐藏、示例离屏、非当前章节或弹窗打开暂停彩球，减少动态效果取消。认证弹窗及全屏认证后续需求仍是独立范围。

#### Do's and Don'ts

##### Do:

- **Do** 继承 Campthink 的明亮配色、圆润控件、既有彩球与深色正文。
- **Do** 在桌面保留同一个左侧导航，在右侧工作容器切换新增页面。
- **Do** 复用共享工作页按钮、字段、面板和筛选状态，读取后置圆角及可读性覆盖。
- **Do** 保留可见键盘焦点、窄屏换行与现有减少动态效果处理。
- **Do** 在已批准的聊天与共享外壳作用域复用 `assistant-*` 的已消费规则，聊天保持双端 16px 正文、760px 阅读上限和单行三列输入器。
- **Do** 仅在获准公开首页消费 `home-*`，保留实体彩球、蓝色动作、深色能力画廊、暖色生活场景与非实时示例说明；当前构图权威见 `.impeccable/surfaces/homepage-renewal-20261027.md`。
- **Do** 仅在独立获准的全屏认证域消费 `auth-*`；手机认证保持输入字号、内部滚动和关闭控件焦点，手机聊天同时跟踪可见高度与顶部偏移。

##### Don't:

- **Don't** 在普通扩展中改造已确认的登录弹窗、注册或 Pro 视觉与动画。2026-10-15用户明确要求的注册身份选择允许新增字段与必要滚动修复，不扩展为视觉重做；首页另有 2026-10-27 更新授权的局部例外；全屏认证及后续键盘批次不由该例外视为已交付。
- **Don't** 将课表独有的配色、标题、图片尺寸或导入构图提升为全站规则。
- **Don't** 将源码扫描记录或未取得截图的页面写成视觉验收通过。
- **Don't** 将现有 kicker、eyebrow、未经用户选定的系统展示字体或硬偏移阴影的待审实现提升为后续页面的共享规范；首页明确选定的 Apple 字体仅约束该局部范围。
- **Don't** 把工作区 Apple 覆盖与独立首页覆盖跨域混用，或扩大到登录弹窗、注册和 Pro；也不将聊天气泡、无框回答与输入器搬到其他模块。
- **Don't** 将合成开发截图和所选预览当作真实用户内容或上线位图；未消费的 `assistant-space-*` 与 `assistant-radius-sm` 声明不构成已落实的组件规则。
- **Don't** 将本批合成视口证据或局部 `ship` 结论写成物理 iOS／微信键盘、全站或部署验收。

##### 教学身份扩展

2026-10-15沿用Apple工作区和现有语义色。注册四身份选择只提交申请；账户页直接显示本人状态，后台顶部折叠审核，课程/班级/学院绑定仍分开。审核列表采用细分隔，不新增指标卡或角色装饰；主审核操作蓝色，待审琥珀、通过绿色、拒绝/撤销红色，均保留文字。教学身份动作采用独立`.teaching-identity-actions`，不复用会被旧账户按钮覆盖的`.identity-actions`。仅较长注册表单内部滚动，关闭按钮与原动态彩球留在弹窗边界内，原入场和切换动画保留。双端截图与验证范围见docs/overnight-acceptance-2026-10-15.md，不将其视为真实账号或生产启用证明。

##### 2026-10-31 公开准备目录增量

继承既有紧凑评分卡、主标题/图标聊天空态及手机转场，不新增全站视觉规范。食堂筛选按一楼、二楼、小食堂排列，短标签附当前已发布数量，完整名称留在aria/title；餐饮类别由已知菜单名称有限匹配，可重叠。公开隐私面保留必要事实、同意和后果，修正联网搜索启用状态。public-ready-20261031-v1的132文件已做公网字节核对，独立源码评审/静态回归不等于渲染或真机视觉ship；本批新版浏览器QA仍为0。局部范围及证据见`.impeccable/surfaces/public-ready-20261031.md`。

##### 2026-10-31 浏览器批注修正

基本功能名常显，不再把首页入口名称仅放到辅助标签。账户采用折叠设置与细分隔，反馈主字段为意见和回复方式；次要字段与暂存按需展开。学校开票归校园资料，不混入个人信息。课表、领导考勤/审查保留状态与主要操作，减少重复说明与嵌套框。用户新指令将全屏认证限定760px及以下，桌面恢复原对话框和到达动画，取代旧全窗口规则的桌面部分。范围见`.impeccable/surfaces/browser-refinements-20261031.md`；源码、detector及公网字节结果不替代新画面/真机验收。

##### 手机登录连续衔接 — 20:29增量

仅手机认证消费按钮圆端/中段的transform收拢与网站蓝色色面展开；进入表单为短位移/淡入，成功路由后一次工作台到达。桌面继续原模态框和原生/元素回退动效。手机跳过额外pane入场及整页快照，减少动态效果直接导航。局部50px按钮、240/360/320ms节奏是该认证面的实现，不提升为全站token；范围与验证限制见`.impeccable/surfaces/mobile-login-flow-20261031.md`。

##### 手机登录入口 — 21:30范围更正

用户最终明确动效作用于点击登录打开面板，成功后与桌面一致。此条取代前述手机成功圆面方案：720ms淡蓝幕面上揭、品牌从中间归位页头、未缩放表单显现；幕层只在进入阶段显示，默认及减少动态效果时隐藏。手机活动表单必须参与自动高度计算，只有退出表单可绝对定位，避免重现已由用户报告的空白。桌面模态框和共用成功交接保持原方案。局部指引在`.impeccable/surfaces/mobile-login-entry-20261031.md`，不形成全站动画token；新手机效果仍待真实反馈。

##### 2026-11-01 手机侧栏与商家切换

手机登录入口已获用户确认，本轮不改该入口。760px及以下抽屉跨聊天/工作页统一宽度、内边距、字号和条目高度，360ms位移衔接320ms遮罩；真实按钮留在布局中，由无交互装饰块跟随当前选中项。导航、食堂和分类消费同一选中组件；手机路由内容进入与抽屉收起衔接，桌面保留原路由效果。筛选不重挂列表、不克隆私有表单，形状缓存仅含公开菜单URL/形状且不持久化。减少动态效果关闭新增位移。数值仅适用于该局部，不升级为全站token。范围见`.impeccable/surfaces/mobile-ui-finish-20261101.md`；自动化及静态交付通过，新版物理手机手感仍待真实验收。

##### 2026-11-01 个人信息常显

此条替代个人资料全部折叠的账户展示：昵称/账号/核验身份和五项个人资料直接可见；邮箱及会话行保留状态摘要，低频验证、额度、教学身份和删除明细按需展开，数据下载直接可见。采用留白、细分隔和轻输入背景，不重复套整块卡片；手机保留16px表单字体和44px操作目标。范围见`.impeccable/surfaces/account-profile-20261101.md`；没有改变真实业务动作或身份核验门槛，0轮新渲染QA。

##### 2026-11-01 上课提醒与切换补齐

上课提醒设置为课表页一行原生展开项，默认关闭；开启前明确页面内提醒范围，日历下载不冒充已经导入或已授权系统通知。提醒浮层不抢焦点，可关闭并跳到本人对应日期；账号、页面可见性和模态状态变化清除旧展示。只展示已核对的钟点，不猜作息。日期、话题、学习任务和项目步骤继续使用无交互选中背景；内容采用既有可取消短过渡，不克隆私有表单。正文只保留必要状态与动作，长规则范围按需展开。数字参数为局部实现，不升级全站token；系统减少动态效果仍生效。范围见`.impeccable/surfaces/class-reminders-20261101.md`，自动化和公网核验不等于真实手机视觉已验。

##### 2026-11-01 通用手机日历入口

沿用蓝白工作区，在课表主操作行常显“导入手机日历”，一次点击展开提醒区域并发起系统交接。自动选择平台，兼容步骤只在“未打开日历？”后展示。44px 操作、16px 输入及减少动态效果继续生效。仅常显必要范围／私密订阅状态，取消、拦截和保存未知分别反馈；系统确认不可伪造。范围在 `.impeccable/surfaces/calendar-native-20261101.md`，未取得新渲染或手机系统日历证据。

##### 2026-11-01 评分后位置与口碑顺序

评分与点赞保留目录及短评表单DOM，只更新数据；排序归本次读取，刷新后更新。按实际滚动容器补偿卡片位移，用户滚动／输入或账户切换后禁止旧定位覆盖。商家主序为评分人数，公开短评以点赞优先、更多分页，自己的低赞评论不强占他人第一名。沿用紧凑暖色目录及原控件，不新增全站动效参数。范围 `.impeccable/surfaces/canteen-rating-order-20261101.md`；未获得新手机渲染／手感证据。

##### 2026-11-01 精选短评留白与运营数据

暖色短评区增加左右12px和10px间距，正文可缩、点赞目标仍44px。管理统计采用常显数字、可点选真实时间汇总和功能参与行，口径收起，避免堆嵌套卡片；缺失／失败与真实0分开。30天用5个真实分组，不制造曲线或浏览数据。局部参数不升级为全站token，范围见 `.impeccable/surfaces/operations-stats-20261101.md`，新手机渲染及生产正常管理员正向读取未实测。

##### 2026-11-01 昵称与密码自助管理

昵称字段常显、低频改密用原生详情，找回和邮箱绑定入口可直接发现。沿用个人资料蓝白体系、16px输入和44px按钮；修改昵称只更新展示数据，不清其他草稿。安全写入与身份刷新互斥，账号变化取消旧结果；改密退出和旧链接失效在点击前说明。公共找回用统一内联状态及可重新填写流程，不重复发请求；范围 `.impeccable/surfaces/account-security-20261101.md`，保持已获确认的登录入口源文件，新手机渲染未验。

##### 2026-11-01 截图导入状态修正

沿用既有课表布局、颜色和动画，只修正导入回执：未知钟点单独计数，名称提示仅在识别器实际标记时出现；必要时提供“核对钟点”直达个人安排。实践专周条件随11—12节导入回执保留，不把源说明扩成常显介绍。批准的登录相关源文件不变。本轮未新增渲染截图，不以源码、CI或原图识别结果代替视觉验收。范围与证据见 docs/timetable-image-period-fix-2026-11-01.md。

##### 2026-11-01 批量导入精简

沿用课表工作区的蓝色动作、原生文件选择、系统字体和既有控件动效。导入表单自身作为焦点与滚动目标，不重复页面一级标题；删除大尺寸选图区、预览图、确认清单及介绍段落。单/多图统一“批量导入”按钮，表格完整数据选后自动保存；缺日期时才需要补充核心字段，错误和结果保留实际状态。继续提供44px操作、可访问名称及清晰焦点，不隐藏错误来换取简短。源码扫描与功能验收不代表新的手机视觉已通过；范围见 docs/timetable-batch-import-2026-11-01.md。


##### 2026-11-02 直接图形课表

课表页以“我的课表”和“导入日历”后紧接七日网格为首屏，更多操作集中在轻菜单，底部保留“关联教师”。提醒提前量移到账户页，默认30分钟；本条取代旧课表内提醒展开项与文字日列表优先的展示。五组低饱和课程底色配深色文字，名称/教室按课程块排列，节次作窄栏；重叠课程用数量块展示并可打开全部，取消与未知钟点记录保留。手机使用29px节次栏、七等分列与59px行高，名称11px、教室9px，详情保持正常表单字号；这些是局部课表值，不提升为全站规范。周次切换沿用既有可取消过渡及减少动态效果。非学生考勤只精简静态介绍和重复标签，保存/完成/撤回/记录与导出保留；学生分支及授权条件不变。一次检测无发现，源码/测试/公网字节通过，新渲染QA0轮，不能标记视觉ship。依据见docs/timetable-direct-2026-11-02.md。


##### 2026-11-02 来源失败状态澄清

沿用管理后台现有历史分组与展开层级，主状态只保留“自动更新已暂停”；来源行区分本次连接诊断和历史失败，旧记录缺少具体原因时不倒填。展开内“检查来源”是一次只读预览，“可读取”不表示已同步；原文补充和全部历史保留。没有新增全站token或视觉样式，0轮新渲染QA；范围见docs/official-sync-repair-2026-11-02.md。


##### 2026-11-02 课程详情面板

详情消费既有系统字体、白面、深灰正文及助手蓝；补载Element Plus Dialog基础样式，限定`.course-detail-dialog`与其遮罩。手机底部面板保留安全区、完整标题和18px地点正文，桌面480px居中，长内容在内部滚动。日期/时间14px，标题22px手机/24px桌面，44px关闭及动作目标；减少动态效果取消位移。格子仅做教室号/场地摘要，完整数据在详情呈现；局部参数不提升为全站token。实际响应式浏览器与静态交付证据见docs/course-detail-ui-2026-11-02.md。


##### 2026-11-02 日历交接受限状态

保留课表首屏“导入日历”与现有白面/助手蓝。仅交接受限时出现简短“在浏览器导入”面板，保留一个浏览器动作提示、公共网址复制和折叠兼容帮助；剪贴板失败显示可选择地址，不插入常显教程。改课与账号变化重备文件，高级方式先关闭帮助；已做320/393/1280两轮合成浏览器检查，不能代替实体日历保存。依据见docs/android-calendar-import-2026-11-02.md。


##### 2026-11-02 账户页标题与文档流

账户页局部明确为单列正常文档流；标题不吸顶，固定28px桌面/26px手机，避免旧全局双栏和sticky产生覆盖。“昵称与密码”读屏标题由所属组件正确裁剪，昵称、密码和提醒入口保持可见；320宽展开表单无区块重叠。未提升为全站样式，依据见docs/account-heading-layout-2026-11-02.md。


##### 2026-11-02 聊天即时反馈与渐进内容

沿用现有用户气泡、助手正文和停止按钮，不新增装饰动效。用户问题在异步请求前进入现有消息列表，输入框本次内容立即清空；收到第一段真实增量后，用同一个助手行持续更新，最终响应原位替换。课表生成中只显示回答文字，课程结构与来源在最终校验后呈现；停止保留片段并标记未完成，403清除私有片段。1280/393受控SSE浏览器检查通过，不等于真实模型/实体设备验收；范围见docs/chat-stream-visibility-2026-11-02.md。


##### 2026-11-02 品牌立体场景与统一光影

蓝白主色不变；公共首页以品牌原路径的24px侧壁、接触投影及分层功能示意构成主体。桌面指针按需视差、手机保留静态景深；减少动态效果与不可见时停止帧。工作区只增加共用材质阴影，不改变网格、表单或业务文字几何。三轮截图修正手机卡片遮挡、图标和字号，详细局部规格见docs/design/landing-depth-2026-11-02.md；这些局部景深参数不扩为所有控件的空间旋转。


##### 2026-11-02 课表空白格背景

“今天”和选中日期仅在表头提示，空白课表格保持统一白底；课程块颜色保留。依据见docs/timetable-background-2026-11-02.md。


##### 2026-11-02 语音输入固定操作栏

语音模式采用48px固定栏与44px键盘/设置目标，转写/状态在上方浮层显示，禁止按住目标继承通用位移缩放。一次性站内同意采用独立弹窗，已确认账号无需逐次打开；正常浏览器跨文档记住，受限存储只保留本页并明确提示。键盘焦点、紧凑标题与回复中布局联动，见docs/voice-stability-2026-11-02.md。

</details>


##### 2026-11-06 语音录入固定栏

沿用暖色工作区，48px录音目标、44px取消/键盘/设置；录音音量和等宽计时提供真实反馈，处理与错误置于上方浮层，禁止目标随状态位移。轻点开始/结束并保留按住松发，第一次服务说明采用单个明确同意动作。取消随时可用，设置增加录音文件入口；不使用陀螺仪权限或装饰性循环动画。该条覆盖2026-10-30/11-02的旧浏览器识别与多步启用交互；回执范围见 docs/voice-reliable-2026-11-06.md。


## 2026-11-07 · 考勤专用流程收敛

沿用当前深色介绍页与登录转场，以及助手蓝、课表粉、考勤绿的轻色工作区；保留36px侧栏图标与已有按压反馈。主导航只保留AI助手、课表、考勤。AI空态使用三个与当前授权身份匹配的常用入口，查询快捷项填入草稿后发送，不自动执行业务写入。

身份未关联时用一行说明与明确直达入口，失败不冒充空记录。对话内请假选择真实课程，复用正式申请表；审批按学生、课程、时间、假别、原因排列，一次点击批准。结果未确认时提供核对回执，不重复提交。表单有取消/退出填写路径。已获批课程在教师名单灰显锁定。业务界面不展示内部模型选择和实现术语。

对应验收与状态边界见docs/design/attendance-link-ai-2026-11-07.md。


### 2026-11-07 授权教学资料回答

延续现有分区主题与紧凑导航。资料核对卡按类型显示学生、班级、教学班课程或正式课次数，不复用缺勤指标；通过查看课表或查看考勤回到真实页面。320、390、1440宽度验证通过，无横向溢出。
