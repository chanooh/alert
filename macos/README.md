# Alert · Mac 原生客户端

基于 SwiftUI + Apple 原生框架（`Network`、`CryptoKit`、`Keychain`、`UserNotifications`）构建的零第三方依赖 macOS 原生告警客户端。

## 特点

- **零改服务端、绝不发 ACK**：使用独立 ClientID 只读镜像订阅 `alert/<deviceId>/events`，本地 HMAC-SHA256 验签 + 持久化去重，完全不影响手机端接收与服务端 24h 重发兜底。
- **菜单栏常驻 + 左右分栏主窗口**：顶部状态栏实时显示连接与未读数，点击弹出快速预览；关闭主窗口仍在菜单栏后台接收。
- **真·原生系统通知**：通过 `UNUserNotificationCenter` 弹 macOS 横幅并支持「打开链接」快捷按钮，点击横幅直达对应告警详情；提供 15m/30m/1h/2h 临时静音与持续静音。
- **链上友好详情区**：自动识别 URL / EVM 交易与地址 / Solana 地址与签名，一键打开浏览器或复制；详情内预留本地一键跟买执行器扩展位。
- **安全边界**：MQTT 密码与 HMAC 密钥保存在 macOS Keychain；本地历史保存在 `~/Library/Application Support/AlertMac/history.json`（权限 `0600`）。

## 测试与打包

```bash
cd macos
swift test
bash scripts/build-app.sh
open dist/Alert.app
```

可将 `dist/Alert.app` 拖入 `/Applications` 并在设置中开启「登录 Mac 时自动启动」。
