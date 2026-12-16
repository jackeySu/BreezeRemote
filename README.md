# 随风遥控 · BreezeRemote

把一部带红外发射器的闲置 Android 手机放在空调对面，在电脑上打开 [ac.local:8080](http://ac.local:8080/) 就能调温。空调本身无需联网，家里也不需要常开一台电脑。

**v0.6 测试版** · Android 8.0+ · Java 17 · [MIT](LICENSE)

[下载正式签名 APK](https://github.com/jackeySu/BreezeRemote/releases/latest) · [安装与使用](使用说明.md) · [红外协议](IR.md) · [测试记录](TEST.md) · [参与贡献](CONTRIBUTING.md)

<img align="right" src="docs/web.png" width="278" alt="浏览器遥控面板的模拟模式，制冷 26℃、自动风">

## 第一次使用

准备一部能调用 Android 红外接口的手机，让手机和电脑连接同一个可信的家庭 Wi-Fi。没有红外硬件也可以用模拟模式体验配对和多端同步。

1. 安装 [Release APK](https://github.com/jackeySu/BreezeRemote/releases/latest) 或[从源码构建](#从源码构建)应用，打开「家庭网络」，点击「启动局域网服务」。
2. 电脑访问 [http://ac.local:8080/](http://ac.local:8080/)。打不开时，直接输入手机显示的 IP 网址，或用另一部手机扫码。
3. 在手机上点「生成一次性配对码」，在网页输入六位数字。每个浏览器单独配对，配对码有效期两分钟。
4. 保持**模拟模式**，在网页选择制冷 26℃，点「开机并应用」。手机上应出现同一条模拟记录，此时不会发射红外。
5. 将手机红外端对准空调，选择 COOLIX 并「切换到真实」。先在手机上验证开机、调温、关机，确认有效后点「确认实测通过，允许网页发射」。

授权对所有已配对浏览器生效。可随时在手机上锁定网页发射或撤销单个浏览器。

<br clear="right">

## 能控制什么

| 功能 | 当前支持 | 使用限制 |
| --- | --- | --- |
| 基础控制 | 开关、制冷、制热、自动、除湿、送风 | 温度范围 17–30℃，送风不调温 |
| 风速 | 自动、低、中、高 | 自动和除湿模式固定自动风 |
| COOLIX 独立键 | 上下风、防直吹、ECO | 点击即发，依机型而定。参考机型的左右风需手动调节 |
| COOLIX 定时 | 定时关机 0.5–24 小时，定时开机 30 或 60 分钟 | 实验功能。手机立即发码，空调负责计时。可能改变原设置，取消请用原遥控器 |
| 多端同步 | 手机和多个浏览器共享最近操作，网页每 3 秒刷新 | 发生冲突时先核对新状态，再决定是否重发 |

**兼容性**　开发时参考美的 KFR-26GW/G3-3 和 RN10L3(82S) 遥控器。已有 COOLIX 开机成功的实机反馈，其他机型和扩展指令仍需逐项验证。另提供 MIDEA 48 位基础协议供试验。欢迎提交[兼容性反馈](CONTRIBUTING.md)。

**状态含义**　红外是单向的。页面显示手机上次发送的目标，无法确认空调是否收到，也无法感知原装遥控器做的调整。应用不会在网络超时后自动重发。

## 工作原理

```text
电脑、平板或手机浏览器
        │  家庭 Wi-Fi · HTTP 8080
        ▼
Android 手机 ── 内置网页、配对、状态和诊断
        │  38 kHz 红外
        ▼
      空调室内机
```

网页随 APK 一起安装。手机用 mDNS 发布 `ac.local`，浏览器也能直接访问手机 IP。域名和 IP 属于两个不同的浏览器来源，首次切换需要重新配对。二维码指向 IP 网址。

> **仅在可信局域网使用。** HTTP 明文传输，配对码和令牌可能被同网设备截获。请勿映射到公网。在离开家庭网络前停止服务，避免它在其他 Wi-Fi 上重新监听。详见[安全与隐私](SECURITY.md)。

## 连不上时

先不要点亮手机，分别试域名和手机之前显示的 IP 网址，再对照「运行状态诊断」。

| 现象 | 优先检查 |
| --- | --- |
| IP 能打开，域名打不开 | mDNS 组播、名称冲突和客户端缓存。可以先用 IP |
| 两个地址都打不开 | 手机 IP 是否变化、Wi-Fi 客户端隔离、HTTP 监听状态。若亮屏后恢复，再检查省电策略 |
| 网页有记录，空调没反应 | 是否仍在模拟模式，网页是否已授权，红外端的角度和距离，协议是否匹配 |

前台服务无法保证息屏后始终可达。做[静置测试](使用说明.md)前，先关闭所有遥控网页，避免轮询影响结果。进程存活、HTTP 监听和域名可解析是三个不同的条件。

## 从源码构建

用 Android Studio 打开包含 `settings.gradle` 的目录，或在命令行使用 JDK 17、Android SDK Platform 35 和项目自带的 Gradle Wrapper。指定 `ANDROID_HOME` 或让 Android Studio 生成 `local.properties`。首次构建需要联网下载依赖。

```sh
./gradlew testDebugUnitTest assembleDebug lintDebug
```

Windows PowerShell 使用 `.\gradlew.bat testDebugUnitTest assembleDebug lintDebug`。生成的测试包位于 `app/build/outputs/apk/debug/app-debug.apk`。可复制到手机安装，或在已授权 USB 调试时执行以下命令。

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

自行构建的调试包通常使用不同的签名，无法直接覆盖其他人的构建。卸载会清除配对和本机记录。

## 代码导航

- [MainActivity](app/src/main/java/dev/together/MainActivity.java) 和 [index.html](app/src/main/assets/index.html) 提供手机和浏览器界面。
- [Bridge](app/src/main/java/dev/together/Bridge.java)、[Lan](app/src/main/java/dev/together/Lan.java) 和 [Mdns](app/src/main/java/dev/together/Mdns.java) 负责前台服务、HTTP 和域名发布。
- [Control](app/src/main/java/dev/together/Control.java) 处理配对、授权和并发更新。[IrEncoder](app/src/main/java/dev/together/IrEncoder.java) 生成波形，[AndroidIr](app/src/main/java/dev/together/AndroidIr.java) 调用红外硬件。
- [诊断记录](app/src/main/java/dev/together/Diagnostics.java) 和 [单元测试](app/src/test/java/dev/together) 可用于排查问题。

## 许可与致谢

项目原创代码采用 [MIT](LICENSE) 许可。感谢 IRremoteESP8266 社区提供协议资料与测试向量。依赖及参考资料见[第三方说明](THIRD_PARTY_NOTICES.md)。本项目由社区独立开发，与设备厂商无隶属关系。
