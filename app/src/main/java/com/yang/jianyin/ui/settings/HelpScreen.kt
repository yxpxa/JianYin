package com.yang.jianyin.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.yang.jianyin.R

/** 使用说明的一个章节 */
private class HelpSection(val title: String, val items: List<String>)

private val HELP_SECTIONS = listOf(
    HelpSection(
        "开始使用",
        listOf(
            "第一次打开时授予\"音乐和音频\"权限，简音会自动扫描手机里的歌曲",
            "支持 mp3、flac、m4a、aac、ogg、opus、wav",
            "自动排除：30 秒以下的音频、微信/QQ 语音、通话录音、铃声和提示音",
            "新下载了歌：设置 → 音乐库 → 重新扫描",
            "主题皮肤：设置 → 外观 → 主题，有跟随系统、经典白、青夜、星光夜晚、神秘紫、樱花粉、竹林、暖阳、纯黑可选（纯黑适合 OLED 屏，更省电）",
        ),
    ),
    HelpSection(
        "播放",
        listOf(
            "点歌曲开始播放；底部小播放条点一下打开播放页，右侧三个按钮：播放/暂停、下一首、播放队列",
            "播放模式：列表循环 / 单曲循环 / 随机播放，点播放页左下角切换；暂停时封面会稍微缩小",
            "拖动进度条，松手后跳转",
            "播放中，播放页的大播放键中央是随音乐跳动的频谱条（左边低音、右边高音），点一下暂停；轻的段落矮、重音高，和这首歌刚才最响的部分比；深色主题下播放键是深色底；底部迷你播放条的播放键里也有 3 根小频谱条。不喜欢可以在 设置 → 外观 → 播放键频谱动画 关闭；手机关闭了动画时也显示普通的暂停图标",
            "通知栏、锁屏、蓝牙耳机按键都可以控制播放；连接蓝牙后声音自动从蓝牙输出",
            "通知栏第一行显示\"歌名 · 歌手\"，第二行显示正在播放的歌单（不是从歌单播放时显示专辑），不显示时间；行距和按钮位置由手机系统决定",
            "播放页顶部显示当前播放来源（全部歌曲 / 我喜欢 / 歌单名 / 搜索结果）；如果是歌单，点一下可以打开这个歌单",
            "再次打开时会恢复上次播放的歌、进度和整个播放队列（包括\"下一首播放\"加进去的歌）",
            "插耳机自动播放（设置 → 播放，默认关闭）：插上有线耳机时接着播；需要简音在后台运行着",
            "允许蓝牙设备唤醒播放（设置 → 播放）：连上蓝牙耳机、音箱、车载蓝牙时接着播。关闭后连上不自动播放，车机连上后 10 秒内自动发来的\"播放\"也会忽略，之后手动按播放照常有效",
            "允许线控耳机控制播放（设置 → 播放，默认开启）：关闭后插着有线耳机时耳机上的按键不起作用，避免误触；蓝牙耳机不受影响",
            "车载蓝牙歌词（设置 → 播放，默认关闭）：连着蓝牙时，车机屏幕上的歌名一栏会显示当前唱到的那句歌词，第二行是\"歌名 - 歌手\"。需要车机能显示歌名；连着蓝牙期间通知栏、锁屏的歌名也会显示歌词",
            "音量均衡（设置 → 播放，默认开启）：自动调整每首歌的音量，避免有的歌特别响、有的特别轻；新歌第一次播放时约 1 秒后生效",
        ),
    ),
    HelpSection(
        "歌曲列表与搜索",
        listOf(
            "首页五个标签：歌曲、我喜欢、歌单、文件夹、最近，点标签或左右滑动切换",
            "文件夹：按手机里的文件夹列出有歌的文件夹，点进去按文件名顺序（01、02… 按数字大小）播放；⋮ →\"排除这个文件夹\"后，里面的歌（含子文件夹）不在歌曲列表和搜索里出现，文件夹里照常能播；设置 → 音乐库 → 排除的文件夹 可以取消；刚拷进去的歌没出现，在文件夹 ⋮ →\"重新扫描\"",
            "列表顶部\"播放全部\"按顺序播放，\"随机\"打乱播放",
            "正在播放的歌不在屏幕上时，右下角出现定位按钮，点一下滚到这首歌",
            "歌曲右侧 ⋮ 菜单：喜欢、添加到歌单、AI 介绍、编辑歌曲信息、歌曲详情（路径、大小、码率、采样率等）",
            "播放队列：底部小播放条或播放页歌名右侧的 ≡♪ 按钮，查看接下来要播的歌（随机模式下是随机后的顺序），点一首直接播放，× 从队列移除（不影响歌单）",
            "歌曲 ⋮ 菜单\"下一首播放\"：插到当前这首后面；\"添加到播放队列\"：加到最后；\"均衡器…\"：给这首歌单独指定均衡器",
            "编辑歌曲信息：修改歌名、歌手、专辑（只保存在简音里，不改动音乐文件）；可一键按文件名\"歌手 - 歌名\"填入，也可以恢复原始信息",
            "\"未知歌手\"的歌：播放页点\"未知歌手 · 点此补充\"，补上歌手后歌词和封面更容易找到",
            "搜索支持歌名、歌手、专辑、标签，也支持拼音全拼和首字母（如 qt 搜到\"晴天\"）",
            "只记得一句歌词：直接在搜索框输入那句（输入两个字以上），结果里\"歌词里包含\"一栏会列出歌曲和命中的那句；繁体歌词用简体也能搜到，标点和空格不用管",
            "歌词搜索只查手机里已有的歌词：歌曲旁的 .lrc、歌词文件夹、播放时下载过的、歌曲文件自带的；不会为了搜索去联网。第一次使用会在后台整理一会儿，搜索页会显示进度",
            "歌曲列表可以按歌名、歌手、最近添加排序",
        ),
    ),
    HelpSection(
        "歌单与我喜欢",
        listOf(
            "歌单页\"新建歌单\"创建歌单；歌曲菜单里\"添加到歌单\"",
            "歌单详情右上角 ⇅（调整顺序），按住右侧把手拖动，点\"完成\"保存",
            "歌单右侧 ⋮ 菜单可以播放整个歌单（替换当前播放队列）、重命名、删除、\"在歌曲库中隐藏\"、指定均衡器",
            "调整歌单的先后顺序：在歌单列表里按住某个歌单不放，手机轻震后上下拖动，松手即保存",
            "正在播放某个歌单时，往歌单里加歌、删歌、调整顺序，播放队列会跟着同步，正在播的这首不会中断；\"下一首播放\"手动加的歌会保留",
            "歌单均衡器：可选\"跟随全局设置\"、\"关闭均衡器\"、某个预设，或保存当时的均衡器设置；从这个歌单播放时自动切换，换到别的来源恢复全局设置；播放这个歌单时进均衡器页调整，改的就是它自己的设置",
            "在歌曲库中隐藏：这个歌单里的歌不再出现在\"歌曲\"列表和搜索里（比如儿歌、白噪音），在歌单里照常播放；再点\"在歌曲库中显示\"恢复",
            "播放页歌名右侧 ♡ 加入\"我喜欢\"",
        ),
    ),
    HelpSection(
        "歌词",
        listOf(
            "查找顺序：手动修改的 → 歌曲旁的同名 .lrc → 歌词文件夹 → 已下载/已选择的 → 歌曲文件自带的（mp3、flac、m4a） → 在线搜索",
            "播放页中间左右滑动切换：第一页封面、第二页歌词、第三页 AI 介绍（开启 AI 后才有），下方小圆点显示当前页；右上角 ≡ 或点封面也能切到歌词；找到歌词时自动翻到歌词页（设置里可关）",
            "点某句歌词跳到那句",
            "歌词对不上：唱到某句时长按它 → \"从这句对齐\"",
            "前面准、后面越来越偏：先对齐前面一句，再到后面（隔 20 秒以上）长按另一句 → \"两点对齐\"",
            "歌词不对或没搜到：点播放页顶部的换歌词按钮（两个箭头），可修改歌名、歌手，挑时长接近的",
            "播放页右上角 ⋮ 菜单：查看歌词来源、修改歌词、删除网络歌词（7 天内不会再自动下载）、恢复歌词对齐",
            "歌词有错别字：⋮ → 修改歌词，逐句改文字（时间不变）；修改版单独保存、优先使用，可以\"恢复原来的歌词\"",
            "设置 → 歌词 → 已下载的歌词：查看每首下载的歌词，可以修改或删除",
            "设置 → 歌词：在线搜索开关、歌词服务器、歌词文件夹、快慢调整按钮",
        ),
    ),
    HelpSection(
        "封面",
        listOf(
            "优先显示歌曲文件自带的封面；播放页背景颜色取自封面",
            "手动更换的、在线下载的封面也会显示在通知栏和锁屏上",
            "没有封面时，打开播放页会自动从网上下载专辑封面并保存：依次查 iTunes（大陆/香港/台湾/美国区）、Deezer、MusicBrainz（设置 → 外观 可关闭）",
            "封面不对或没找到：长按播放页的封面，或 ⋮ 菜单 → 更换封面；可以改歌名歌手搜索后挑一张，也可以从相册选",
            "手动更换的封面优先级最高；\"恢复默认\"可以撤销",
            "设置 → 外观 → 已下载的封面：查看所有下载和手动更换的封面，可以单张删除",
            "翻唱、网络歌曲通常找不到封面，可以从相册选一张",
        ),
    ),
    HelpSection(
        "重复歌曲",
        listOf(
            "完全相同（大小、时长一样）的多份拷贝：曲库里自动只显示一份，可在 设置 → 重复歌曲 删除多余文件",
            "同名歌曲（不同歌手或不同版本）：在 设置 → 重复歌曲 选择保留哪一首，或\"都保留\"",
            "隐藏的歌不会删除文件；选错了可以\"重新选择\"",
            "删除文件时系统会再弹窗确认（Android 11 及以上）",
        ),
    ),
    HelpSection(
        "睡眠定时与均衡器",
        listOf(
            "播放页右下角 ⏱：15/30/60 分钟等，或\"播完本首停止\"；结束前声音逐渐变小；定时中顶部显示剩余时间",
            "定时停止后 5 分钟内没有再播放、也没打开简音，简音会自动退出，不在后台常驻耗电；下次打开会回到原来的歌和进度",
            "设置 → 均衡器与音效：预设、各频段调节、低音增强，调整立即作用到正在播放的歌，设置自动保存",
            "均衡器分三级，优先级：单曲 > 歌单 > 全局。单曲：歌曲 ⋮ →\"均衡器…\"、或播放队列顶部；歌单：歌单 ⋮ →\"均衡器\"",
            "当前这首正在用哪个均衡器，显示在播放队列顶部（如\"歌单「跑步」：摇滚\"）",
            "均衡器页调整的是当前生效的那一级（顶部有提示），单曲/歌单会保存为它们的\"自定义\"；点\"取消单曲\"/\"改用全局\"退回下一级",
            "效果不明显：用耳机听更明显；如果顶部提示系统音效占用均衡器，到手机 设置 → 声音 关掉华为 Histen 等系统音效再试",
            "如果提示无法启用均衡器：先播放一首歌再打开；仍不行说明手机系统不允许第三方 App 使用均衡器",
        ),
    ),
    HelpSection(
        "AI 文字（DeepSeek，默认关闭）",
        listOf(
            "设置 → AI 文字：开启后填写 API Key（platform.deepseek.com 创建）",
            "点\"模型\"：选模型（自动从 DeepSeek 获取列表）、启用深度思考、改接口地址、查询余额（能查到余额说明连接正常）",
            "播放时自动给当前歌曲打标签（每首只打一次）；播放页点标签可修改、添加自定义标签",
            "歌单页\"自动歌单\"：说一句话，比如\"适合开车听的快歌\"，从你的曲库里挑歌",
            "AI 介绍：播放页向左滑到第三页（或 ⋮ → AI 介绍），点\"生成 AI 介绍\"；生成后保存在手机上，下次直接显示；想换一份，点播放页 ⋮ →\"重新生成 AI 介绍\"；歌曲列表菜单里也能看",
            "只发送歌名、歌手、专辑和标签，不上传音乐文件；费用从你的 DeepSeek 账户扣",
        ),
    ),
    HelpSection(
        "AI 播客（默认关闭）",
        listOf(
            "切到新歌时，AI 主播先聊聊这首歌（创作背景、风格渊源、歌词意象）；快说完时音乐从头小声进来和主播搭接，说完音乐恢复正常音量",
            "节目形式默认按歌曲自动决定：有故事的歌两人对谈，意境型的歌一人讲述，纯音乐、儿歌或 AI 不了解的歌不插播；设置里可固定为双人或单人",
            "剧本由 设置 → AI 文字 的 DeepSeek 写；声音可选火山引擎（音频生成 1.0、语音合成 2.0、语音合成 3.0、语音播客，需填火山引擎 API Key，只填 Key 不用填名称）或 DeepSeek 语音（不需要火山引擎）",
            "点\"语音服务\"选择，弹窗里有\"测试连接\"；火山引擎的服务要在控制台 → 豆包语音 → 开通管理里开通，没开通或 Key 不对时自动改用 DeepSeek 语音保底",
            "节目风格：电台闲聊、乐评深度、故事会、诗意赏析、轻松段子、怀旧时光、冷知识，默认\"随机\"（每首换一种），避免千篇一律；每种都能点\"改\"修改名称和提示词（\"恢复默认\"可还原），也可以用\"自定义\"从头写",
            "某首歌不想听播客：歌曲 ⋮ 或播放页 ⋮ →\"不播 AI 播客\"，优先级最高，全局开着也不插播；手动点\"讲讲这首歌\"仍可以播",
            "主播可选一女一男或两位男声（每句的语气由 AI 按内容决定）；频率可选每首、每 3 首、每 5 首或只在手动点的时候",
            "播客时播放页顶部显示 🎙\"准备中…\"/\"跳过\"，点一下立即停止并放音乐；播客途中按播放键，音乐会小声进来，主播继续说完",
            "播放页 ⋮ →\"AI 播客：讲讲这首歌\"手动播一段（叠在当前音乐上）；开启/关闭在 设置 → AI 播客",
            "为了先播客后音乐，播放一首歌 30 秒后会提前生成下一首的；没准备好时音乐最多停 3 秒，仍没好就直接放音乐，这首不插播",
            "网络不好、连续 2 次生成失败会自动关闭 AI 播客并提示；测试提示 45000030 表示当前选的火山引擎服务还没开通",
            "设置 → AI 播客 → 已生成的播客：试听、点开看剧本、不满意的单独删除（下次播放会重新生成，换了风格想重听也是删掉它）；生成过的按歌曲保存，换了语音服务照样能播",
        ),
    ),
    HelpSection(
        "华为手机后台播放",
        listOf(
            "设置 → 后台播放 → 电池优化：选择\"允许\"",
            "启动管理：找到简音，关闭\"自动管理\"，打开\"允许自启动\"\"允许关联启动\"\"允许后台活动\"",
            "最近任务里把简音的卡片往下拉加锁；尽量不要开省电模式",
        ),
    ),
    HelpSection(
        "常见问题",
        listOf(
            "Q：某些歌曲不想在曲库里看见，又不想删除怎么办？\nA：创建一个\"不常听\"的歌单，把这些歌曲放进去，然后在歌单 ⋮ 菜单里选\"在歌曲库中隐藏\"。它们不再出现在\"歌曲\"列表和搜索里，进这个歌单照常能播放。",
            "Q：整个文件夹的歌（比如录音、有声书）都不想在曲库里出现？\nA：首页\"文件夹\"标签里，点那个文件夹右侧 ⋮ →\"排除这个文件夹\"。想恢复到 设置 → 音乐库 → 排除的文件夹 里取消。",
            "Q：歌都按文件夹整理好了，想按文件夹听？\nA：首页\"文件夹\"标签，点进去按文件名顺序播放，01、02… 按数字大小排。",
            "Q：新下载的歌没有出现？\nA：设置 → 音乐库 → 重新扫描。",
            "Q：扫描不到歌？\nA：检查是否授予了\"音乐和音频\"权限；30 秒以下的音频、微信/QQ 目录里的语音、通话录音、铃声会被自动排除。",
            "Q：歌名、歌手显示乱码？\nA：重新扫描，简音会自动修正 GBK 编码的标签；个别仍不对的，用\"编辑歌曲信息\"手动改。",
            "Q：歌名、歌手不对，想改又怕改坏文件？\nA：歌曲 ⋮ → 编辑歌曲信息。只保存在简音里，不改动音乐文件，随时可以恢复原始信息；文件名是\"歌手 - 歌名\"的可以一键填入。",
            "Q：同一首歌有好几份？\nA：完全相同的拷贝曲库里只显示一份；同名的不同版本到 设置 → 重复歌曲 选择保留哪一首，也可以删除多余文件。",
            "Q：怎么快速找到一首歌？\nA：搜索支持歌名、歌手、专辑、标签，也支持拼音全拼和首字母，比如输入 qt 能搜到\"晴天\"。只记得歌词的话，输入其中一句也能找到（繁简都行）。",
            "Q：想让某首歌接着当前这首播？\nA：歌曲 ⋮ → 下一首播放；\"添加到播放队列\"是加到最后。点底部小播放条右侧的队列按钮可以查看和调整。",
            "Q：歌词没搜到或不对？\nA：点播放页顶部的换歌词按钮（两个箭头），改歌名、歌手后挑时长接近的一份；也可以把同名 .lrc 文件放在歌曲旁边。千古八方歌词库每天 1:00–5:00 停止服务，可在 设置 → 歌词 换服务器。",
            "Q：歌词和演唱对不上？\nA：唱到某句时长按它 → \"从这句对齐\"；前面准后面越来越偏的，再到后面长按另一句 → \"两点对齐\"。",
            "Q：歌词有错别字？\nA：播放页 ⋮ → 修改歌词，修改版单独保存、优先使用，可以恢复原来的歌词。",
            "Q：封面不对或没有封面？\nA：长按播放页的封面，或 ⋮ → 更换封面，可以搜索挑一张，也可以从相册选。",
            "Q：有的歌特别响，有的特别轻？\nA：打开 设置 → 播放 → 音量均衡（默认开启），会自动把每首歌调到差不多的音量；文件里带 ReplayGain 标签的直接用标签。",
            "Q：想让某个歌单或某首歌用固定的音效？\nA：歌单 ⋮ → 均衡器；单首歌：歌曲 ⋮ → 均衡器…。优先级是单曲 > 歌单 > 全局，当前用的是哪个显示在播放队列顶部。",
            "Q：均衡器调了没什么效果？\nA：用耳机听更明显；如果提示系统音效占用均衡器，到手机 设置 → 声音 关掉华为 Histen 等系统音效再试。",
            "Q：想一戴上耳机就接着听？\nA：设置 → 播放：有线耳机开\"插耳机自动播放\"，蓝牙耳机和车机开\"允许蓝牙设备唤醒播放\"。拔掉耳机、断开蓝牙自动暂停。",
            "Q：上车一连蓝牙就自己开始放歌，不想这样？\nA：设置 → 播放 → 关闭\"允许蓝牙设备唤醒播放\"。",
            "Q：车机上能看歌词吗？\nA：设置 → 播放 → 打开\"车载蓝牙歌词\"，车机屏幕上的歌名会变成正在唱的那句。",
            "Q：锁屏或切到后台后音乐停了？\nA：按\"华为手机后台播放\"一节设置：电池优化选\"允许\"、关闭自动管理并允许后台活动、最近任务里给简音加锁。",
            "Q：睡前听歌怕忘了关？\nA：播放页右下角 ⏱ 设定时间，或选\"播完本首停止\"，结束前声音会逐渐变小。停止 5 分钟后没再使用，简音会自动退出，不会整夜挂在后台。",
            "Q：刚拷进手机的歌在文件夹里看不到？\nA：首页\"文件夹\"里点那个文件夹右侧 ⋮ →\"重新扫描\"；新建的文件夹看不到时，用 设置 → 音乐库 → 重新扫描。",
            "Q：歌曲文件删了或挪了位置，播放出错？\nA：会自动跳到下一首；到 设置 → 音乐库 重新扫描即可。",
            "Q：AI 文字和 AI 播客要花钱吗？\nA：两项都默认关闭。开启后用你自己的 DeepSeek / 火山引擎 Key 按量计费，费用直接付给服务商；生成过的播客会保存下来，再听不重复花钱。",
            "Q：某首歌不想听 AI 播客？\nA：歌曲 ⋮ 或播放页 ⋮ → 不播 AI 播客。优先级最高，全局开着也不会插播。",
            "Q：AI 播客听着千篇一律？\nA：设置 → AI 播客 → 节目风格，选\"随机\"每首换一种，或点\"改\"按自己的喜好修改提示词；已生成过的播客要到\"已生成的播客\"里删掉才会重新生成。",
            "Q：AI 播客测试失败，提示 45000030？\nA：表示当前选的火山引擎服务还没开通，到火山引擎控制台 → 豆包语音 → 开通管理里开通；没开通时会自动改用 DeepSeek 语音。",
            "Q：简音会收集什么数据？\nA：不收集。曲库、歌单、设置都只存在手机里；联网只用来查歌词、封面和你开启的 AI 功能。详见 设置 → 关于 → 隐私政策。",
            "Q：会上传我的歌吗？\nA：不会。音乐文件只在手机里播放；联网只用来查歌词、封面，以及开启 AI 后发送歌名、歌手、专辑这些文字。",
            "Q：发现问题或有建议？\nA：发邮件到 9034598@qq.com。",
        ),
    ),
)

/** 使用说明：按章节折叠显示，点标题展开 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpScreen(
    snackbar: SnackbarHostState,
    bottomBar: @Composable () -> Unit,
    onBack: () -> Unit,
) {
    var expanded by rememberSaveable { mutableIntStateOf(0) } // 默认展开第一节；-1 = 全部收起

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("使用说明") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "返回")
                    }
                },
            )
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding() + 16.dp,
            ),
        ) {
            itemsIndexed(HELP_SECTIONS) { index, section ->
                val open = expanded == index
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = if (open) -1 else index }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        section.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        painterResource(R.drawable.ic_expand_more),
                        contentDescription = null,
                        modifier = Modifier.rotate(if (open) 180f else 0f),
                    )
                }
                AnimatedVisibility(visible = open) {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                        section.items.forEach { line ->
                            if (line.startsWith("Q：")) {
                                // 问答：问题加粗，回答正常
                                val question = line.substringBefore("\nA：")
                                val answer = line.substringAfter("\nA：", "")
                                Column(Modifier.padding(vertical = 6.dp)) {
                                    Text(question, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                    if (answer.isNotEmpty()) {
                                        Text(
                                            "A：$answer",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(top = 2.dp),
                                        )
                                    }
                                }
                            } else {
                                Row(Modifier.padding(vertical = 3.dp)) {
                                    Text("•  ", style = MaterialTheme.typography.bodyMedium)
                                    Text(line, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
