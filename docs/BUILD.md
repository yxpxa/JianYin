# 编译与安装指南（Windows + Android Studio）

## 一、第一次打开项目

1. 把 `JianYin` 文件夹解压到一个**没有中文和空格**的路径，例如 `D:\Projects\JianYin`
   （中文路径偶尔会让 Gradle 出问题）
2. 打开 Android Studio，选择 **File → Open**，选中 `JianYin` 文件夹，点 OK
3. 弹出"是否信任此项目"时选 **Trust Project**
4. 等右下角进度条跑完（Gradle Sync）。**第一次会下载 Gradle 和依赖，大约几百 MB**，已经配置成走腾讯云和阿里云镜像
5. 如果提示缺少 **Android SDK Platform 37** 或 **Build Tools 36**，点提示里的 **Install** 链接安装即可

> Sync 失败的话，把 **Build** 窗口里的红色报错全部复制给我。

## 二、创建签名证书（只需要做一次，非常重要）

正式版 APK 需要用你自己的证书签名。**以后每个版本都必须用同一个证书**，否则新版本无法覆盖安装，必须卸载旧版，歌单数据也会丢。

1. 菜单 **Build → Generate Signed App Bundle or APK…** → 选 **APK** → Next
2. 点 **Create new…**：
   - Key store path：选项目里的 `JianYin\keystore\jianyin.jks`（`keystore` 文件夹没有的话新建一个）
   - Password：设置一个密码（下面的 key 密码可以设成一样的）
   - Alias：`jianyin`
   - Validity：填 `100`（年）
   - First and Last Name：随便填，例如 `Yang`
   - 点 OK。证书创建好后，**关掉这个向导**（后面用一键导出，不在这里打包）
3. 复制项目根目录的 `keystore.properties.example`，改名为 `keystore.properties`，填上密码：
   ```properties
   storeFile=keystore/jianyin.jks
   storePassword=你的密码
   keyAlias=jianyin
   keyPassword=你的密码
   ```
4. **把 `jianyin.jks` 和密码另外备份一份**（网盘或 U 盘）。证书丢了，以后的版本就没法覆盖安装了。

> 不创建证书也能编译，会自动用调试证书签名，但换一台电脑编译出来的版本就不能覆盖安装了。

## 三、编译正式版 APK

1. 在 Android Studio 里**连按两下 Ctrl**，弹出 Run Anything 输入框
2. 输入（注意前面的 `gradle` 和空格）：
   ```
   gradle exportReleaseApk
   ```
3. 回车，底部 Build 窗口显示进度
4. 完成后，APK 在项目根目录的 `release\jianyin-v<版本号>.apk`

> 也可以用 Gradle 面板双击：点面板右上角蓝色的 "Task list not built…"，勾选 *Configure all Gradle tasks during Gradle Sync*，重新同步后在 **JianYin → app → Tasks → jianyin** 下双击 **exportReleaseApk**。

## 四、安装到华为手机

### 方法 A：数据线一键安装（推荐）

**手机上的准备（只做一次）：**
1. **设置 → 关于手机**，连续点 **版本号** 7 次，提示"您已处于开发者模式"
2. **设置 → 系统和更新 → 开发人员选项**，打开：
   - **USB 调试**
   - **"仅充电"模式下允许 ADB 调试**（华为特有，建议打开，否则必须选"传输文件"模式才能连上）
3. 用数据线连接电脑，手机弹出"是否允许 USB 调试"时，勾选"始终允许"，点确定

**安装（两种命令任选一种）：**

- **只安装已导出的 APK**：双击项目里的 `scripts\install.bat`
  它会自动找到 adb，把 `release\jianyin-v<当前版本>.apk` 装到手机上，保留原有数据
- **编译 + 安装一步完成**：在 Android Studio 里连按两下 **Ctrl**，输入
  ```
  gradle installRelease
  ```
  （这样装上去的就是正式版，但不会在 `release` 文件夹里生成 APK 文件）

自己在命令行里装也可以，命令是：
```
%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe install -r release\jianyin-v0.0.2.apk
```
`-r` 表示覆盖安装、保留数据。

**常见问题：**
- `adb devices` 列表是空的：换一根能传数据的线（有些线只能充电），或者把手机 USB 模式切到"传输文件"
- 显示 `unauthorized`：看手机屏幕，点"允许 USB 调试"
- 手机上弹出"是否安装"或被**纯净模式**拦截：在手机上点"继续安装"
- `INSTALL_FAILED_UPDATE_INCOMPATIBLE`：手机上的旧版本是用别的证书签名的（比如之前用调试版覆盖过），先在手机上卸载简音再装

### 方法 B：拷贝到手机手动安装

1. 用数据线连接电脑，选"传输文件"，把 APK 复制到手机；或者用华为分享传过去
   （不建议用微信传，微信有时会把 `.apk` 改名成 `.apk.1`）
2. 在手机的"文件管理"里点 APK 安装
3. 如果被**纯净模式**拦截：按提示选"仍然安装"，或者到 **设置 → 系统和更新 → 纯净模式** 里暂时退出
4. 第一次打开时允许"音乐和音频"权限，App 会自动扫描

## 五、调试运行（可选）

手机打开开发者模式和 USB 调试后，在 Android Studio 顶部选择你的手机，点绿色 ▶ 运行。
这样装的是**调试版**（应用名同样是"简音"，包名带 `.debug`），可以和正式版同时存在。出问题时，底部 **Logcat** 窗口能看到日志。

## 六、发布新版本的流程

1. 运行 `scripts\bump-version.bat`：版本号自动 +1，并生成 `docs\releases\v新版本.md` 模板
2. 编辑这个文档，写上新功能和修复的问题
3. 连按两下 Ctrl，运行 `gradle exportReleaseApk`，得到 `release\jianyin-v新版本.apk`
4. 双击 `scripts\install.bat` 装到手机
