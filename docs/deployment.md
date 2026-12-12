# 在服务端部署

服务端是接收心跳和告警的常在线主机，可以使用 Windows、Linux 或 macOS。以下命令从项目根目录运行。

受控端使用已签名的 Android APK。已有 APK 时可以直接部署；从源码构建请使用 [Windows 构建脚本](../tools/windows/Build-App.ps1)，依赖见 [Windows 工具说明](../tools/windows/README.md)。构建和运行服务端可以使用不同的电脑。

## 1. 填写本地配置

在运行接收服务的主机上，将项目根目录的 `config.example.json` 复制为同目录的 `config.local.json`，与 `README.md` 同级。例如，项目部署在 `~/scripts/android-remote-guard/` 时，服务端读取 `~/scripts/android-remote-guard/config.local.json`。示例地址均须替换。`server/data/` 用于安装时生成的数据；`tools/windows/config.local.json` 供可选的 Windows 连接工具使用。

| 字段 | 用途 |
|---|---|
| `device_name` | 自定义机器名，显示在受控端、网页和通知标题中 |
| `device_ip` | 控制端可访问的受控端 IPv4 地址，ADB 监听 TCP 5555 |
| `device_serial` | 在已确认身份的设备上执行 `adb shell getprop ro.serialno` 得到的序列号 |
| `read_power_via_adb` | 仅用于兼容 1.8.1 及更早版本，默认 `false`。启用后，服务端收到缺少供电方式的接电心跳时，通过已授权的 ADB 和 root shell 核对。 |
| `server_ips` | 受控端可访问的服务端 IPv4 地址列表，首项优先，也是接收器证书的 IP SAN |

## 2. 安装服务端

准备 Python 3.8+ 和 PATH 中可用的 OpenSSL。将对应系统与架构的 scrcpy 发行包解压至 `server/scrcpy/`，确认包含 adb、scrcpy 和配套的 scrcpy-server。Windows 使用 .exe。macOS 还需 Xcode Command Line Tools 编译桌面通知组件。

| 服务端系统 | 初始化 | 启动与自启 |
|---|---|---|
| Windows | `python server/install.py` | `python server/receiver.py`。需要自启时，可在任务计划程序中以部署用户运行 Python，参数填写 receiver.py 的绝对路径。 |
| Linux | `python3 server/install.py` | `python3 server/receiver.py`。长期运行可交给 systemd，使用相同用户和脚本绝对路径。 |
| macOS | `python3 server/install.py` | 安装程序注册并启动用户级 LaunchAgent，以后登录时自动启动。 |

安装程序在 `server/data/` 生成令牌、证书、密钥和受控端连接配置。使用部署用户的私有目录存放项目，服务端须保持唤醒。从管理页启动 scrcpy 需要图形桌面会话。服务端地址变更时，应更新证书及受控端信任配置。

## 3. 安装并配对受控端

将已签名的 APK 放在服务端项目的 `AndroidGuardApp/build/AndroidRemoteGuard.apk`。覆盖升级时，签名须与已安装版本一致。以下命令从服务端项目根目录执行，将 APK 安装到已获 ADB 授权的手机（也可先用 USB 安装）：

```sh
./server/scrcpy/adb devices -l
./server/scrcpy/adb -s SERIAL install -r AndroidGuardApp/build/AndroidRemoteGuard.apk
```

将 `SERIAL` 替换为上一条命令列出的设备标识。先配置可信 IPv4 网络和 ADB 授权，验证服务端能够连接受控端的 TCP 5555。异地组网可以选用 Tailscale。项目的按键模块**不会配置 ADB 的网络监听或防火墙**。随后从服务端的项目根目录运行（Windows 将 `python3` 换为 `python`）：

```sh
python3 tools/server/provision_device.py
```

该脚本验证序列号，通过已授权的 root shell 将接收证书、令牌和设备配置放入应用私有目录，并安装 `AndroidGuardModule/` 到 Magisk 模块目录。受控端重启后模块生效。完整流程已在 Android 9 设备上验证。更换设备后请逐项实测。

### 适配按键和电源

模块 1.7 起默认自动识别，无需修改脚本。先实测电源键、Home、返回、任务键和插拔线，再用 scrcpy 操作，确认不会误报。没有实体导航键的设备可能不会产生这些按键事件。启动时选用的电池和 USB 节点记录在 `/data/adb/devicewatch-history/hardware.log`。

如果自动识别不符合预期，可在手机的 `/data/adb/modules/devicewatch_keys/` 下用 root 权限创建以下纯文本文件，使用 LF 换行。配对工具不会覆盖这些文件。修改后重启生效，删除对应文件并重启即可恢复自动识别。

- `key-devices.txt` 每行填写一个完整的输入设备名称，包含空格时也不加引号。用 `getevent -ip` 查看名称和按键能力。只填写确认属于实体按键的驱动。文件存在时只接受列出的名称，空文件关闭按键提醒。自动模式根据实际收到的按键码、驱动名称、总线和设备路径筛选，排除常见远控、外接和虚拟输入，并保留已知的内置虚拟按键驱动。
- `usb-node.txt` 只填一行相对于 `/sys/class/power_supply/` 的路径，例如 `usb/present`。自动模式优先读取该节点，再寻找其他 USB 类型的 `present`。如果只能读取 `online`，先确认暂停充电时仍为 1、拔线时变为 0，再手动指定，例如 `usb/online`。找不到可用节点时跳过插拔提醒，电量心跳独立运行。

## 4. 验证与使用

在服务端浏览器打开 `http://127.0.0.1:18762/`。在通知端安装 Server酱³，点击管理页右上角的「设置」，保存对应 SendKey。心跳超时和电量阈值也在这一页调整。macOS 如需桌面提醒，请允许「受控端 布防」系统通知。在受控端点「向服务端发送测试通知」，核对网页日志及通知端收件情况。

首页左侧显示布防状态、最近上报时间、电量百分比、供电方式和曲线，可以暂停或开始布防、启动服务端桌面上的远控窗口。右侧显示通知日志，可以标为已读或清除。窄屏上通知位于电量曲线下方。

### 电量与供电方式

受控端应用 1.9.0 起，电量和供电方式通过同一条 HTTPS 心跳或布防状态确认上报。服务端收到带供电方式的消息后直接保存，无需通过 ADB 回查。撤防后暂停定期采样。

识别「旁路供电」需要 AndroidGuardModule 1.6 或以上版本。先安装应用，再部署模块并重启受控端。模块在启动和开关变化时将驱动状态通知应用。应用结合系统电池状态判断「充电」「旁路供电」或「电池供电」，无法确认时上报未知。单凭接电但未充电的状态，无法区分旁路、充满和温控暂停。

最近 24 小时的电量曲线按供电方式分色。旁路供电表示外部输入可用、充电已暂停且已核对旁路开关。负载超过电源能力时，电池仍可能短时补充供电。ADB 不可达、驱动信息不足或旧记录缺少模式时，页面仍显示已有电量，未确认的区段显示为灰色。供电方式以采样时刻为准，两次心跳间的短暂变化可能不会被记录。

## 可选：在另一台 Windows 电脑上操作

[Windows 工具说明](../tools/windows/README.md)列出了连接受控端、打开管理页、构建 APK 和编译来电开机程序的入口。服务端日常运行无需启动这些工具。

## 注意事项

需要在长时间停电后自行开机的受控端，可以单独部署[关机接电自动开机组件](../AndroidGuardChargerBoot/)。它需要解锁的 bootloader 和匹配的固件。常规配对和服务端安装均可独立完成。部署后用实际墙充验证一次完整的关机、接电、VPN 恢复和新心跳上报。

- **后台运行**：在受控端允许布防应用持续后台运行。实测 MIUI 的自动省电策略会强停已布防的前台服务，可在该应用的省电策略中选择「无限制」。部署后锁屏静置并检查服务端心跳，再拿起设备验证移动提醒。

- **无人值守冷启动**：本方案在开机首次解锁后启动布防与网络组件。如果现场没有人解锁，而你需要重启后自动恢复，部署时应移除受控端的系统锁屏 PIN、图案或密码，并实测一次断电重启。移除系统凭据会降低设备遗失时的数据保护；第三方锁屏不能提供相同的加密保护。
- **root 与模块**：完整部署需要受控端已 root，并安装本项目的 Magisk 模块。仅装 APK 无法采集模块提供的实体按键及物理插拔线事件。请保留可恢复的本地管理方式。
- **网络与权限**：将网络 ADB 限制到可信网络接口及已授权的管理设备。不要向公共 Wi-Fi 或公网开放 5555。心跳上报另用 TLS 端口 18761；管理页只监听回环地址。
- **数据与恢复**：受控端本地 SQLite 保留未获确认的告警，服务恢复后按事件 ID 去重补传。服务端数据库、私钥及 SendKey 位于 `server/data/`，请私下备份。两端时钟应开启自动校时。

## 可选的 ACC 旁路供电

配对工具会把[旁路脚本](../AndroidGuardModule/acc-bypass.sh)放入受控端模块目录。默认关闭。已实测的组合是 `sagit`、MIUI `V11.0.5.0.PCACNXM` 和 Advanced Charging Controller（ACC）`v2023.10.16`。此组合保留原先的启用方式。

模块 1.7 起，其他机型、系统和 ACC 版本可先在手机的 root shell 中运行只读检查。此检查不会写入充电开关。

```sh
sh /data/adb/modules/devicewatch_keys/acc-bypass.sh
```

检查会显示设备代号、系统版本及控制节点是否可用。即使检查通过，也只能说明节点存在且当前读数符合预期。请先核实内核使用相同的 `CHG_DISABLE` 控制含义、ACC 使用兼容的 `chargingSwitch` 配置格式。未核实的设备请保留 ACC 原有策略。该选项只影响充电控制，不放宽关机接电启动镜像的校验。

启用前备份 `/data/adb/vr25/acc-data/config.txt`。在已有 ACC 配置的 `capacity` 数组中将第 3、4 项分别设为恢复和暂停电量，例如 `50 60`。保留原有的充电开关设置作为后备。在配置末尾添加下面这一行，使用 LF 换行。对于实测组合以外的版本，确认兼容后还需在这行**之前**单独添加 `guardBypassDevice=设备代号`，将设备代号替换为检查输出的实际值。未指定或代号不匹配时保留原有开关。系统、内核或 ACC 升级前先移除手动指定项，重新核实兼容性。

```sh
: guard-bypass; if [ -r /data/adb/modules/devicewatch_keys/acc-bypass.sh ]; then . /data/adb/modules/devicewatch_keys/acc-bypass.sh; fi
```

ACC 后台服务读取策略时，脚本检查设备、固件及内核开关。条件匹配后，ACC 暂停充电时只禁止电池充电，外部电源继续供电。达到恢复条件时将充电控制交回系统。电量已超过上限时，旁路会让电量维持在当前值附近。拔电后由电池供电，负载超过电源能力时电池也会补充供电。

验证时接入日常使用的电源，在暂停充电期间观察 `/sys/class/power_supply/battery/` 下的 `input_suspend` 为 0，`current_now` 在轻负载下持续接近 0，且 `/sys/kernel/debug/pmic-votable/CHG_DISABLE/force_active` 为 1。恢复充电时后者应回到 0。更新系统或 ACC 后需重新验证。若要撤销，恢复备份的 ACC 配置并重启受控端，让内核清除临时开关。

## 可选的第二层 PIN 锁

受控端应用 1.8 起可在主界面设置 6–12 位本地 PIN。需要授予悬浮窗权限。自定义键盘每输入一位显示一个星号，数字始终隐藏。点 ✓ 提交，点 ← 删除最后一位及对应星号。启用、熄屏或布防服务重新启动后会出现锁面板。通过验证后可在主界面关闭此功能。PIN 验证失败会进入已有告警缓存与推送流程，撤防时也会上报。错误次数越多，重试等待越长。

第二层锁用于遮挡普通应用界面。Android 将悬浮窗放在部分系统界面之下；系统设置、通知栏、强停、root 和启动阶段均属于它的保护边界。它不能提供 Android 系统凭据的数据加密保护。

Windows 连接脚本和服务端网页远控都支持自动认证。启用 PIN 前，每台控制电脑先使用自己的已授权 ADB，核对受控端序列号，再运行一次：

```sh
python tools/remote_session.py adb DEVICE_IP:5555 --pair
```

将 adb 换成当前使用的 adb 路径，DEVICE_IP 换成受控端地址；macOS 和 Linux 可用 python3。配对需要已授权的 root shell。每台电脑独立生成随机密钥，副本保存在该用户的 ~/.android-remote-guard/ 和手机应用私有目录。不要分享这些文件。通过随机挑战和 HMAC 验证后打开 scrcpy，运行期间每 8 秒续期，退出时立即重新上锁，意外断联约 30 秒后恢复锁面板。远控使用同一物理显示会话，授权期间现场屏幕也可能显示内容。
