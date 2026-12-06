<div align="center">
  <img src="docs/assets/icon-capsulesms-b4-preview.png" width="148" alt="胶囊短信 · Capsule SMS Logo">

  <h1>胶囊短信 · Capsule SMS</h1>

  <p>
    <strong>干净、克制、本地优先的 Android 16+ 短信与彩信应用。</strong><br>
    把高频收码、双卡选卡、误删找回与跨设备密文同步，装进一颗顺手的小胶囊里。
  </p>

  <p>
    <a href="https://developer.android.com/about/versions/16"><img src="https://img.shields.io/badge/Android-16%2B%20%7C%20API%2036%2B-007C8C?style=for-the-badge&logo=android&logoColor=white" alt="Android 16+"></a>
    <a href="https://github.com/Venompool888/CapsuleSMS/actions/workflows/android.yml"><img src="https://img.shields.io/github/actions/workflow/status/Venompool888/CapsuleSMS/android.yml?branch=main&style=for-the-badge&logo=githubactions&logoColor=white&label=Build" alt="Build"></a>
    <a href="LICENSE"><img src="https://img.shields.io/github/license/Venompool888/CapsuleSMS?style=for-the-badge&color=20BDD2" alt="License"></a>
    <a href="#隐私与权限"><img src="https://img.shields.io/badge/Privacy-Local%20First-FF9B3D?style=for-the-badge" alt="Local First"></a>
  </p>

  <p>
    <a href="#核心功能">核心功能</a> ·
    <a href="#跨设备云同步配对流体胶囊">跨设备云同步</a> ·
    <a href="#构建与安装">构建与安装</a> ·
    <a href="#隐私与权限">隐私与权限</a> ·
    <a href="#路线图">路线图</a>
  </p>
</div>

---

> **English summary:** Capsule SMS is a local-first SMS/MMS app tuned for OPPO/ColorOS and also tested on Pixel. It features on-device OTP recognition, dual-SIM sending, a recoverable trash and optional self-hosted end-to-end sync. The rest of this README is in Chinese.

> [!IMPORTANT]
> 当前版本 `0.3.0`（`minSdk = 36`）优先在 **OPPO CPH2797（ColorOS 16）**、**Google Pixel** 与 **Samsung One UI** 上验证。作为常规默认短信应用，需要授予系统默认短信角色才能完整收发与写入系统 SMS / MMS 库。

## 为什么再写一个短信应用？

系统自带短信常常越来越重：广告卡片、繁杂入口、难找的验证码，还有换机或双持时备用机收码的麻烦。  
**胶囊短信**只把真正每天在用的动作做好：打开列表就能直接复制验证码、写信时顺手切双卡、删错了可以去回收站恢复；需要备用机把短信秒推到主力机时，还能打开端到端加密同步。不联网照样完整好用，没有任何广告或统计 SDK。

---

## 核心功能

| 能力 | 实际体验 |
| --- | --- |
| **本地验证码提取** | 保守规则提取短信验证码并在列表高亮，点一下就复制；短信正文绝不上传云端 |
| **完整的短信对话** | 会话列表、未读计数、关键词搜索、单聊详情、新建对话与长短信自动分片发送 |
| **发送与送达回执** | 清晰展示正在发送、已发送、已送达与失败状态，长短信会聚合全部分片回执 |
| **彩信与群组消息** | 支持收发 MMS、图片 / 音频 / 视频附件预览，以及群组收件人 |
| **双卡顺手选卡** | 清晰标识 SIM 卡槽与号码，写短信和回复前随时切换发信卡 |
| **误删可恢复回收站** | 删掉的 SMS 会先进入回收站（支持 7 / 30 / 90 天或永久保留），可单条恢复或彻底清理 |
| **4 套自适应桌面图标** | 默认采用全新 **Material 3 Expressive「三彩流波」**纯矢量图标（支持 Android 13+ Monet 动态取色），应用内仍保留「七彩流光 / 双彩流线 / 液体省略号」3 套经典暗色风格可随时切换 |
| **可选端到端云同步** | 连上你自己的中继服务器，只向明确勾选的设备推送加密信封 |

### 如实说明当前能力边界
- **默认完全离线**：不配置云同步时，应用没有任何后台联网行为。
- **SMS 与 MMS 删除区别**：普通短信删除会进入可恢复回收站；彩信及其附件删除属于系统永久操作，删除前会明确提醒。
- **云同步范围**：当前云同步仅覆盖 SMS 短信文本，不包含 MMS 彩信或媒体附件；彩信已接入系统 API 并完成真机界面冒烟测试，仍需更多不同运营商实网验证。
- **安装包说明**：目前 GitHub Releases 提供的是 debug-signed 测试版 APK，尚未建立正式发布签名密钥与全机型兼容矩阵。

---

## 跨设备云同步（配对流体胶囊）

如果你习惯“备用机插卡收短信、主力机直接看验证码”，可以用它配对自建中继服务器，同步给另一台胶囊短信，或者直接推送到主力机上的 [流体胶囊 (FluidCapsule)](https://github.com/Venompool888/FluidCapsule) 实时胶囊里。

- **默认隐藏入口**：日常不显示、不连网。在应用内「应用图标」选择弹窗里**连续点击当前选中图标 3 次**，即可进入「高级设置 → 云备份与同步」。
- **零信任加密**：设备令牌与 P-256 密钥均存放在 Android Keystore 内；每条短信使用 AES-256-GCM 加密，内容密钥通过 ECDH 分别封装给各接收设备——中继服务器只能看到账户关系、设备名、时间和密文包大小，无法读取短信原文。
- **秒级实时 + 定时兜底**：连接后会启动低优先级 `remoteMessaging` 前台长轮询实现秒级推送，并辅以最小 15 分钟周期的 `JobScheduler`、离线待发队列与开屏手动拉取兜底。

---

## 构建与安装

### 环境要求
- JDK 17 或更新版本 · Android SDK 36+ · Android `platform-tools` (`adb`)

```bash
git clone https://github.com/Venompool888/CapsuleSMS.git
cd CapsuleSMS

# 运行单元测试（无需连接手机）
./gradlew testDebugUnitTest

# 构建 Debug APK（输出在 app/build/outputs/apk/debug/app-debug.apk）
./gradlew assembleDebug

# 覆盖安装到已连接设备
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

安装后打开应用，按提示授予必要权限并设为默认短信应用即可。

---

## 隐私与权限

验证码识别、会话搜索、双卡状态和回收站全部留在设备本地。`INTERNET` 权限只用于用户主动开启的自建云同步服务器。

| 权限 | 用途说明 |
| --- | --- |
| `READ_SMS` / `RECEIVE_SMS` / `SEND_SMS` | 读取系统收件箱、接收并发送普通短信 |
| `RECEIVE_MMS` / `RECEIVE_WAP_PUSH` | 接收彩信通知并通过系统 `SmsManager` 下载附件 |
| `READ_PHONE_STATE` / `READ_PHONE_NUMBERS` | 读取双卡 SIM 标识与本机号码用于选卡发送 |
| `READ_CONTACTS` | 选择联系人发短信并显示联系人名称 |
| `POST_NOTIFICATIONS` | 弹出新短信通知 |
| `INTERNET` / `ACCESS_NETWORK_STATE` | 可选的个人自建云同步服务器连接与网络判断 |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_REMOTE_MESSAGING` | 开启云同步后维持长轮询前台通道 |
| `RECEIVE_BOOT_COMPLETED` | 手机重启后恢复已启用的云同步连接 |

---

## 项目结构

```text
app/src/main/java/io/github/venompool888/capsulesms/
├── MainActivity.java              # 会话列表、聊天详情、撰写、回收站与设置弹窗
├── LauncherIconManager.java       # 桌面自适应图标多样式动态切换
├── sms/
│   ├── OtpParser.java             # 本地保守验证码识别
│   ├── SmsRepository.java         # 系统 SMS / MMS 内容库读写
│   ├── SmsSender.java             # 单条 / 长短信分片与双卡发送
│   ├── SmsStatusReceiver.java     # 发送 / 送达分片回执聚合
│   ├── SmsDeliverReceiver.java    # 默认短信应用接收入口
│   ├── MmsSender.java             # 系统彩信发送与附件封装
│   ├── MmsDeliverReceiver.java    # 彩信到达与系统下载触发
│   ├── MmsDownloadReceiver.java   # 彩信下载结果落库与重试
│   └── TrashStore.java            # 可恢复短信回收站
└── sync/
    ├── CloudSyncActivity.java     # 服务器连接、扫码配对与设备路由
    ├── CloudSyncEngine.java       # 加密上传、拉取去重与落库
    ├── CloudRealtimeService.java  # 前台长轮询与断线重连
    └── CloudCrypto.java           # Android Keystore ECDH + AES-GCM 信封
```

项目刻意保持结构简单透明；底层 MMS PDU 解析与封装基于 AOSP 实现（`android-smsmms`），详见 [第三方声明](THIRD_PARTY_NOTICES.md)。

---

## 路线图

- [x] 默认短信角色、双卡 SMS 收发、长短信与发送/送达回执
- [x] 本地验证码提取、搜索、未读统计与可恢复回收站
- [x] Material 3 Expressive 纯矢量自适应图标与多样式切换
- [x] 可选端到端加密自建云同步（支持配对胶囊短信与流体胶囊）
- [x] MMS 彩信收发、群组收件人与媒体附件预览
- [x] GitHub Actions CI 与测试版 APK 发布
- [ ] 更多运营商下的 MMS 实网兼容性验证
- [ ] 更广泛的机型与系统版本适配矩阵
- [ ] 正式签名发行版流程

---

## 参与贡献与开源协议

欢迎提交 Issue、兼容性反馈或 Pull Request。提交前请附带机型与 Android 版本，并**切勿在截图或日志里包含真实短信内容、验证码、手机号或联系人信息**。

本项目采用 [MIT License](LICENSE) 开源。`OPPO`、`ColorOS`、`Pixel`、`Samsung` 与 `Android` 相关标识均归各自权利人所有，本项目与各官方厂商无隶属或背书关系。
