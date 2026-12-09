# 全站光影修订验收

Full 范围：Vue 3 / 原生CSS；首页、工作台、玻璃控件、管理登录卡片、教务导入及Pro展示物件。以现有深海蓝和暖沙色为准，仅修改光影与背景材质，保留文案、字体、尺寸、布局、组件脚本、SVG形状及已有转场。

| 类别 | 实际证据 | 结果 |
| --- | --- | --- |
| Typography | CSS声明差异与渐变叠加后的保守对比度计算 | 字号/排版声明未变；7组文字组合最低4.585:1，深色字段边界3.327:1 |
| Surfaces | 9个原有文件、共享光影变量、编译后的CSS | 去除硬垫底，字段/按钮/卡片/浮层分级；材质采用径向反光与纵向连续渐变 |
| Animations | 脚本/模板指纹、既有hover/active声明 | 无新动画或监听；按下使用较短投影。浏览器10%慢放未验证 |
| Icons | 原SVG模板、路径和描边指纹 | 形状未变，仅柔化教务标记和首页收尾标记的投影 |
| Performance | 新CSS声明及构建产物 | 无新增依赖、持续动画、will-change或backdrop-filter；未实测真机绘制耗时 |

| Severity | Location | Before | After | Why |
| --- | --- | --- | --- | --- |
| MEDIUM | site-depth.css:4；landing-depth.css:6、14、19、31、38、41、44；campthink.css:284、470 | 蓝灰2–9px硬色块垫底，场景间投影方向/浓度不统一 | 中性透明接触阴影、逐级变远的软投影，按钮悬停/按下/禁用使用对应高度 | 阴影表达离地高度，避免把边缘涂成第二层颜色 |
| MEDIUM | cinema-controls.css:2、18、78、83、92；campus-cinema.css的卡片规则；SchoolAcademicImport.vue:50 | 字段、卡片、菜单各用一套投影，深色字段边缘偏弱 | 共享字段、表面、浮层变量；渐变高光；深色边界随材质校正 | 保持跨页面一致与可读性 |
| LOW | LandingDepthScene.vue的depth-platform/depth-vignette；ProDialog.vue的pro-suite/pro-plaque | 展示物件以零模糊色块冒充投影 | 柔化倒角接触阴影与环境投影，保留品牌真实侧面和金色牌框 | 光影表现物体高度，不替代物体几何 |
| LOW | surface-lighting.css；main.js末尾导入 | 参数散落，通用组件仍沿用独立阴影 | 集中光源、材质与高度参数，兼容现有assistant/ct/Element Plus变量 | 让后续组件沿用同一规则 |

候选但未采用：删除project-studio.css的选中下划线会丢失导航状态，因此保留；新增指针追光、按钮循环呼吸或全站模糊会增加成本并干扰已有动效，因此没有加入。

验证命令：npm test（1458项通过）、npm run check（ESLint/Oxlint通过）、npm run build；相关SFC/CSS编译、脚本/模板和非光影声明比对、8组保守对比度计算均通过。一次手动Impeccable检测无报告，未重复检测。

浏览器预览超时，本次没有可用的桌面/手机渲染、慢放录屏或帧率数据。源码层面无遗留可行动问题，Verdict：Approve（仅源码与自动检查；渲染、真机视觉和慢放仍Not verified）。不把该结论称为视觉验收。

发布版本surface-lighting-20261104-v1。只发布前端，不重启后端，不改变学校连接、用户名规则、权限、数据库或后台任务。公网资源指纹、进程/配置指纹及精确源码由私有发布回执记录，进入每日05:00 Git队列。
