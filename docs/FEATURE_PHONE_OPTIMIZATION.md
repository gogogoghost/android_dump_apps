# OrangeOS 功能机优化与新机移植验收标准

以待机、接打电话、联系人、短信、输入和闹钟为第一优先级。用户按结束键要能迅速回到桌面，再次打开常用应用能续接。后台播放、推送、下载、通话和闹钟必须可用。保留短信草稿和文件选择状态。先记录原系统，再逐项调参，最后在实际签名镜像上重复测试。

## 1. 先确认系统真正执行的配置

| 检查项 | Argon · Android 8.1 Go | Weeknd · Android 10 Go |
| --- | --- | --- |
| 缓存进程上限 / 空进程上限 | 16 / 8 | 16 / 8 |
| 进程上限入口 | `ro.vendor.qti.sys.fw.bg_apps_limit=16` | `ro.sys.fw.bg_apps_limit=16`，配套修改 ActivityManagerConstants 的默认值 |
| 最近任务截图 | `persist.enable_task_snapshots=false` | `ro.keypad.task_snapshots=false`，TaskSnapshotController 同时跳过生成和旧图恢复 |
| zRAM 现有配置 | 256 MiB，lz4 | 384 MiB，zstd |
| 设备资源覆盖 | `device/nokia/argon/overlay` | `device/nokia/weeknd/overlay` |

两机均开启 `ro.config.low_ram=true`，`ro.config.max_starting_bg=2` 限制并发启动的后台服务。关闭 `config_supportsMultiWindow` 和 `config_supportsSplitScreenMultiWindow`，`config_extraFreeKbytesAbsolute=8192` 给前台分配留余量。共享主题取消任务和页面切换动画，Weeknd 另设 `config_disableTransitionAnimation=true`。保留焦点、音量反馈和用户的动画设置。

在新分支查清 ActivityManagerConstants 的取值顺序。Oreo 的高通分支读取厂商属性，Android 10 需显式接入产品默认值。开发者选项、全局设置、DeviceConfig 和已保存的 persist 属性都可能覆盖默认值。以下命令在已授权的主机执行。多台手机必须先指定序列号。

~~~sh
adb devices -l
export ANDROID_SERIAL=替换为目标设备序列号
adb shell getprop ro.build.fingerprint
adb shell getprop ro.config.low_ram
adb shell settings get global activity_manager_constants
adb shell dumpsys activity settings | grep CUR_MAX
adb shell dumpsys activity oom | grep -c 'cached=true'
adb shell dumpsys window | grep -c 'snapshot=TaskSnapshot'
adb shell 'cat /proc/meminfo /proc/swaps /sys/block/zram0/{disksize,comp_algorithm,mm_stat,io_stat}'
adb shell 'cat /proc/sys/vm/extra_free_kbytes /proc/sys/vm/swappiness /proc/sys/vm/page-cluster'
# 仅适用于提供 DeviceConfig 的版本
adb shell device_config get activity_manager max_cached_processes
~~~

以 `CUR_MAX_CACHED_PROCESSES` 和 `CUR_MAX_EMPTY_PROCESSES` 为准。空进程计入缓存预算。先按目标机实测对比几档上限，例如 8、12、16、原值。每次只改一项，记录并还原已有覆盖值，原先为空时删除测试覆盖。重启后再次验收。遇到反复冷启动就回升一档。禁止用定时杀进程、永久禁止后台、强制结束任务来换取空闲内存。

两机运行时 `swappiness=100`、`page-cluster=0`。厂商启动脚本可能覆盖早期设置。检查内核使用的回收机制、压缩算法、CPU 负担和分配等待，再决定新设备的参数。`mm_stat` 第三项为 zRAM 实际占用字节，`io_stat` 第二项是累计写入失败，按测试前后差值判断。交换空间用量和物理占用分开记录。

## 2. 共享应用的资源生命周期

- 桌面复用待机界面，按需初始化相机相关资源，在内存紧张时清理可重建的图标缓存。返回列表时保持选中项和滚动位置。
- 短任务用 `KeypadWorker.serial` 按序执行，各队列空闲 15 秒后释放工作线程。短信到达和发送结果要完整处理，不能丢弃排队任务。
- 输入法按需加载词典，以紧凑字节和整数偏移查找候选，限制同时驻留的语言。改动前后比较候选、顺序、拼音、词频与用户学习加权结果。
- 浏览器进入后台暂停网页，返回恢复。主页或阅读模式离开时释放不用的 WebView，等待文件选择期间保留它。检查返回、上传、下载及输入内容。
- 设备差异放在产品属性、资源覆盖、键位和框架补丁中。共用 `android_dumb_apps`，SystemUI 编译时匹配目标系统隐藏接口，Argon 用 API 27，Weeknd 用 API 29。

## 3. 音量、翻盖与 Recovery

用 `adb shell getevent -lp` 和 `adb shell getevent -lt` 核对设备名、扫描码、按下及释放，再核对实际加载的键位文件。Weeknd 的音量加来自 `soc:gpio_keys` 的 115，音量减来自 `qpnp_pon` 的 114，分别对应 `soc_gpio_keys.kl` 与 `qpnp_pon.kl`。只注入 Android 键码会绕过这一步。

1. 桌面、应用、输入法符号页和锁屏均应放行音量键。按一次只变化一格，长按连续调整。AudioService 决定音频流，带 `ro.keypad.form_factor` 的设备首按即调整。用 `adb shell dumpsys audio` 核对 `mVolumeController`、流和档位。
2. 共享 SystemUI 通过 `IVolumeController` 读取真实档位。主屏顶部显示类型、数值和橙色进度条，不抢按键焦点，末次调整约 1.6 秒后消失。检查静音、振动、边界值、耳机安全警告及中英文布局。
3. 翻盖机合盖后主屏熄灭，内部按键被拦截。空闲时侧键只唤醒附屏概览约 7 秒。播放或通话时可调音量，附屏显示档位约 2 秒。来电优先，可按音量键消铃。开盖立即关闭附屏，再交给主屏。实测快速开合、开机合盖、休眠唤醒和拔掉 USB 后的行为，确认两屏永不同时点亮。
4. 使用本项目源码构建的 Recovery，核对启动标识、方向键、确定、返回、更新和重启路径。仅用主屏，禁止启动附屏服务。调试镜像只预置指定主机的 ADB 公钥，保留 `ro.adb.secure=1`，发布镜像排除本机授权。

## 4. 可重复的测试与回退

在共享仓库执行。默认只读采样。`--rounds` 会切换前台，先保存当前工作，开盖并保持亮屏。测试结束还原原来的亮屏、音量和开发者设置。

~~~sh
scripts/test-cover.sh
scripts/test-dictionaries.sh
scripts/profile-keypad.py > idle.jsonl
# 两台参考机均为 16，新机替换成自己的预期值
scripts/profile-keypad.py --expect-cache 16 --rounds 2 > profile.jsonl
adb shell logcat -b crash -d
adb shell logcat -b events -d -s am_proc_start am_kill am_crash am_anr
~~~

每轮 13 次打开应用，每次回桌面。路径为电话 → 联系人 → 信息 → 电话 → 信息 → 时钟 → 计算器 → 日历 → 文件 → 设置 → 联系人 → 电话 → 信息。记录冷机首轮和连续热轮。`am start -W` 的 WaitTime 中位数反映启动等待，不能直接代表按键到画面的延迟。Oreo 没有 LaunchState 时冷启动记为未知。对比相同启动条件，复测异常值。

验收时检查每次启动的前台组件、桌面等待、冷启动次数、缓存和空进程上限、任务截图数、可用内存、换入换出、分配等待和 zRAM 错误增量。截图应为零，写入失败无新增，无应用崩溃、ANR、重启或常用应用持续重载。另用真实 SIM、耳机和蓝牙验收来去电、短信、响铃、后台播放及闹钟。自动切换不会拨号或发送短信。

升级前核对机型、分区映射和大小、签名证书、版本号及已有 `/data/app` 更新。保存可回退的同签名镜像和用户数据备份。只在启动镜像和内核模块兼容时单独更新 system，刷后校验写入区间，核对 `pm path` 和实际运行版本。发生回归先还原测试覆盖，再逐项撤回相关修改并以相同负载复测，保留旧版可用的自编译 Recovery。

## 5. 本轮实机参考结果

两台设备原先生效的缓存上限均为 32。将上限调到 12 时，可保留的普通缓存应用名额只有 6 个。在 8 个应用间循环，Weeknd 连续三轮每轮冷启动 8 次，Argon 的事件日志也出现 `cached #7` 并重新启动电话、联系人和信息。上限调到 16 后，两台设备都能完成第二轮复用。以下为同一条路径的第二轮，单位为毫秒。

| 机型 | 上限 | 应用启动中位数 | 回桌面中位数 | 任务截图数 | 新增 zRAM 写入失败 |
| --- | ---: | ---: | ---: | ---: | ---: |
| Argon | 12 | 655 | 298 | 0 | 0 |
| Argon | 16 | 309 | 276 | 0 | 0 |
| Weeknd | 12 | 375 | 105 | 0 | 0 |
| Weeknd | 16 | 114 | 77 | 0 | 0 |

Argon 在同一签名版上通过 `activity_manager_constants` 调整到 16，最后一轮事件日志没有新增这 8 个应用的进程启动。源码默认值也改为 16。以后升级到默认 16 的镜像，可在确认该设置只有本次 `max_cached_processes=16` 一项时用 `adb shell settings delete global activity_manager_constants` 清掉覆盖，再复核实际上限。Weeknd 使用镜像默认值，首轮 8 次冷启动，第二轮 0 次。这组数据用于识别过度回收，不能外推为所有场景的加速比例。

![Weeknd 主屏音量反馈，媒体音量 9/15](weeknd-volume.png)
