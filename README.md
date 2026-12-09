# 音量条屏蔽（Volume Bar Hider）v1.1

一个只处理音量条的 LSPosed 模块：**隐藏 ColorOS / 一加按音量键时弹出的音量条**。

- 默认：始终屏蔽音量条。
- 可选：**只在指定应用处于前台时屏蔽**；切到其它应用或退出该应用后，下一次按音量键自动恢复显示。
- 音量键仍然可以调节音量，媒体、通话、铃声/振动都正常。
- 不修改系统 APK，不修改音频服务。
- 不影响控制中心里的音量滑块、通知栏媒体控制等其它 UI。
- 模块内提供应用选择器和「重启系统界面」按钮。

> 这里的“音量条”指按音量键时出现的浮层（音量面板），不是控制中心里的音量滑块。

---

## 已编译的 APK

仓库内附带了一个已经构建好的 debug 签名 APK：

```text
dist/VolumeBarHider-v1.1-debug.apk
```

SHA-256：

```text
6EC2E1829A080FABFF3F1C65C28DFBBF198310CD41617122006040B33A39ADC5
```

该 APK 已在本机用 JDK 17 + Gradle 8.9 + Android SDK 35 编译通过；**尚未在具体一加机型上做真机运行验证**。如果安装后无效，请按“验证是否生效”和“适配其它 ColorOS / ROM”两节排查。

> `dist` 里是 debug 签名。你自己重新构建的 debug APK 可能使用不同的 debug keystore；如果要覆盖安装，先卸载旧版再装。

---

## 功能

1. **始终屏蔽**（默认）
   - 按音量键时音量条不出现，音量仍然变化。

2. **仅在指定应用前台时屏蔽**
   - 打开模块 App，开启「仅在指定应用前台时屏蔽」。
   - 点「选择应用」，从列表中选择目标应用（也可以手动输入包名）。
   - 目标应用在前台时：音量条被屏蔽。
   - 切到其它应用、回到桌面、或关闭目标应用后：下一次按音量键，音量条恢复显示。
   - 不是轮询，只在音量条即将显示时检查一次前台应用，平时没有额外耗电。

3. **重启系统界面**
   - 模块 App 内点「重启系统界面」，通过 Root 结束 `com.android.systemui` 进程，系统会自动拉起。
   - 修改了 Hook 相关配置后，如果不想重启整机，可以用这个按钮。

4. **adb 全局开关**
   - 保留原来的 `volume_bar_hider_enabled` 全局开关，可临时关闭整个模块。

---

## 原理

模块作用域是系统界面 `com.android.systemui`，在系统界面进程里做两层拦截：

1. **主路径：窗口类型拦截（与具体类名无关）**
   - Hook `android.view.WindowManagerGlobal#addView` 和 `#updateViewLayout`。
   - 只处理 `TYPE_VOLUME_OVERLAY`（2020）窗口。
   - 在窗口真正添加前把 `alpha` 设为 `0`、`dimAmount` 设为 `0`，并加上
     `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE`。
   - 结果：音量条窗口仍然存在，但完全透明、不能触摸、不能抢焦点，视觉上被“屏蔽”。

2. **兜底：已知音量对话框的 `show()`**
   - 尝试 Hook AOSP 与 ColorOS 常见的 `VolumeDialogImpl` / `OplusVolumeDialogImpl` 等类的
     `show()` / `showH()`。
   - 类不存在时自动跳过；这条路径用于极少数把音量面板画在其它窗口里的固件。

**指定应用模式**：

- 模块 App 把配置写入 `Settings.System`：
  - `volume_bar_hider_only_target`：0 = 始终屏蔽，1 = 仅指定应用。
  - `volume_bar_hider_target_package`：目标应用包名。
- 音量条即将显示时，SystemUI 里的 Hook 才读取配置，并用
  `ActivityManager.getRunningTasks(1)` 取当前顶层 Activity 的包名做比较。
- 因此目标应用不在前台时，Hook 直接放行，音量条正常显示；没有常驻轮询线程。

因为只改了窗口的显示属性，没有碰 `AudioService`，所以音量调节逻辑完全不受影响。

---

## 构建

### 环境

- JDK 17
- Android SDK Platform 35（`compileSdk 35`）
- Gradle 8.9+（推荐 8.9）
- Android Gradle Plugin 8.7.3（工程已声明，Gradle 会自动下载）

### 方式 A：Android Studio（推荐）

1. 用 Android Studio 打开本目录（`VolumeBarHider`）。
2. 等待 Gradle Sync 完成；如果提示安装 SDK 35，按提示安装。
3. 菜单 **Build → Build App Bundle(s) / APK(s) → Build APK(s)**。
4. APK 输出在：

   ```text
   app/build/outputs/apk/debug/app-debug.apk
   ```

### 方式 B：命令行

工程已附带 Gradle Wrapper。确认 `JAVA_HOME` 指向 JDK 17、`ANDROID_HOME` 指向 Android SDK 后：

```bash
# macOS / Linux
./gradlew :app:assembleDebug

# Windows
gradlew.bat :app:assembleDebug
```

> macOS / Linux 如果提示 `Permission denied`，先执行 `chmod +x gradlew`。

如果 Wrapper 下载 Gradle 很慢，可把 `gradle/wrapper/gradle-wrapper.properties` 里的
`distributionUrl` 临时改成国内镜像：

```properties
distributionUrl=https\://mirrors.cloud.tencent.com/gradle/gradle-8.9-bin.zip
```

### 方式 C：GitHub Actions

把整个目录推到 GitHub 仓库后，`.github/workflows/build.yml` 会自动构建，并在
Actions 的 Artifacts 中提供 `VolumeBarHider-debug`。

### 关于 Xposed API 依赖

工程已把旧版 Xposed API 82 作为 `compileOnly` 依赖放在：

```text
app/libs/xposed-api-82.jar
```

它只参与编译，不会打进 APK；运行时由 LSPosed 提供真正的 `de.robv.android.xposed.*`
和 `android.app.AndroidAppHelper` 类。因此构建时不需要访问 `api.xposed.info`。

---

## 安装与启用

1. 安装 APK：

   ```bash
   adb install -r dist/VolumeBarHider-v1.1-debug.apk
   ```

2. 打开 LSPosed，进入 **模块**，启用「音量条屏蔽」。
3. 进入模块的 **作用域**，只勾选 **系统界面**（`com.android.systemui`）。
4. 重启系统界面，或直接重启手机。重启系统界面的命令示例：

   ```bash
   adb shell su -c "kill $(pidof com.android.systemui)"
   ```

   系统界面通常会自动重启；如果没有，直接重启手机最稳妥。
5. 按音量键测试：音量应该仍然变化，但音量条不再出现。

> 首次启用或系统更新后，必须让系统界面重新加载模块。只安装 APK 而不重启系统界面通常不会生效。

---

## 使用指定应用模式

1. 打开「音量条屏蔽」App。
2. 打开「仅在指定应用前台时屏蔽」开关。
   - 如果还没有选择应用，会自动打开应用列表。
3. 点「选择应用」，选目标应用；也可以点「手动输入包名」。
4. 目标应用在前台时按音量键：音量条不出现。
5. 切到其它应用、回到桌面，或关闭目标应用后，再按音量键：音量条恢复。

配置写入需要以下任一条件：

- 授予本应用「修改系统设置」权限（App 内有按钮，跳转系统特殊权限页）；
- 或允许本应用使用 Root（Magisk / KernelSU 的 `su`）。

如果两者都没有，保存时会弹出失败提示。

> 选中应用后不会自动打开「仅在指定应用前台时屏蔽」开关；如果开关是关的，仍是“始终屏蔽”。App 会 Toast 提醒。

---

## 重启系统界面

模块 App 内点「重启系统界面」→ 确认 → 通过 Root 执行：

```text
kill -9 $(pidof com.android.systemui)
```

系统界面是 persistent 进程，system_server 会自动把它拉起来。状态栏/导航栏会消失几秒，属于正常现象。

没有 Root 时按钮会提示失败；可以用电脑执行：

```bash
adb shell su -c "kill $(pidof com.android.systemui)"
```

---

## 验证是否生效

查看模块日志：

```bash
adb logcat -s VolumeBarHider
```

正常应能看到类似：

```text
loading in com.android.systemui / com.android.systemui
hooked WindowManagerGlobal#addView(View,ViewGroup.LayoutParams,Display,Window,int)
hooked com.android.systemui.volume.VolumeDialogImpl#show(int)
hiding volume window: type=2020 title=... view=...
```

- 只有 `loading...`，没有 `hooked WindowManagerGlobal...`：模块没有拿到系统界面的类加载器，或 LSPosed 作用域没生效。
- 有 `hooked...`，但没有 `hiding volume window...`：音量面板可能不是 `TYPE_VOLUME_OVERLAY` 窗口；或者当前处于“指定应用模式”但目标应用不在前台。
- 完全没有日志：模块没有加载进系统界面，检查 LSPosed 中是否启用、作用域是否勾选、系统界面是否重启。

查看指定应用模式的前台判断是否失败：

```bash
adb logcat -s VolumeBarHider | grep -i foreground
```

如果出现 `could not determine the foreground app`，说明当前固件限制了
`ActivityManager.getRunningTasks`，需要针对该固件换用其它前台应用接口。

查看当前窗口：

```bash
adb shell dumpsys window windows | grep -i volume
```

如果能看到音量窗口，记录它的 `type`、`mAttrs` 和 `Window` 标题，便于适配。

---

## 临时关闭 / 恢复

模块内置了一个 adb 全局开关，改完下一次按音量键就生效，**不需要重启**：

```bash
# 临时关闭
adb shell settings put global volume_bar_hider_enabled 0

# 恢复
adb shell settings put global volume_bar_hider_enabled 1
```

删除这个设置项也可以恢复默认（默认开启）：

```bash
adb shell settings delete global volume_bar_hider_enabled
```

这个开关优先级最高：即使 App 里开着“指定应用模式”，全局开关为 0 时也不会屏蔽。
App 状态栏会显示“已被 adb 全局开关禁用”。

如果系统界面出现异常，最稳妥的恢复方式是在 LSPosed 中停用模块并重启手机。

---

## 适配其它 ColorOS / ROM

主路径不依赖类名，只依赖 `TYPE_VOLUME_OVERLAY = 2020`，所以大多数 Android 8+ 设备可以直接用。

如果某个固件把音量面板做成别的窗口类型：

1. 用 `dumpsys window windows` 找到音量窗口的类名 / 标题。
2. 把对应的对话框类名加到
   `app/src/main/java/com/volumebarhider/VolumeBarHider.java` 的
   `VOLUME_DIALOG_CLASSES` 数组。
3. 重新编译、安装、重启系统界面。

如果“指定应用模式”不生效，先看 `adb logcat -s VolumeBarHider` 里是否有
`could not determine the foreground app`，再把日志和 `dumpsys window windows` 输出发出来。

---

## 为什么不是 KernelSU 模块

KernelSU 模块的本质是“开机时替换/覆盖文件、执行脚本”，它不能直接拦截系统界面里的 Java 方法或窗口添加过程。

要在 KSU 里实现同样的效果，通常得替换整个 `SystemUI.apk` 或修改 framework，版本一变就容易导致系统界面崩溃，风险和维护成本都高得多。这个需求是典型的“进程内 UI Hook”，LSPosed 是更合适的层。

如果你已经有 KSU + LSPosed，直接用本模块即可；单独的 KSU 模块不适合做这件事。

---

## 风险与说明

- 模块只 Hook 系统界面的窗口显示属性，不改音频、不改系统 APK，风险较低。
- 但 SystemUI 是核心进程，任何 Xposed 模块都无法保证在所有固件/主题上 100% 无副作用。
- “指定应用模式”用 `ActivityManager.getRunningTasks(1)` 判断前台应用；这是系统界面本来就有的权限，但个别 ROM 可能限制该接口，失败时会放行（音量条正常显示），不会误屏蔽。
- 应用列表使用了 `QUERY_ALL_PACKAGES` 权限；本模块是侧载的 LSPosed 模块，不走 Google Play 政策。
- 如果系统更新后音量条重新出现，重新确认 LSPosed 作用域并重启系统界面即可。
- 本工程未在具体一加机型上实测；主路径按 Android 标准窗口类型实现，兜底路径按常见 ColorOS 类名实现。建议先用 `adb logcat` 确认 Hook 是否加载，再按上面的“适配其它 ColorOS / ROM”微调。

---

## 文件结构

```text
VolumeBarHider/
├── app/
│   ├── build.gradle
│   ├── proguard-rules.pro
│   ├── libs/xposed-api-82.jar          # 仅编译用，不会打进 APK
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── assets/xposed_init
│       ├── java/com/volumebarhider/
│       │   ├── AppPickerActivity.java   # 应用选择器
│       │   ├── MainActivity.java        # 设置界面
│       │   ├── ModuleConfig.java        # Settings 键名
│       │   ├── SettingsStore.java       # 读写配置 / Root 命令
│       │   └── VolumeBarHider.java      # LSPosed Hook
│       └── res/
│           ├── drawable/ic_launcher.xml
│           └── values/{arrays.xml,strings.xml}
├── dist/VolumeBarHider-v1.1-debug.apk  # 已编译的 debug APK
├── gradle/wrapper/                     # Gradle 8.9 Wrapper
├── gradlew
├── gradlew.bat
├── build.gradle
├── settings.gradle
├── gradle.properties
├── .github/workflows/build.yml
└── README.md
```
