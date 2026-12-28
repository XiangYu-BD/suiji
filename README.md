# 随记（Suiji / AutoLedger）

> **钱花了，账也记好了。**  
> 一款本地优先、开源透明、内置纯端侧离线中文 OCR 仅 **8.4 MB** 的原生 Android 自动记账应用（Android 10+）。

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-10B981.svg)](./LICENSE)
[![Android](https://img.shields.io/badge/Android-10%2B%20(API%2029--35)-1E6BF1.svg)]()
[![Release Size](https://img.shields.io/badge/Release%20APK-8.4%20MB-0EA5E9.svg)]()

- **产品官网与在线交互体验**：https://xiangyu-bd.github.io/suiji/
- **更多个人开源工具**：https://xiangyu-bd.github.io/
- **最新签名包下载**：[GitHub Releases](https://github.com/XiangYu-BD/suiji/releases)

---

## 为什么做「随记」

很多安卓自动记账方案要么需要装两三个 App 联动配置、门槛太高，要么广告与会员弹窗满屏飞，或者把个人消费明细上传到厂商云端。

**随记**选择了一条克制而透明的路线：

- **100% 本地优先，无后台服务器、0 遥测**：所有账单、规则与配置保存在本机 SQLite（Room）中，零埋点、零广告、默认零联网（已彻底移除 ML Kit 底层 `datatransport` 上报组件）。
- **双通道自动采集 + 账单详情防重补漏 + 后台守护**：结合 `NotificationListenerService`（通知监听）与 `AccessibilityService`（支付完成页识别），覆盖微信支付、支付宝、微信银行信用卡公众号推送、京东/京东金融、淘宝、美团、拼多多、山姆、抖音、云闪付及常见银行通知；内置 3 分钟跨源去重合并、收银台预付款拦截防误弹、异步页面 900ms 延迟复扫防漏抓；浏览微信/支付宝/京东/京东金融近 90 天单笔「账单详情」时自动按原消费时间 ±12 小时查重（已记则静默补全卡号绝不记重，漏记则弹胶囊强制手点确认后按原日期补录）；支持前台静默守护通知、最近任务隐藏卡片（防一键清理误杀）与无障碍掉线主动提醒。
- **免 API Key 端侧离线中文 OCR 识图**：内置独立离线中英文 OCR 模型（不依赖谷歌框架，国行手机全离线可用），支持相册多选截图批量识别、人民币与美元/外币订阅收据、银行多笔流水截图、中英文日期自动提取、同日同金额防重与一键合并补全原单，核对弹窗自带来源截图缩略图预览。
- **跨全品牌「类灵动岛」倒计时胶囊 + 通知栏兜底**：
  - 自动读取 `DisplayCutout` 高度避让顶部挖孔/超级岛，并支持**按住胶囊上下拖动并永久记住高度**（设置可一键恢复默认）；
  - 可视化倒计时进度条 + 实时跳秒（支持 3s / 5s / 8s）；点「改分类」自动暂停倒计时，点「取消」直接撤回删除；
  - 设置可选 **「倒计时结束自动入库」** 或 **「必须手点确认才入库」**；未开悬浮窗权限时自动降级为系统顶部快捷横幅通知（支持 Android 13+ 一键授予通知权限）。
- **纯端侧离线智能分类（0 云端依赖）**：
  - **Layer 1**：个人规则记忆（手动改一次分类就记住，0ms 秒分）；
  - **Layer 2**：250+ 常见中文品牌/消费场景离线词典 + 自建分类字符语义匹配；
  - **Layer 3（可选）**：支持自带任意 OpenAI 兼容 API Key（BYOK）兜底生僻商品，默认关闭。
- **真实财务场景全覆盖**：
  - 退款自动冲抵原单（支持全额/部分退款，删除退款自动回滚原单）；信用卡还款与内部转账自动排除；
  - 两级分类目录（40+ 标准分类 + 随手新增一级/二级 + 矢量图标）+ 存量标签直接点选；
  - 报销 / AA 分摊（同屏展示总花费 / 报销分摊 / 剩余自付，支持一键核销待结清单）；
  - 信用卡自动登记与账单周期归集（捕获带银行名+4 位尾号的信用卡消费或识图时自动登记新卡，后添卡自动回溯关联历史交易）；
  - 多维报表（周/月/年/自定义、较上期环比、按分类/高频商户 Top 10/标签/信用卡下钻明细、月度总预算与分类预算）；
  - 月付/年付固定订阅追踪（扣费前 3 天本地通知提醒 + 一键记一笔）；
  - 支持微信/支付宝官方 CSV 对账导入、小米记账 `.xlsx`/加密 `.zip` 迁移、本地完整 JSON 导入导出及 NAS WebDAV 双向备份恢复；
  - 完整深色模式（跟随系统 / 浅色 / 深色）+ 桌面净支出小组件。

---

## 隐私与安全声明

1. 本应用**不包含任何自有服务器接口、第三方统计 SDK 或广告代码**。
2. `NotificationListenerService` 与 `AccessibilityService` 仅用于本机内存解析即时收支事件，不收集聊天记录、密码、验证码或非支付页面内容，并强制校验前台活动窗口包名防跨窗串读。
3. 联网仅发生在你**主动配置并启用** WebDAV 个人备份或自带云端 AI API Key 时，且直连你指定的目标地址。

---

## 本地构建与签名

需要 **JDK 17** 与 **Android SDK 35**：

```bash
# 运行全部 35 项单元测试并编译 Debug 包
./gradlew testDebugUnitTest assembleDebug

# 编译 R8 瘦身 Release 包（约 8.4 MB，含离线中文 OCR 模型）
./gradlew assembleRelease
```

### 配置正式 Release 签名（可选）

在项目根目录创建 `keystore.properties`（已被 `.gitignore` 忽略，**切勿提交到仓库**），或设置环境变量 `SUIJI_KEYSTORE_FILE` / `SUIJI_KEYSTORE_PASSWORD` / `SUIJI_KEY_ALIAS` / `SUIJI_KEY_PASSWORD`：

```properties
storeFile=/path/to/suiji-release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=suiji
keyPassword=YOUR_KEY_PASSWORD
```

### 静态官网预览

项目 `docs/index.html` 为零依赖纯静态展示与下载官网（内含交互式胶囊模拟器），可直接部署至 GitHub Pages（选择 `/docs` 目录）、Cloudflare Pages、Vercel 或任意 Nginx 静态站点。

---

## 开源协议

本项目基于 [GNU General Public License v3.0](./LICENSE) 开源。欢迎提交 Issue 与 Pull Request 一起完善更多银行推送与机型适配规则。
