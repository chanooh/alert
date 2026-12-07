# Alert · Mac 原生客户端

基于 SwiftUI + Apple 原生框架（`Network`、`CryptoKit`、`Keychain`、`UserNotifications`）构建的零第三方依赖 macOS 原生告警客户端。

## 特点

- **只读订阅、绝不发业务 ACK**：每个 App 进程使用独立 ClientID 订阅 `alert/<deviceId>/events`，本地 HMAC-SHA256 验签 + 持久化去重。可与手机共用设备 ID，也可由服务端配置[独立通知镜像](../server/ALERT_MIRRORS.md)。
- **菜单栏常驻 + 左右分栏主窗口**：顶部状态栏实时显示连接与未读数，点击弹出快速预览；关闭主窗口仍在菜单栏后台接收。
- **真·原生系统通知**：通过 `UNUserNotificationCenter` 弹 macOS 横幅并支持「打开链接」快捷按钮，点击横幅直达对应告警详情；提供 15m/30m/1h/2h 临时静音与持续静音。
- **链上友好详情区**：自动识别 URL / EVM 交易与地址 / Solana 地址与签名，一键打开浏览器或复制；支持已接入的内盘跟买与外盘买卖。
- **安全边界**：MQTT 密码与 HMAC 密钥保存在 macOS Keychain；本地历史保存在 `~/Library/Application Support/AlertMac/history.json`（权限 `0600`）。

## 外盘兑换

- 原生 DEX：BSC 的 PancakeSwap V2/V3，Ethereum、Base 和 Arbitrum 的 Uniswap V2/V3，以及 Base 的 Aerodrome V2 稳定池与普通池。不含 Aerodrome Slipstream。支持直连和最多一个中转币。
- 自动比价使用原生、KyberSwap（可关闭）和 OKX 的可用报价，按预计输出数量比较。原生输出在配置的价差容差内则优先原生。报价不扣 Gas 或转账税，最终以交易前重查和模拟为准。
- KyberSwap 目前配置了上述四条链。可在聚合器凭证文件配置 `KYBERSWAP_API_KEY` 走官方网关；没有 Key 则用限流的公开接口，且不影响原生或 OKX。KyberSwap 的 100% 滑点仍要求输出至少 1 个最小单位。
- ERC-20 默认精确授权，也可选无限授权和买入确认后预授权。预授权只覆盖该路由的 spender，换路由可能需要重新授权。持仓估值按当前实际余额查询整仓卖出报价，不提交交易。

## 钱包持仓

在「交易 / 持仓」点刷新，扫描当前 WalletVault 钱包，不要求 App 里有买入记录。默认仅显示整笔持仓估值至少 $0.10 的代币，按美元估值倒序。「未估值」可显示没有可靠价格的正余额代币，不会显示低于 $0.10 的已估值代币。进入交易台时按 90 秒间隔自动刷新一次，没有后台轮询。

- EVM 使用 OKX 钱包资产接口的余额和 USD 价格。配置 `ANKR_ADVANCED_API_KEY` 可在 OKX 不可用时使用 Ankr Advanced API；公开 Blockscout 浏览器仍可作备选。有索引延迟或覆盖缺口，读取失败时可显示上次结果。
- Solana 按 RPC 枚举 SPL 和 Token-2022，合并同 Mint 的余额，价格由 Jupiter Price v3 分批读取。价格无 Key 可用，有 `JUPITER_API_KEY` 时用配置的额度；卖出只使用关联账户可用金额，不归集其他账户。RPC 使用 App 偏好、WalletMonitor 的 `runtime.json`、默认公开主网 RPC（无其他配置时）。
- 当前持仓刷新用于代币，不包含原生 Gas 币、NFT 估值或 DeFi 仓位穿透。估值是余额乘参考单价，不保证有可执行路线或实际卖出所得，卖出仍会查询实际余额和报价并由用户确认。

## 测试与打包

```bash
cd macos
swift test
bash scripts/build-app.sh
open dist/Alert.app
```

可将 `dist/Alert.app` 拖入 `/Applications` 并在设置中开启「登录 Mac 时自动启动」。
