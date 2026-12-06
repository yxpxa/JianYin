package com.yang.jianyin.ui.settings

// 由 scripts/gen_legal.py 根据 docs/legal/*.md 生成，不要手改

internal object LegalTexts {
    val PRIVACY: String = """
# 简音隐私政策

生效日期：2026 年 12 月 5 日

简音是一款本地音乐播放器，只播放你手机里已有的音乐文件。简音不需要注册或登录，没有用户账号系统，除你主动"检查更新"时发送的设备信息（见第三节）外，不收集、不上传你的个人信息。本政策说明简音在手机上会用到哪些数据、什么时候会联网、联网时发送什么。

## 一、简音保存在手机上的数据

以下数据只保存在简音的私有存储里，不会上传。卸载简音或在系统设置里清除简音的数据后，这些数据会一并删除：

- 曲库索引：歌曲的名称、歌手、专辑、时长、文件路径（来自系统媒体库）
- 你创建的歌单、我喜欢、最近播放、播放进度和播放队列
- 你修改过的歌曲信息、歌词、歌词对齐、更换的封面
- 下载的歌词和封面缓存、AI 介绍和 AI 播客的缓存
- 各项设置，包括均衡器、排除的文件夹等
- 你填写的 DeepSeek / 火山引擎 / 阿里云百炼 API Key：使用 Android 系统密钥库（Android Keystore）加密后保存
- 你添加的 FTP 服务器地址、用户名；FTP 密码同样用 Android 系统密钥库加密后保存
- 播放 FTP 上的歌曲时产生的缓存（可在设置中清除）

## 二、简音使用的权限

- 音乐和音频（READ_MEDIA_AUDIO，旧系统为读取存储）：扫描和播放手机里的音乐文件、读取同名歌词文件
- 所有文件访问（MANAGE_EXTERNAL_STORAGE，Android 11+）：只在你设置歌词文件夹时引导开启，用于读取 .lrc 歌词文件（歌词文件夹和歌曲旁边的）、用简音自己的文件夹浏览选文件夹；不修改、不上传你的文件；不开启时可用系统文件夹选择器，随时可在系统设置里关闭
- 照片和视频中的视频（READ_MEDIA_VIDEO，可只允许部分；旧系统为读取存储）：只在你使用"从视频提取音频"时申请，用于列出手机里的视频供你选择，只读取你选中的视频；不同意时改用系统选择器
- 通知（POST_NOTIFICATIONS）：在通知栏和锁屏显示播放控制
- 前台服务、唤醒锁：锁屏或切到后台时继续播放
- 修改音频设置（MODIFY_AUDIO_SETTINGS）：使用均衡器、低音增强和音量均衡
- 网络（INTERNET）：仅用于下面第三节列出的功能
- 安装应用（REQUEST_INSTALL_PACKAGES）：检查更新下载新版后，交给系统安装器安装；第一次会由你在系统设置里允许
- 忽略电池优化：只有你在设置里主动点击时才会向系统申请，用于减少后台播放被系统中断

从相册选择封面、用系统选择器选择要提取音频的视频、选择歌词文件夹删除重复歌曲文件时，使用的是系统提供的选择或确认窗口，简音只能访问你选中的内容。从视频提取音频全部在手机上完成，不上传视频或音频。

## 三、什么时候联网、发送什么

简音不发送音乐文件本身。联网功能和发送的内容如下：

- 在线歌词（可在设置中关闭）：向千古八方歌词库（tools.rangotec.com）或 LRCLIB（lrclib.net）发送歌名、歌手、专辑和歌曲时长
- 在线封面（可在设置中关闭）：向 iTunes Search（Apple）、Deezer、MusicBrainz / Cover Art Archive 发送歌名、歌手和专辑
- AI 文字（默认关闭，需要你填写自己的 DeepSeek API Key）：向 DeepSeek 发送歌名、歌手、专辑、已有标签，以及你输入的歌单需求
- AI 播客（默认关闭，需要你开启）：向 DeepSeek 发送歌名、歌手、专辑以生成节目文字；向你选择的语音服务（火山引擎豆包语音或 DeepSeek 语音）发送节目文字以合成语音
- AI 识别歌词（默认关闭，需要你填写自己的阿里云百炼 API Key，且只在你点"AI 识别歌词"时进行）：向阿里云百炼（千问语音识别，北京地域）上传歌曲音频（转成 16 kHz 单声道）。核对歌词只上传 30 秒；整首识别时音频先上传到百炼的临时存储，48 小时后自动删除。查找正确的歌词时，会把识别出的文字和歌名、歌手发给 DeepSeek（开启了 AI 文字时）
- FTP 音乐（需要你添加服务器）：连接你自己填写的 FTP 服务器（如家里的 NAS），用你填写的用户名和密码登录、读取音乐文件。简音不会把这些信息发给其他任何地方。未开启加密（FTPS）时，FTP 协议本身以明文传输用户名、密码和文件内容，建议只在家庭局域网内使用，或在服务器上开启 FTPS
- 检查更新（只在你点击"检查更新""下载并安装"时）：先从 GitHub（或 jsDelivr 镜像）读取简音官方网站的地址（默认 music.apme.cn），再向官方网站发送当前简音版本、手机品牌和型号、Android 版本（华为手机另含鸿蒙版本）；下载新版时另发送要下载的版本号和下载来源。官方网站连不上时，改为访问 GitHub 查询和下载（可能经过第三方 GitHub 加速镜像），GitHub 和镜像只收到普通的网页请求。下载的安装包会核对 SHA-256，对不上的不会安装

和任何网络请求一样，这些服务可以看到你的网络 IP 地址。它们如何处理数据，以各自的隐私政策为准。AI 服务的费用由你和服务商直接结算，简音不经手。

## 四、简音不包含的内容

- 不包含广告、统计分析、崩溃上报或任何第三方追踪 SDK
- 不读取通讯录、短信、位置、相机、麦克风
- 不在后台私自联网，不会自动检查更新
- 卡拉OK 智能对齐在手机上分析歌曲的人声节奏，不联网、不上传，结果保存在 App 私有目录，卸载即删除
- 分享歌词只在你点"分享"时进行：把歌词文字或 LRC 文件交给你选择的微信或其他应用，简音本身不上传；为了判断手机里是否装了微信，简音会查询微信是否已安装，不读取其他应用列表

## 五、官方网站

在简音官方网站下载安装包时，为了统计下载次数并防止重复计数，网站服务器会记录下载时间和经过加密处理（加盐哈希）的 IP 地址摘要，不保存原始 IP，记录在 90 天后自动删除。网站不使用 Cookie 追踪访客。

简音 App 检查更新、下载新版时，网站会保存上面第三节所列的版本和设备信息，以及请求时间和你的 IP 地址，用于了解各版本的使用和更新情况、排查更新失败的问题。这些记录不会公开或提供给他人，180 天后自动删除；如需提前删除，请发邮件告知。

在官方网站提交问题反馈或功能建议时，网站会保存你填写的内容、选填的简音版本、手机型号和联系方式，以及提交时间和加盐哈希后的 IP 摘要（只用于防止重复刷屏）。这些信息只用于改进简音和回复你，不会公开或提供给他人；如需删除你提交的反馈，请发邮件告知。

## 六、未成年人

简音不面向儿童收集任何信息。未成年人请在监护人指导下使用 AI 相关功能。

## 七、政策更新

本政策更新时，会在新版本 App 和官方网站上公布，并更新生效日期。

## 八、联系方式

对本政策有任何疑问，请发邮件至 9034598@qq.com。
"""

    val TERMS: String = """
# 简音用户协议

生效日期：2026 年 11 月 28 日

欢迎使用简音。安装或使用简音，即表示你同意本协议。

## 一、软件许可

简音免费提供给个人使用，不收取费用，不设会员。如果简音的源代码以开源方式发布，对源代码的使用、修改和分发以对应的开源许可证为准。

## 二、你的音乐和内容

- 简音只播放你手机里已有的音频文件，不提供音乐下载、在线音乐或音乐分享功能
- 请只播放你有权使用的音频文件，并仅用于个人欣赏。你对自己存放和播放的文件负责
- 在线获取的歌词、封面来自第三方服务，版权归原权利人所有，仅供个人欣赏，请勿用于商业用途或二次传播

## 三、AI 功能

- AI 文字和 AI 播客默认关闭，需要你自行开启并填写自己申请的 API Key
- AI 生成的介绍、标签、歌单和播客内容可能不准确，仅供参考，不代表简音的观点
- 使用 DeepSeek、火山引擎等第三方服务时，你还需要遵守它们的服务条款，相关费用由你和服务商直接结算

## 四、文件操作

删除重复歌曲文件会永久删除手机里的文件。简音在删除前会通过系统窗口请你确认，请确认后再操作。修改歌曲信息、修改歌词只保存在简音里，不会改动原始音乐文件。

## 五、免责声明

简音按"现状"提供。开发者会尽力保证软件稳定可用，但不保证软件没有错误、不会中断，也不对因使用或无法使用简音造成的数据丢失或其他损失承担责任。第三方服务（歌词、封面、AI、语音合成）的可用性和内容由服务商负责。

## 六、禁止行为

请勿将简音用于任何违法用途；请勿修改简音后冒用简音的名称和图标发布，或在其中加入恶意代码。

## 七、协议更新

本协议更新时，会在新版本 App 和官方网站上公布。更新后继续使用简音，视为同意更新后的协议。

## 八、联系方式

如有疑问，请发邮件至 9034598@qq.com。
"""

    val LICENSES: String = """
# 开源许可

简音使用了以下开源软件，感谢这些项目的作者和贡献者。它们均采用 Apache License 2.0 许可，许可证全文附在本页末尾。

## 使用的开源组件

- Kotlin 标准库、kotlinx.coroutines（JetBrains）：Apache License 2.0
- AndroidX Core、Activity、Lifecycle（Google）：Apache License 2.0
- Jetpack Compose UI、Material 3（Google）：Apache License 2.0
- AndroidX Media3 ExoPlayer、Media3 Session、Media3 DataSource / Database（Google）：Apache License 2.0
- Apache Commons Net（Apache 软件基金会，FTP 客户端）：Apache License 2.0
- Guava（Google，Media3 的依赖）：Apache License 2.0
- Material Design 图标（Google）：Apache License 2.0

## 使用的在线服务

以下服务不是代码组件，简音只是按它们公开的接口查询。查询到的歌词、封面等内容的版权归原权利人所有：

- 千古八方歌词库（tools.rangotec.com）
- LRCLIB（lrclib.net）
- iTunes Search API（Apple）
- Deezer API
- MusicBrainz、Cover Art Archive
- DeepSeek（AI 文字、DeepSeek 语音）
- 火山引擎豆包语音（AI 播客语音合成）
- 简音官方网站、GitHub Release（检查更新、下载新版；GitHub 连不上时可能经过第三方加速镜像 ghfast.top、gh-proxy.com，下载后核对 SHA-256）

## Apache License 2.0 全文
Apache License

Version 2.0, January 2004

http://www.apache.org/licenses/ 

TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION

1. Definitions.

"License" shall mean the terms and conditions for use, reproduction, and distribution as defined by Sections 1 through 9 of this document.

"Licensor" shall mean the copyright owner or entity authorized by the copyright owner that is granting the License.

"Legal Entity" shall mean the union of the acting entity and all other entities that control, are controlled by, or are under common control with that entity. For the purposes of this definition, "control" means (i) the power, direct or indirect, to cause the direction or management of such entity, whether by contract or otherwise, or (ii) ownership of fifty percent (50%) or more of the outstanding shares, or (iii) beneficial ownership of such entity.

"You" (or "Your") shall mean an individual or Legal Entity exercising permissions granted by this License.

"Source" form shall mean the preferred form for making modifications, including but not limited to software source code, documentation source, and configuration files.

"Object" form shall mean any form resulting from mechanical transformation or translation of a Source form, including but not limited to compiled object code, generated documentation, and conversions to other media types.

"Work" shall mean the work of authorship, whether in Source or Object form, made available under the License, as indicated by a copyright notice that is included in or attached to the work (an example is provided in the Appendix below).

"Derivative Works" shall mean any work, whether in Source or Object form, that is based on (or derived from) the Work and for which the editorial revisions, annotations, elaborations, or other modifications represent, as a whole, an original work of authorship. For the purposes of this License, Derivative Works shall not include works that remain separable from, or merely link (or bind by name) to the interfaces of, the Work and Derivative Works thereof.

"Contribution" shall mean any work of authorship, including the original version of the Work and any modifications or additions to that Work or Derivative Works thereof, that is intentionally submitted to Licensor for inclusion in the Work by the copyright owner or by an individual or Legal Entity authorized to submit on behalf of the copyright owner. For the purposes of this definition, "submitted" means any form of electronic, verbal, or written communication sent to the Licensor or its representatives, including but not limited to communication on electronic mailing lists, source code control systems, and issue tracking systems that are managed by, or on behalf of, the Licensor for the purpose of discussing and improving the Work, but excluding communication that is conspicuously marked or otherwise designated in writing by the copyright owner as "Not a Contribution."

"Contributor" shall mean Licensor and any individual or Legal Entity on behalf of whom a Contribution has been received by Licensor and subsequently incorporated within the Work.

2. Grant of Copyright License. Subject to the terms and conditions of this License, each Contributor hereby grants to You a perpetual, worldwide, non-exclusive, no-charge, royalty-free, irrevocable copyright license to reproduce, prepare Derivative Works of, publicly display, publicly perform, sublicense, and distribute the Work and such Derivative Works in Source or Object form.

3. Grant of Patent License. Subject to the terms and conditions of this License, each Contributor hereby grants to You a perpetual, worldwide, non-exclusive, no-charge, royalty-free, irrevocable (except as stated in this section) patent license to make, have made, use, offer to sell, sell, import, and otherwise transfer the Work, where such license applies only to those patent claims licensable by such Contributor that are necessarily infringed by their Contribution(s) alone or by combination of their Contribution(s) with the Work to which such Contribution(s) was submitted. If You institute patent litigation against any entity (including a cross-claim or counterclaim in a lawsuit) alleging that the Work or a Contribution incorporated within the Work constitutes direct or contributory patent infringement, then any patent licenses granted to You under this License for that Work shall terminate as of the date such litigation is filed.

4. Redistribution. You may reproduce and distribute copies of the Work or Derivative Works thereof in any medium, with or without modifications, and in Source or Object form, provided that You meet the following conditions:

You must give any other recipients of the Work or Derivative Works a copy of this License; and

You must cause any modified files to carry prominent notices stating that You changed the files; and

You must retain, in the Source form of any Derivative Works that You distribute, all copyright, patent, trademark, and attribution notices from the Source form of the Work, excluding those notices that do not pertain to any part of the Derivative Works; and

If the Work includes a "NOTICE" text file as part of its distribution, then any Derivative Works that You distribute must include a readable copy of the attribution notices contained within such NOTICE file, excluding those notices that do not pertain to any part of the Derivative Works, in at least one of the following places: within a NOTICE text file distributed as part of the Derivative Works; within the Source form or documentation, if provided along with the Derivative Works; or, within a display generated by the Derivative Works, if and wherever such third-party notices normally appear. The contents of the NOTICE file are for informational purposes only and do not modify the License. You may add Your own attribution notices within Derivative Works that You distribute, alongside or as an addendum to the NOTICE text from the Work, provided that such additional attribution notices cannot be construed as modifying the License. You may add Your own copyright statement to Your modifications and may provide additional or different license terms and conditions for use, reproduction, or distribution of Your modifications, or for any such Derivative Works as a whole, provided Your use, reproduction, and distribution of the Work otherwise complies with the conditions stated in this License.

5. Submission of Contributions. Unless You explicitly state otherwise, any Contribution intentionally submitted for inclusion in the Work by You to the Licensor shall be under the terms and conditions of this License, without any additional terms or conditions. Notwithstanding the above, nothing herein shall supersede or modify the terms of any separate license agreement you may have executed with Licensor regarding such Contributions.

6. Trademarks. This License does not grant permission to use the trade names, trademarks, service marks, or product names of the Licensor, except as required for reasonable and customary use in describing the origin of the Work and reproducing the content of the NOTICE file.

7. Disclaimer of Warranty. Unless required by applicable law or agreed to in writing, Licensor provides the Work (and each Contributor provides its Contributions) on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied, including, without limitation, any warranties or conditions of TITLE, NON-INFRINGEMENT, MERCHANTABILITY, or FITNESS FOR A PARTICULAR PURPOSE. You are solely responsible for determining the appropriateness of using or redistributing the Work and assume any risks associated with Your exercise of permissions under this License.

8. Limitation of Liability. In no event and under no legal theory, whether in tort (including negligence), contract, or otherwise, unless required by applicable law (such as deliberate and grossly negligent acts) or agreed to in writing, shall any Contributor be liable to You for damages, including any direct, indirect, special, incidental, or consequential damages of any character arising as a result of this License or out of the use or inability to use the Work (including but not limited to damages for loss of goodwill, work stoppage, computer failure or malfunction, or any and all other commercial damages or losses), even if such Contributor has been advised of the possibility of such damages.

9. Accepting Warranty or Additional Liability. While redistributing the Work or Derivative Works thereof, You may choose to offer, and charge a fee for, acceptance of support, warranty, indemnity, or other liability obligations and/or rights consistent with this License. However, in accepting such obligations, You may act only on Your own behalf and on Your sole responsibility, not on behalf of any other Contributor, and only if You agree to indemnify, defend, and hold each Contributor harmless for any liability incurred by, or claims asserted against, such Contributor by reason of your accepting any such warranty or additional liability.

END OF TERMS AND CONDITIONS
"""

}
