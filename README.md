# 简音（JianYin）

一个只播放手机本地音乐的安卓播放器。免费、无广告；默认不联网，可选接入 DeepSeek AI。

**官方网站：<https://music.apme.cn>**——下载最新版安装包、查看每个版本更新了什么、华为手机安装问题解答、AI 功能设置指引、意见反馈都在这里。官网连不上时，也可以在本仓库的 [Releases](https://github.com/yxpxa/JianYin/releases) 下载。

- 下载安装：[官方网站](https://music.apme.cn) 或 [GitHub Releases](https://github.com/yxpxa/JianYin/releases)
- 当前版本：见 `version.properties`
- 更新日志：[CHANGELOG.md](CHANGELOG.md)，每个版本的详细说明在 [docs/releases](docs/releases)
- 编译与安装：[docs/BUILD.md](docs/BUILD.md)

## 技术栈

Kotlin + Jetpack Compose（Material 3）· AndroidX Media3（ExoPlayer + MediaSessionService）· SQLite · AGP 9.5 / Gradle 9.6 / Kotlin 2.4

## 代码结构

```
app/src/main/java/com/yang/jianyin/
├── JianYinApp.kt          应用入口 + 全局对象（AppContainer）
├── MainActivity.kt        唯一的 Activity，承载 Compose 界面
├── data/                  数据层：歌曲、歌单/收藏/历史（SQLite）、设置
├── library/               音乐库：MediaStore 扫描、过滤、乱码修复、拼音搜索、繁简转换
├── ai/                    AI：DeepSeek 接口、Key 加密、打标签/生成歌单/介绍
├── lyrics/                歌词：.lrc 解析、本地查找、在线搜索（千古八方 / LRCLIB）与缓存、歌词搜索索引
├── playback/              播放：后台服务、播放连接、播放模式、睡眠定时、均衡器
├── ui/                    界面：AppRoot（页面栈）、MainViewModel、各页面与组件
└── util/                  工具函数
```

## 主要版本

| 版本 | 重点 |
|---|---|
| 1.5 | 卡拉OK 逐字歌词（平滑扫过、本机人声智能对齐、支持逐字 LRC / SYLT）、AI 识别歌词（核对、找正确的歌词、整首生成）、从视频提取音频、有声内容类型、歌手分类、菜单更紧凑 |
| 1.4 | FTP 缓存上限与按播放次数清理、搜索含 FTP 歌曲、路径导航条、离线歌词、修改歌词时插入一句和打点 |
| 1.3 | FTP 音乐（群晖、宝塔）、应用内检查更新、宫格显示、首页更紧凑、队列频谱 |
| 1.2 | 车载蓝牙歌词、蓝牙唤醒与线控开关、迷你播放条频谱、频谱动画开关 |
| 1.1 | 播放键频谱动画、九款主题皮肤、歌词搜索（繁简互通）、AI 介绍页排版 |
| 1.0 | 第一个正式版：文件夹重新扫描、歌单拖动排序、睡眠定时后自动退出、关于页 GitHub 地址 |
| 0.9 | 文件夹浏览、记住播放队列、ReplayGain、歌单播放与同步、左右滑动切换标签、用户协议与隐私政策 |
| 0.8 | 三级均衡器、播放队列、AI 播客节目风格、更多语音服务 |
| 0.7 | AI 播客 |
| 0.6 | 音量均衡、编辑歌曲信息和歌词、歌单隐藏与均衡器 |
| 0.5 | AI 助手、在线歌词和封面、重复歌曲 |
| 0.4 | 均衡器 |
| 0.1–0.3 | 歌单、我喜欢、搜索、歌词、睡眠定时、主题 |
| 0.0.1 | 首个版本：扫描、播放、后台播放 |

完整变化见 [CHANGELOG.md](CHANGELOG.md)，每个小版本的说明在 [docs/releases](docs/releases)。
