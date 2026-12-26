# SIM 中继 · SIM Relay

[English](README.md) · **简体中文**

把闲置 Android 手机变成一个**电话与短信接收网关**。备用 SIM 卡留在家里，
在外通过 SIP 客户端接打这张卡的电话、接收短信。外拨使用备用卡的真实运营商号码，
不需要开通运营商呼叫转移。

本项目基于 [Voice SIP Agent](https://github.com/sparkcyf/android-voice-sip-agent)
开发，增加了华为 Mate 40 Pro 音频适配、集成短信转发、中文界面和 Asterisk 对接示例。
通过 **Shizuku 获取权限，无需 root**。通话音频依赖手机固件，能安装应用不代表一定能正常通话。

## 界面预览

<table>
  <tr><th>网关总览</th><th>短信接收与状态</th><th>设备与音频</th></tr>
  <tr>
    <td><img src="docs/images/overview.png" width="240" alt="SIM 中继首页：电话和短信状态"></td>
    <td><img src="docs/images/messages.png" width="240" alt="短信页面：待提交队列与服务器接收状态"></td>
    <td><img src="docs/images/device.png" width="240" alt="设备页面：Mate 40 音频配置与 SIM 卡选择"></td>
  </tr>
</table>

以上为实际界面截图，选取了不包含个人手机号、短信正文、凭据或服务器地址的页面。
应用界面目前为中文，仓库提供中英双语文档。

## 功能与范围

| 功能 | 当前范围 |
|---|---|
| 备用卡来电 | SIP 客户端响铃，接听后桥接运营商通话。 |
| 备用卡外拨 | 通过实体 SIM 卡拨号，双向通话，对方看到备用卡的真实号码。 |
| 直接拨号 | 随附 Asterisk 规则支持中国大陆手机号，以及 3–8 位纯数字运营商／公司短号。 |
| 接收短信 | 将启用后收到的新短信转为 SIP MESSAGE，支持中文和换行；**不支持远程发送运营商短信**。 |
| 短信记录 | 手机本地持久化队列；已接受记录保留 7 天，待提交记录保留至成功。不导入系统历史短信。 |
| iPhone 后台 | 已用 Acrobits Softphone 验证锁屏来电和短信通知，依赖其 SIPIS 服务及 Apple APNs。 |
| 网关管理 | 总览、短信、连接、设备、日志五个页面；支持 SIM 卡选择及可展开的高级音频设置。 |
| 远程状态 | 私有网页查看华为健康状态、iPhone 直接／推送代注册，Acrobits 异常和恢复提醒，以及通知实机收件确认。 |

同一时刻只支持**一路蜂窝通话**。公司短号需要备用卡本身具备对应运营商业务，
不代表可以接入任意企业内线。随附规则不包含任意国际号码、带区号固话、USSD 或任意 SIP URI。
网关拒绝 Android 识别出的紧急号码；紧急呼叫请使用正常电话。

## 工作方式

```mermaid
flowchart LR
    Carrier[运营商网络] <-->|电话| Phone[Android SIM 中继 + Shizuku]
    Phone <-->|SIP / 音频| PBX[自建 Asterisk]
    PBX <-->|SIP / 音频| Client[SIP 客户端]
    Carrier -->|收到短信| Phone
    Phone -->|SIP MESSAGE| Relay[Asterisk + Python 短信转发器]
    Relay -->|SIP MESSAGE / SIMPLE| Client
    SIPIS[Acrobits SIPIS] -.->|为休眠客户端代注册| PBX
    SIPIS -.-> APNs[Apple APNs]
    APNs -.->|唤醒 / 通知| Client
```

Android 应用、电话服务器和短信转发器是独立组件。本仓库包含源码及对接片段，
**不是一键安装完整 PBX 的脚本**。已验证的公网连接使用 TLS 传输 SIP 信令、
SDES-SRTP 保护音频；信令使用 TLS 不代表音频也改为 TCP。

自建 PBX 不等于完全不经过第三方推送：iPhone 休眠时，由 Acrobits SIPIS 代注册
SIP 账号，再通过 APNs 通知手机。这需要将该 SIP 账号的凭据提供给 Acrobits。
Acrobits 客户端是独立产品，不包含在本仓库中。其他 SIP 客户端的后台行为需要单独验证。

## 已验证环境

以下是本分支实机测试结果，不是所有机型的兼容保证。

| 项目 | 测试配置／结果 |
|---|---|
| 网关手机 | 华为 Mate 40 Pro，麒麟 9000，NOH-AN00；HarmonyOS 4.2 / Android API 31 |
| 权限 | 非 root，Shizuku 13.6.0 |
| 音频配置 | 直通音频 method 2；关闭全局麦克风静音；关闭听筒静音 |
| 音频隔离 | 固定测试音、回声及实际双向通话通过；测试环境下，对端听不到华为旁边说话的声音 |
| 服务器与客户端 | Asterisk 20；iPhone Acrobits Softphone |
| 电话 | 接听、外拨、备用卡号码显示、正常挂断；iPhone 流量网络及锁屏来电 |
| 短信 | 真实运营商短信、中文／换行、锁屏通知 |
| 拨号 | 直接拨手机号，以及运营商／公司短号 |

早期诊断曾出现一次下行无声，后续通话测试通过。通过测试不代表已经证明长期可用性，
也不能解释所有早期故障。其他机型、固件升级、蓝牙／耳机、扬声器路由变化、多路通话
和网络切换都需要重新验证。上游机型报告不作为本分支的测试结果。

## 使用配置

### Android 网关

1. 使用兼容的 Android 手机，插入可正常通话、收短信的 SIM 卡，并保持网络稳定。
   构建最低版本是 Android 11 / API 30，实际音频兼容性仍取决于设备。
2. 安装并启动 [Shizuku](https://github.com/RikkaApps/Shizuku)，安装本分支构建的应用，
   打开「SIM 中继」，按提示授予 Shizuku、电话、短信及通知等权限。
   同一时刻只运行一个网关应用的通话接管。
3. 在系统电量／后台管理中允许网关和 Shizuku 运行。
   核对网络待机设置：HarmonyOS 4.3 及以下版本，在「设置 → 电池 → 更多电池设置」开启
   **休眠时始终保持网络连接**，保持省电模式关闭。前台服务和 Doze 白名单并不保证 WLAN
   始终连接，参见[华为熄屏断网说明](https://consumer.huawei.com/cn/support/content/zh-cn00413178/)。
   手机重启后，重新启动非 root Shizuku，再打开 SIM 中继检查就绪状态；当前不是无人值守开机恢复方案。
4. 已测试的 Mate 40 Pro 使用直通音频 method 2，并关闭全局麦克风静音和听筒静音。
   请先阅读 [Mate 40 音频说明](docs/MATE40_AUDIO_COMPAT.md)。麦克风静音默认**开启**，
   关闭属于主动选择的适配措施，必须实测本机环境声是否被隔离。

### PBX 与拨号

为网关和远端客户端分别创建独立的认证 SIP 端点。SIM 中继选择 **PJSIP** 协议栈；
内置 UDP 协议栈不是当前验证过的短信／TLS 路线。使用自己的域名、证书和凭据。

| 示例值 | 用途 |
|---|---|
| `sip.example.com:5061`，TLS | PBX 地址占位符，必须替换为自己的服务器 |
| `mate40` | 随附拨号规则中的网关端点名称 |
| `iphone` | 短信转发器中的远端客户端端点名称 |
| `from-mate40` 中的 `601` | 网关来电目标示例，需由 PBX 路由到客户端 |
| `sms` | 已认证网关端点的短信目标 |
| `X-VSA-SIMSLOT=0` | 第一张卡，应用界面显示为「卡 1」 |

这些名称是示例，不是仓库自动创建的账号。网关来电与客户端外拨使用独立的拨号上下文。
使用有效 TLS 证书并匹配 SRTP 设置，不要关闭证书校验来绕过域名不匹配。只开放需要的
SIP 和已配置的媒体端口，并限制只有已认证且获授权的账号可以外拨。

参阅 [Asterisk 拨号与日志轮转说明](server/asterisk/README.md)。规则直接把号码交给 SIM 网关；
`*600` 可用于服务器回声测试，数字 `600` 和 `602` **不再作为固定测试别名**。
拨号及选择联系人后应从 SIP 应用内发起；使用 iOS 普通蜂窝拨号入口，会走 iPhone 自己的卡。

### 接收短信与 iPhone 推送

按 [短信转发器说明](server/sms-relay/README.md) 配置 Python 3、SQLite 及仅监听本机回环
地址的 Asterisk 管理接口（AMI）账号。手机端启用短信接收，目标填 `sms`，客户端启用
SIP MESSAGE / SIMPLE。

Acrobits 来电方式选择 **Push Notifications／推送通知**，匹配 TLS、SDES-SRTP 设置，
并允许 iOS 通知。推送使 iPhone 可以休眠，避免应用为了接电话一直维持 SIP 连接。
实际耗电仍受网络质量、VPN／代理等影响，本项目没有给出电量基准测试结论。

暂停网关会同时暂停电话和短信转发；短信接收仍启用时，新短信先保存在本机，
网关恢复后继续提交。**「服务器已接受」不等于 iPhone 已送达或已读。**
服务器转发器存在接受与持久化之间的窗口，以及崩溃后重复转发的可能，详见
[送达限制](server/sms-relay/README.md#important-delivery-limits)。

### 验证安装

先测 PBX 回声，再向已知测试手机拨号，核对备用卡号码、双向声音、本机环境声隔离和挂断。
随后让远端客户端使用流量并锁屏，分别测试真实来电和短信。更改固件、路由、音频或推送
设置后重新验证。界面中的兼容提示只是配置比对，不是音频隔离检测。

## 从源码构建

使用维护分支 `mate40-audio-compat`。本分支已测试的开发构建为
`0.4.5-mate40-dev-reconnect`，包名为 `io.github.sparkcyf.voicesipagent.fork`。
仓库改名不会改变 Android 应用 ID。

需要 JDK 21、Android SDK platform 37、NDK r28c（`28.2.13676358`），以及用于原生库
构建的 Linux／macOS／WSL 环境，包含 Bash、C/C++ 工具链、SWIG、Make、Perl、curl
和解压／补丁工具。wrapper 固定使用 Gradle 9.6.0，AGP 为 9.4.1；Java 字节码目标为 17。

```sh
git clone --branch mate40-audio-compat https://github.com/HaKuLaMeTAT/sim-relay-android.git
cd sim-relay-android
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_NDK_ROOT="$ANDROID_HOME/ndk/28.2.13676358"

# 全新检出必须执行：下载并校验固定版本的原生依赖。
ABIS=arm64-v8a APP_PLATFORM=android-30 bash sip-pjsua2/native/build-pjsua2.sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

原生脚本构建 PJSIP 2.17、OpenSSL 3.5.9 和 Opus 1.6.1。生成的 JNI 库和 Java 绑定不提交
到 Git。当前应用只打包 `arm64-v8a`。Windows 用户在 WSL 内使用 Linux NDK 构建原生依赖；
如果使用独立检出目录，把 `sip-pjsua2/src/generated` 复制回 Windows 源码目录，
再用 `gradlew.bat` 构建应用。

覆盖升级需要保持原有包名**和签名密钥**，才能保留应用数据。另一台机器生成的 debug
密钥不一定与已安装 APK 一致。正式构建通过私有 Gradle properties 中的 `vsa.signing.*`
配置签名；未配置时，release APK 不带签名。

```sh
./gradlew :sip:test :gateway:test
./gradlew :telephony:testDebugUnitTest :app:testDebugUnitTest
(cd server/sms-relay && python3 -m unittest -v)
(cd server/monitor && python3 -m unittest -v)
```

第一条命令不需要原生库构建。Android／应用测试需要 SDK，应用测试还需要生成的 PJSIP
绑定。单元测试不能代替真实运营商通话验证。

## 远程状态与通知

私有状态网页采用 iOS 风格的分组列表、返回导航与浅色／深色外观，内容分成独立页面：

- **总览**：已监测系统的整体运行状态、设备入口、服务器状态及最近事件。
- **华为网关**：SIP、Shizuku、SIM 准备状态、短信队列、电量和最近上报时间。
- **iPhone**：客户端直接注册、推送代注册及通知实机收件测试。
- **计划维护**：配置每天路由器重启的维护时段，固定使用北京时间。期间暂停华为 SIP
  相关故障提醒，仍显示、记录真实状态；维护结束仍未恢复的已确认故障会补发提醒。
  Shizuku 等独立故障照常提醒。全新部署默认关闭，需自行启用。

手机状态不变时每 **30 分钟**上报一次。SIP 注册就绪状态变化时立即安排 HTTPS 上报，
其他状态变化和失败重试沿用定期检查。系统休眠或网络异常仍可能导致延迟。
仅由 SIP 引起的异常和恢复统一由服务器探测触发推送，网页保留两侧记录。
Shizuku、音频、SIM 卡等独立故障仍单独通知。

PJSIP 注册遇到临时错误时，网关会尝试立即重注册，必要时在空闲时重建 TLS 连接。
首次保持 CPU 唤醒最多 48 秒，两分钟内最多一次。持续异常时，系统唤醒请求按
2、5、10、15 分钟退避，每次最多保持 CPU 唤醒 15 秒。系统可能推迟执行。
恢复或停止网关后会取消唤醒请求并释放锁。正常待机不增加周期唤醒，进程被停止后无法靠此机制自启。

开启监控后，手机在应用私有目录 `no_backup/relay-events.db` 保留约七天的诊断记录，
包括注册错误码和类别、重连耗时、网络变化、屏幕和空闲状态、事件之间的累计休眠时长及上报结果。
启动时及运行期间每小时清理过期记录。日志仅存本机，不上传，不记录原始报错、网络地址、号码、短信正文或凭据。

超过 **45 分钟**未收到上报时，将手机详细状态标记为过期。服务器仍独立检查 SIP，
延长手机上报间隔不会降低 SIP 检查频率。详细状态过期只表示待确认，不判断网关故障；
持续 **90 分钟**未上报才单独提醒“华为状态上报”异常。新鲜上报中的实际运行故障仍按原规则提醒。未新增唤醒锁或精确闹钟；网页在前台每 30 秒刷新，进入后台后暂停自动刷新。

使用 Acrobits 时可配置[双注册](server/asterisk/README.md#acrobits-foreground-and-push-registrations)，
让真机和 SIPIS 同时注册。来电、接收的短信和告警每次只选一个可达目标，
优先选择可达的真机注册，真机注销或不可达时选择可达的 SIPIS。

可选的[私有状态网页](server/monitor/README.md)结合服务器 SIP 探测和 Android 独立 HTTPS
上报。页面区分 iPhone 客户端直接注册与 SIPIS 推送代注册，两者都不代表手机当前一定
联网或允许通知。用户输入测试通知中的确认码，才能记录当次实机收件。网页使用独立口令，
不进行浏览器后台轮询，也不发送运营商短信。

华为仍有有效注册但 SIP 探测失败时，持续 5 分钟才提醒；注册丢失仍为 90 秒。
连续可达 60 秒后才通知恢复；未知状态中断确认窗口，不直接判断掉线。提醒中注明具体原因，
网页在确认前显示待确认状态，且不会用旧的手机正常上报覆盖当前探测失败。

部署、异常／恢复提醒、身份验证与送达限制见[监测服务说明](server/monitor/README.md)。

## 隐私与参考文档

示例只使用占位域名和凭据。真实 SIP 密码、签名密钥、配置导出、短信数据库、日志和私有
部署笔记不要提交到 Git。**配置导出文件包含明文 SIP 密码。**服务器短信数据库含短信正文，
需要限制访问并设置保留策略。TLS／SRTP 保护配置的传输链路，不会阻止参与链路的 PBX
或推送服务处理相关数据。

- [Mate 40 音频适配与测试记录](docs/MATE40_AUDIO_COMPAT.md)
- [直接拨号及 Asterisk 日志轮转](server/asterisk/README.md)
- [只接收短信的转发器及送达限制](server/sms-relay/README.md)
- [继承自上游的技术参考](TECHNICAL.md)
- [第三方组件声明](THIRD_PARTY_NOTICES.md)

感谢 [sparkcyf / Voice SIP Agent](https://github.com/sparkcyf/android-voice-sip-agent)
提供原始网关实现，[Shizuku](https://github.com/RikkaApps/Shizuku) 提供权限能力，
[PJSIP](https://github.com/pjsip/pjproject) 提供 SIP 和媒体组件。本分支增加 Mate 40
兼容设置、短信集成、中文界面和部署示例。本项目不代表上游或第三方产品对本分支作出背书。

## 许可证

原始版权：Copyright (C) 2026 sparkcyf。本分支修改由本仓库贡献者提供。

本程序遵循 GNU 通用公共许可证第 2 版，或由你选择的任何更新版本（GPL-2.0-or-later），
详见 [LICENSE](LICENSE)。保留原项目的特别例外：允许与采用 Apache License 2.0 的
库链接，前提是其余代码遵守 GPL。英文法律声明见 [English README](README.md#license)。

计划维护支持最多 8 个每日时段，每段 1–120 分钟，使用北京时间；可添加、删除，重叠时段按并集生效。旧单时段配置继续有效。
