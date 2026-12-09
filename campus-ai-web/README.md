# Campthink 前端

Vue 3 + Vite 的校园助手与考勤工作区。产品范围、账号权限与部署说明见[主 README](../README.md)。

## 主要入口

| 路由 | 用途 |
| --- | --- |
| `/`、`/login` | 公开介绍、登录与注册 |
| `/chat` | 校园助手、语音、课表与考勤问答 |
| `/timetable` | 个人与授权范围内课表 |
| `/zhongde-attendance` | 学生记录、教师点名、辅导员审批、统计视图 |
| `/zhongde-admin` | 已授权管理员的资料关联与配置 |
| `/account` | 本人资料、学籍状态和账号安全 |

食堂、校园墙和旧项目工具保留历史实现，但不作为当前产品主入口。前端隐藏入口不代替后端权限校验。

## 本地运行

使用 `package.json` 声明的 Node 版本，先配置并启动后端，再在本目录运行：

```bash
cp .env.example .env.development
npm ci
npm run dev
```

配置中的 API 地址应与本机后端对应，不要提交实际环境变量或密钥。

## 验证与构建

```bash
npm test
npm run check
npm run build
```

`npm run check` 只检查，不自动改写文件。`npm run lint` 包含自动修复，执行前应确认工作区范围。发布产物位于 `dist/`，不进入 Git。

视觉变更还需检查桌面与手机尺寸、键盘操作、减少动态效果、选中状态和空状态；普通浏览器视口模拟不等于实体 iOS / Android 验收。

## 设计约定

- 公开介绍保留深色 3D 主视觉及既有登录转场。`CampusCinemaScene.vue` 使用原生 WebGL 绘制 Campthink 几何，并按滚动更新镜头；离屏暂停，不可用时回退为矢量标志，不额外加载 3D 引擎。
- 工作区以浅色表面承载操作：助手蓝色、课表玫红、考勤绿色；旷课、请假、待点名各有文字与状态色。
- `src/styles/page-palettes.css` 管理最终页面配色；组件负责自身布局。不要再扩大侧栏图标，也不要叠加全站透视效果。
- 修改交互需保留即时保存、错误恢复、取消、权限边界和 `prefers-reduced-motion` 行为。

公开介绍样式集中在 `src/styles/landing-cinematic.css`，不得影响工作区或登录表单。

本轮记录见[电影感介绍页更新](../docs/campus-cinematic-introduction-2026-11-11.md)；[考勤界面更新](../docs/campus-assistant-attendance-2026-11-11.md)保留上一轮范围。
