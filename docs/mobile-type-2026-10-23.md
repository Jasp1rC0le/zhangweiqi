# 手机标题轻盈化 · 2026-10-23

用户指出手机端标题过大、不够轻盈，并要求参考Apple交互与UI。此次是08:00已结束批次之后的新定向授权，不恢复旧推进、防休眠或自动任务；不把上一轮审查的通过当作用户必须接受字号的理由。此前邮件域名、异地存储与预算待用户补充信息，未进行DNS/费用/备份外传操作，本轮先处理新的手机反馈。

## 方向与学习依据

保持既有Apple浅蓝白、深灰、系统字和蓝色动作；普通代码精修，不重做首页彩球、登录或Pro。参考[Apple Typography](https://developer.apple.com/design/human-interface-guidelines/typography)、[Motion](https://developer.apple.com/design/human-interface-guidelines/motion)、[Layout](https://developer.apple.com/design/human-interface-guidelines/layout)：字号、字重与颜色共同建立层级，避免小号Thin/Light字重；反馈简短、可取消，不为装饰增加频繁动画；窗口尺寸变化不改变功能。官方正文通过其公开Markdown链接正常HTTPS取得并归档，网页工具对text/markdown不支持，不是认证/TLS失败，也没有绕过限制。

24px是本网站按用户反馈选定的移动标题尺寸，不冒称Apple要求所有网页标题24px；CSS适应与root文字放大不是原生Dynamic Type认证。系统字体直接调用现有CSS栈，无新增字体/位图/依赖。

## 实现范围

- 标准问答、论文/代码欢迎及11个任务面主标题：手机1.5rem/500/1.35/-.02em，默认16px根字号下实测24px；原30px或28px、550/600字重。考勤概览次级标题1.25rem/500，数据数字和单位不改。
- 作用于max-width760px，或max-height500px且coarse pointer的短横屏；桌面与870px平板保持原字号、字重、行高、字距及字体。
- 标准问答任务区间距22→20px、副文案上间距10→8px，仅手机局部。长任务标题允许anywhere换行，rem响应用户根文字尺寸。
- 仅ChatStart.vue样式、workspace-refinement.css和chat-refinement.css；模板/脚本/鉴权/API/事实文案/模式/草稿/语音同意/上传/停止/重试不改。正文/输入和44px按钮触区不缩小，没有新动效。根PRODUCT/DESIGN/sidecar不做顺带刷新，既有漂移仍保留记录。

## 当前验证

主代理先核源码、基线三张手机图和14入口×390/1440/870的computed值，再做实现；type-only机械扫描前后均[]，不等于全站检测无缺陷。首轮成组验证完成，17张原生PNG已全部打开：7面手机/桌面14张，另320窄屏、844×390横屏和320下root200%长合成标题3张。14个手机入口标题均24px/500；桌面/平板五项字体computed值逐项同基线，无标题或文档横溢、pageerror、真实API/外网请求。输入16px，发送至少44×44；横屏草稿保留；root200%标题48px、中文及长英文均可换行。大文字截图是明确压力样例，不是默认标题。

Account通用设计夹具保留原身份列表响应异常提示，并非真实后端出错或本次字号引发；DEV脚注/模拟角色控件不是生产UI。短横屏仍使用既有侧栏与内部滚动，没有借标题调整重新设计导航。这些是独立Chrome/合成API，没有人类profile、真实账号/录音/模型；不能据此称物理Safari或任意手机无卡顿。

首轮时新增3项字体契约测试、相关17项通过；完整构建与fresh审查等后续完成事实见下节。证据.impeccable/review/mobile-type-2026-10-23/与.local/runtime/mobile-type-2026-10-23/。没有新的一般审美循环；没有实质问题，不为填时间用完两轮。

## 本机运行观察

08:41本机前后端仍200/READY是历史；09:08只读检查发现原10440/5173和64902/8081均不存在、端口无监听，本轮此前没有发出任何停止信号，不推断由谁结束。未擅自恢复后端或SMTP。验证使用隔离源码副本中Vite8.3.3，自己的5953/5183于09:09:34启动；构建前按真实argv/lstart/cwd关闭自己的预览，防止同目录依赖重装争用。停止/交接状态以后续实际回执为准。

## 09:37最终实现与交付

fresh独立finish reviewer已先核17张原生图再读实现摘要，disposition: ship，material_fixes为空；没有为用完两轮而继续改样式或测性能。该审查只覆盖提交的手机字体适配、截图和样式，不是全产品/真实API/物理Safari认证。仅主代理实施，未委派实现。fresh文档收尾按普通扩展保留根三文件，其结果单列在本轮review目录。

fresh documenter已完成[设计系统核对](../.impeccable/review/mobile-type-2026-10-23/design-system-check.md)，查三处样式、实际构建CSS、测试/验收记录；根PRODUCT/DESIGN/sidecar完整SHA均保持。手机1.5rem角色和考勤概览1.25rem角色仅记录本轮局部适配，既有根字体数值漂移不顺手修复或固化；后台其他分区标题保持原样，不把考勤副标题规则泛化为全部h2。

最终候选[free-20261023T013354Z-8bN8Lo.tar.gz](../releases/free-20261023T013354Z-8bN8Lo.tar.gz)，归档SHA256 `61b190c4cc4863d14cfd9477c248b6dfcf30fbb2de52b37308bada03c2c2d0f4`，JAR `cb7bc1ba7cd00c47eb35cfff9db81af466436fbb08de355cd80ed0190af5dfe4`。主目录src/tests/server与隔离副本逐文件一致，09:33—09:34完整构建19发布工具/1046前端通过，2027模块884ms；严格ESLint maxwarnings0及Oxlint denywarnings另行exit0、输出静默。普通Java752总736通过16条件跳过，131XML均本次写入、0失败错误，不与历史原生回执混算。JAR843成员名称/字节与01:10的94e03旧包完全相同，整包SHA不同、ZIP元数据未比较，没有新后台能力。

172清单项/124Web/18显式迁移SHA逐项匹配，复制主releases后再次核归档及172项。候选实际依赖仍Vite8.3.3/follow-redirects1.16.1，锁文件不变；01:08审计0条告警仅注明历史，没有本轮重新审计或宣称无漏洞。实际生产前端包5表面×手机/桌面10例原生Chrome模块检查通过：手机24px/500，桌面34px或问答40px/600；无页错、外网、意外业务写入，API/认证均合成，不是正式服务器权限验收，也不是新一轮视觉QA。

自己的5953/5183已在核实argv/lstart/cwd后TERM关闭，命令会话143退出；09:37再核5173/8081/5183均无监听、原PID与自有PID均不存在。首次严格启动时间比较被ps尾部空格拒绝，未发信号；去掉两端格式空白后仍核对完整值才停止，不盲杀历史PID。没有恢复用户后端、启动防休眠/自动推进、部署服务器、改DNS、发邮件、改学校数据/角色、付费或Git提交。状态回执.local/runtime/mobile-type-2026-10-23/final-status.json。效果图打开请求返回queued，不能声称已经显示在用户屏幕上；可通过下方文件链接查看。

[手机问答效果](../.impeccable/review/mobile-type-2026-10-23/round1-chat-mobile.png) · [手机导员效果](../.impeccable/review/mobile-type-2026-10-23/round1-teaching-mobile.png) · [独立审查](../.impeccable/review/mobile-type-2026-10-23/finish-review.md) · [完整包回执](../.local/runtime/mobile-type-2026-10-23/final-release.json)
