# Android 被控端开发与验证

基线为 3d0d3fe01。当前提交只在独立测试中调用 SurfaceEncoder。正式会话仍使用原始帧路径。

## 数据流与实施顺序

1. MainService.startCapture 通过 MediaProjection 和 VirtualDisplay 输出到 ImageReader。libs/scrap/src/common/android.rs 的 Capturer.frame 取 RGBA，src/server/video_service.rs 负责会话编码和分发。MainService 中旧 VP9 回调的发送语句已被注释。先独立验证硬件 Surface、动态码率、关键帧和解码，再接入会话。
2. 保留 BootReceiver 的用户开关和权限检查。Android 15 以上从开机广播启动时只初始化原有服务。前台通知引导用户回到应用批准采集。系统撤销投屏后继续走原有回调，停止采集并更新通知。
3. 待实现的接入点是 RustDesk 已授权会话的编码选择。仅当本地可用且协商为 AVC 或 HEVC 时才可选择对应的 Surface。切换分辨率需要同步显示尺寸、输入坐标和关键帧。需要验证旋转、重复连接、会话停止及授权撤销。保留现有认证、加密、访问控制及不支持该编码时的原始帧路径。
4. 接入后使用官方客户端分别验证直连、hbbs 注册和 hbbr 中继。检查拒绝授权、断网重连、停止服务及重启后的实际状态。当前没有这些端到端结果。

[Genymobile/scrcpy](https://github.com/Genymobile/scrcpy) 使用 Surface 输入硬编。
[Borealin 的实现](https://github.com/Borealin/rustdesk-android-bridge/tree/fb40442b3037151e6279942ef4beaf0e9c1aa643) 是电脑端代理。此处不引入其独立协议实现。

## 系统限制与设置

- Android 10 起，投屏期间应使用 mediaProjection 类型前台服务。[投屏文档](https://developer.android.com/media/grow/media-projection)
- Android 12 起，后台启动前台服务受限。Android 13 起，拒绝通知权限会影响通知栏中的引导。[后台启动限制](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)和[通知权限](https://developer.android.com/develop/ui/views/notifications/notification-permission)
- Android 14 起，面向 API 34 以上时每个新投屏会话都需要授权。不能重用已消费的令牌。Android 15 起，面向 API 35 以上时禁止从开机广播启动投屏类型前台服务。[Android 15 变更](https://developer.android.com/about/versions/15/behavior-changes-15#boot-completed)
- [Direct Boot](https://developer.android.com/privacy-and-security/direct-boot) 期间无法读取凭据加密存储。当前 MainApplication 初始化 FFI，MainService 读取应用配置。未启用首次解锁前启动，也未迁移凭据。
- 在 RustDesk 设置中启用开机启动，按提示检查电池优化和悬浮窗权限。在系统应用详情中允许通知。若设备另设自启动、关联启动或后台耗电管理，在系统设置搜索这些名称并检查 RustDesk 的权限。厂商菜单及效果未逐机验证。重启解锁后检查前台通知，打开应用批准屏幕采集。如需触控，在无障碍设置检查 RustDesk 服务。撤销投屏后需重新同意。

## 独立硬编测试

需要 adb、kotlinc、Java、ffmpeg、ffprobe。设置 ANDROID_JAR 为 Android 平台 android.jar，D8_JAR 为构建工具 lib/d8.jar，KOTLIN_STDLIB 为 kotlin-stdlib 2.1 JAR。用 bash flutter/android/tools/test-encoder.sh DEVICE_SERIAL 60 运行，最后一个参数取设备当前刷新率。测试使用合成画面，无需应用授权，不读取手机屏幕。仅在临时目录写入测试文件。

Pixel 3，Android 12，60 Hz。请求 120 FPS，四组限为 60。每组约四秒，第二秒末请求关键帧并将目标从 6 调到 2 Mbps。两个采样窗口相对首帧分别为 0.5–1.5 秒与 2.5–3.5 秒。实际帧率以首尾编码时间戳计算。

| 编码 | 尺寸 | 解码帧数 | FPS | 实测 Mbps |
| --- | --- | ---: | ---: | ---: |
| AVC | 640×1280 | 218 | 56.90 | 6.08 → 1.37 |
| AVC | 960×1920 | 239 | 59.88 | 6.88 → 1.59 |
| HEVC | 640×1280 | 238 | 59.59 | 5.75 → 2.07 |
| HEVC | 960×1920 | 238 | 59.62 | 5.80 → 2.01 |

每组输出两个关键帧，FFmpeg 解码帧数与编码帧数一致。该结果限于局部随机纹理，不能推断实屏帧率、端到端时延、零拷贝或持续负载表现。早期默认码控下全屏噪声的 AVC 码率未明显下降，最终配置优先 CBR，未复测全屏噪声。

## ARM64 调试包

临时构建副本使用 Flutter 3.24.5、JDK 17、Gradle 8.11.1、API 36 和 Build Tools 35.0.0。桥接文件与 ARM64 的 librustdesk.so、libc++_shared.so 来自[同一提交的上游构建](https://github.com/rustdesk/rustdesk/actions/runs/52868403687)的 bridge-artifact 和 ARM64 APK。该工作流整体失败，所列产物可下载。没有重新编译 Rust 或运行桥接生成器。

临时副本直接指向经 Cargo.lock 校验的 rustls-platform-verifier-android 0.1.1 Maven 目录，Gradle 使用 bin 分发包，库插件除 package_info_plus 用 API 33 外统一用 API 36。使用 flutter pub get --enforce-lockfile 和 flutter build apk --no-pub --debug --target-platform android-arm64 --split-per-abi。构建配置未写回仓库。

Pixel 3 首次安装成功。am start -W 返回 ok，等待 3056 ms，启动状态 UNKNOWN。随后检查进程仍在，崩溃缓冲区最近 100 行无该包记录。未验证交互、授权通知、重启和远程会话。

## Pixel 3 上的 NV12 花屏回归测试

实际连接使用 Android 端 FFmpeg 的 MediaCodec 字节缓冲区路径，Mac 日志显示 H.265。采集尺寸 1080×2160，补丁 0011 把编码尺寸对齐到 1088×2176。高通编码器报告的输入行跨度为 1152 字节，原 copy_frame_to_buffer 将 1088 当成行跨度，也把 UV 平面起点算早了。0016 按输入格式计算行跨度和 UV 偏移，保留原裁剪尺寸并检查缓冲区容量。

在 Android NDK r28c 下交叉编译 FFmpeg 7.1.1，原版应用 0005、0011，修复版再应用 0016。为独立测试启用 jni、mediacodec、h264_mediacodec 和 hevc_mediacodec 编码器以及 h264_metadata、hevc_metadata、extract_extradata 位流过滤器。将 NDK LLVM bin 加入 PATH，在仓库根目录运行以下命令。第二个参数指向包含静态库和头文件的 FFmpeg 源内构建目录。

```sh
bash flutter/android/tools/test-nv12.sh DEVICE_SERIAL /absolute/path/to/FFmpeg-n7.1.1
```

测试使用 Pixel 3 的 c2.qti 编码器输出左右明暗分区图，检查解码首帧尺寸与分界线。原版 H.264 错分 1,163,941 个像素，H.265 错分 1,164,063 个像素。修复版均为 0 / 2,332,800。脚本使用 NDK 路径，另外用临时 JVM 加载器验证了 JNI 路径，结果一致。这些是亮度分类结果，不能说明有损编码逐字节无损。当前安装的调试包使用上游预编译库，不包含 0016，手机暂时关闭硬件编解码。
