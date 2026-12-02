# 关机接电自动开机

适用于停电后仍需恢复远程控制的受控端。设备关机时插上墙充，原厂充电程序先运行。这个组件随它一起启动，在检测到外部供电且电量达到 **10%** 后，等待约 **3 秒**再读一次。两次均满足条件，便请求手机正常重启。条件不足时约每 30 秒再检查一次。正常使用手机时，这项服务不会周期性唤醒设备。

| 已验证项目 | 结果 |
|---|---|
| 设备与软件 | 小米 6（设备代号 `sagit`），Android 9，MIUI `V11.0.5.0.PCACNXM`，Magisk 31.1 |
| 墙充测试 | 手机未接电时关机，插上墙充，全程未按键。设备自行进入 Android，Tailscale 恢复连接，服务端收到新心跳和电量样本 |
| 低电量边界 | 实测关机前约 95%。从电池耗尽开始一直充到 10% 的完整过程尚待实测 |

开机后的联网、VPN 自启和布防上报沿用原有配置。系统首次解锁会影响这些服务，部署前请核对[无人值守重启与本地锁屏](../README.md#无人值守重启与本地锁屏)。组件按供电状态工作，因此手动关机后再接墙充，也会触发相同行为。

## 工作原理

启动镜像 `boot` 中的 `init.rc` 定义了关机充电时该启动哪些服务。[充电启动规则](charger.rc)把一个[独立小程序](sagit-charge-start.c)加入原厂的 `charger` 服务组，使用原厂充电服务的权限。程序确认系统处在 `charger` 模式，读取 USB 在位状态和电池百分比，达到条件后通过内核请求正常重启。整个判断在 Android 应用和网络服务启动之前完成。

这是单独制作的设备启动镜像。日常安装布防 APK、Magisk 按键模块或服务端时均无需安装它。其他设备需要单独核对启动镜像布局、充电服务、权限、电量节点和引导程序的重启行为。

## 为自己的设备制作镜像

以下步骤在项目根目录的 PowerShell 7.3+ 中执行。准备好 Android Platform Tools（`adb`、`fastboot`）、NDK 27.2.12479018、已解锁的 bootloader，以及通过 USB 授权给这台电脑的 root shell。先确认能通过按键进入 fastboot，且电脑能识别设备。全程使用同一台设备制作、测试和恢复镜像。

1. 设置 `ANDROID_NDK_HOME` 为 NDK 安装目录，或将该版本安装在 `ANDROID_HOME/ndk/` 下。编译小程序并准备临时目录。

   ```powershell
   $ErrorActionPreference = 'Stop'
   $PSNativeCommandUseErrorActionPreference = $true
   ./tools/windows/Build-ChargerHelper.ps1
   $component = './AndroidGuardChargerBoot'
   $serial = (adb -d get-serialno).Trim()
   $stage = (adb -s $serial shell mktemp -d /data/local/tmp/guard-charger.XXXXXX).Trim()
   adb -s $serial push "$component/charger.rc" "$component/prepare-image.sh" "$component/build/sagit-charge-start" "$stage/"
   adb -s $serial shell chmod 755 "$stage/sagit-charge-start"
   ```

2. 准备脚本会复制手机当前的整个 `boot` 分区，核对副本的 SHA-256，并检查固件版本和原厂启动规则是否匹配，再生成候选镜像。若要在已经安装过本组件的手机上复现构建，可在运行脚本**之前**把这台设备同版本的原备份推送到 `$stage/input.img`。脚本会以它作为输入。

   ```powershell
   adb -s $serial shell "su -c 'sh $stage/prepare-image.sh'"
   $backup = New-Item -ItemType Directory -Force "./private/charger-boot/$(New-Guid)"
   adb -s $serial pull "$stage/images/original.img" "$backup/original.img"
   adb -s $serial pull "$stage/images/candidate.img" "$backup/candidate.img"
   Get-FileHash "$backup/original.img", "$backup/candidate.img"
   $backup.FullName
   ```

   核对电脑上两个文件的 SHA-256 和手机输出的对应值，记下备份目录。恢复时需要其中的 `original.img`。

## 临时试启动、安装和验收

先进入 fastboot，把候选镜像临时加载到内存。

```powershell
adb -s $serial reboot bootloader
fastboot devices
fastboot -s $serial boot "$backup/candidate.img"
```

等手机正常开机后，以下第一条应返回 `1`，第二条应能显示 USB 在位情况、电量和是否达到开机条件。临时开机可以验证系统和 root 正常，验证关机接电还需要把镜像写入手机。

```powershell
adb -s $serial shell getprop sys.boot_completed
adb -s $serial shell "su -c '/sagit-charge-start --check'"
```

确认备份可用、临时试启动通过，并核对 fastboot 序列号后，仅写入 `boot`。写入成功后重启，回读的 SHA-256 应与电脑上的 `candidate.img` 相同。

```powershell
adb -s $serial reboot bootloader
fastboot -s $serial flash boot "$backup/candidate.img"
fastboot -s $serial reboot
# 等待手机正常启动
adb -s $serial shell "su -c 'sha256sum /dev/block/bootdevice/by-name/boot'"
```

实测时先确认已布防、VPN 在线，并记下服务端最新心跳时间。拔掉 USB，让手机在未接电的状态下彻底关机，再只接墙充，全程不按键。分别确认手机进入 Android、远程 ADB 可用、服务端收到**关机之后**的新电量样本。撤防状态下应用会暂停心跳。

## 恢复

接上 USB，在关机状态按住音量减和电源键进入 fastboot。使用**这台设备本次修改前**的 `original.img`，核对它的哈希及设备序列号，再执行下列操作。若已关闭之前的终端，先重新设置 `$serial` 和 `$backup` 为记下的序列号和备份目录。

```powershell
fastboot devices
Get-FileHash "$backup/original.img"
fastboot -s $serial flash boot "$backup/original.img"
fastboot -s $serial reboot
```

系统更新或重新安装 Magisk 可能替换启动镜像。请按新固件重新核对兼容性，并保留与它匹配的新备份。
