package com.yang.jianyin.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.material3.ColorScheme
import com.yang.jianyin.ui.theme.AppTheme
import androidx.compose.material3.OutlinedTextField
import com.yang.jianyin.ai.DeepSeekClient
import kotlinx.coroutines.launch
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yang.jianyin.BuildConfig
import com.yang.jianyin.R
import com.yang.jianyin.ai.AiSettings
import com.yang.jianyin.ai.PODCAST_NAME
import com.yang.jianyin.ai.PodcastFrequency
import com.yang.jianyin.ai.PodcastEngine
import com.yang.jianyin.ai.PodcastFlavor
import com.yang.jianyin.library.shortPath
import com.yang.jianyin.ai.PodcastConfig
import com.yang.jianyin.ai.PodcastHosts
import com.yang.jianyin.ai.PodcastStyle
import com.yang.jianyin.data.AppSettings
import com.yang.jianyin.lyrics.LyricsServer
import com.yang.jianyin.ui.MainViewModel
import com.yang.jianyin.ui.components.ConfirmDialog
import com.yang.jianyin.ui.components.InfoDialog
import com.yang.jianyin.ui.components.SleepTimerDialog
import com.yang.jianyin.ui.components.TextInputDialog
import com.yang.jianyin.ui.components.sleepTimerLabel
import androidx.compose.material3.Slider
import androidx.compose.runtime.mutableFloatStateOf
import kotlinx.coroutines.delay

/** 说明弹窗的内容（页面上只放 ⓘ 按钮，点开才看到） */
private enum class SettingsInfo(val title: String, val message: String) {
    PLAYBACK(
        "播放说明",
        "• 音量均衡：有的歌录得响、有的录得轻，打开后自动调整，让每首歌听起来差不多响。" +
            "第一首新歌开始播放后约 1 秒内完成测量并平滑调整，测量结果会保存，以后直接使用；" +
            "太响的歌降低音量，太轻的歌适当提升（最多 +6 dB，带限幅不易破音）\n\n" +
            "• 文件里带 ReplayGain 音量标签的歌直接按标签调整，不用测量\n\n" +
            "• 插耳机自动播放：插上有线耳机时接着播（简音要在后台运行着）；拔掉耳机、断开蓝牙自动暂停\n\n" +
            "• 允许线控耳机控制播放：有线耳机上的按键可以播放/暂停、切歌；关闭后插着有线耳机时按键不起作用（蓝牙耳机不受影响）\n\n" +
            "• 允许蓝牙设备唤醒播放：连上蓝牙耳机、音箱、车载蓝牙时接着播；关闭后连上不会自动播放，连上后 10 秒内车机自动发来的\"播放\"也会忽略，之后手动按播放照常有效\n\n" +
            "• 车载蓝牙歌词：连着蓝牙时，把当前这句歌词当作歌名发给车机，车机屏幕上就能看到滚动的歌词（歌名和歌手显示在第二行）；连着蓝牙期间，通知栏和锁屏的歌名也会显示歌词。需要车机支持显示歌名\n\n" +
            "• 均衡器与音效：调整各频段和低音",
    ),
    LYRICS(
        "歌词说明",
        "查找顺序：歌曲旁的同名 .lrc → 歌词文件夹 → 已下载/已选择的歌词 → 歌曲文件自带的歌词 → 在线搜索\n\n" +
            "• 歌词对不上：唱到某一句时长按它，选\"从这句对齐\"；前面准后面偏，再到后面长按另一句选\"两点对齐\"\n\n" +
            "• 歌词不对或没搜到：点播放页顶部的换歌词按钮，可改歌名歌手，自己挑时长接近的\n\n" +
            "• 本地歌词要和歌曲同名，如「晴天.mp3」对应「晴天.lrc」，也可以命名为「歌手 - 歌名.lrc」\n\n" +
            "• 歌词文件夹：选择存放歌曲或歌词的文件夹，子文件夹一起查找；支持 UTF-8、GBK\n\n" +
            "• 在线搜索：可在\"歌词服务器\"里选择；\"自动\"表示中文歌先查千古八方歌词库，英文歌先查 LRCLIB，找不到再查另一个；按歌名、歌手、时长核对，对不上的不用\n\n" +
            "• 下载的歌词保存在手机上，下次不再联网；在线没找到的歌，7 天内不重复搜索\n\n" +
            "• 千古八方每天 1:00–5:00 停止服务，这段时间可能搜不到\n\n" +
            "• 歌词不对：播放页 ⋮ 菜单 → 删除网络歌词，或点顶部换歌词按钮；有错别字：⋮ → 修改歌词\n\n" +
            "• 歌词文件夹：可以选一个放 .lrc 的文件夹（含子文件夹），按文件名或\"歌手 - 歌名\"匹配；想换文件夹再点一次重新选择",
    ),
    BACKGROUND(
        "华为后台播放设置",
        "华为手机会自动清理后台应用，可能导致锁屏一段时间后音乐停止。建议：\n\n" +
            "1. 点\"电池优化\"，在弹窗里选\"允许\"\n\n" +
            "2. 点\"启动管理\"，找到简音，关闭\"自动管理\"，在弹窗里打开\"允许自启动\"\"允许关联启动\"\"允许后台活动\"\n\n" +
            "3. 打开最近任务，按住简音的卡片往下拉，加上锁\n\n" +
            "4. 尽量不要开启\"省电模式\"",
    ),
    AI(
        "AI 文字说明",
        "• 用 DeepSeek 处理文字：播放时自动给当前歌曲打标签、歌单页\"自动歌单\"、歌曲菜单\"AI 介绍\"、$PODCAST_NAME 的剧本\n\n" +
            "• 获取 Key：登录 platform.deepseek.com → API Keys → 创建\n\n" +
            "• 点\"模型\"：可选模型（从 DeepSeek 自动获取列表）、启用深度思考、改接口地址、查询余额——能查到余额说明 Key 和网络都没问题\n\n" +
            "• 默认模型 deepseek-flash、不开深度思考：速度快、费用低\n\n" +
            "• 只发送歌名、歌手、专辑和已有标签，不上传任何音乐文件；Key 用系统密钥库加密保存在手机里\n\n" +
            "• 费用由 DeepSeek 从你的账户扣除；关闭\"启用 AI 文字\"后简音完全不联网（$PODCAST_NAME 也会停用）",
    ),
    ASR(
        "AI 识别歌词说明",
        "• 歌词和歌不符时，让 AI 听歌认词：播放页 ⋮ →\"AI 识别歌词\"；没找到歌词时歌词页也有\"AI 识别\"按钮\n\n" +
            "• 打开后先选：提交片段 30 秒（自动选人声最多的一段，或从当前播放位置开始）还是整首歌，以及返回的歌词怎么处理，再点\"开始识别\"\n\n" +
            "• 片段：AI 识别后和现在的歌词比对，告诉你是不是同一首（约 ¥0.01）；可以选\"不是同一首时自动查找正确的歌词\"\n\n" +
            "• 不是同一首：点\"查找正确的歌词\"，AI（DeepSeek，开启了 AI 文字时）根据听到的内容判断歌名歌手，再到歌词服务器搜索，按相似度排序，点一份就换上\n\n" +
            "• 整首：AI 听完整首歌生成带逐字时间的歌词（卡拉OK 可直接用），4 分钟的歌约 ¥0.05。结果可以先预览再决定、直接替换现在的歌词，或\"只修正时间\"——保留现在的歌词文字，只用 AI 听到的时间给每句、每个字重新定时间（适合歌词对、时间不准）。都保存为修改版，可以随时恢复原来的歌词\n\n" +
            "• 用阿里云百炼的千问语音识别（官方支持带伴奏的歌唱识别）。获取 Key：登录阿里云百炼控制台（地域选华北2 北京）→ API Key → 创建，复制填到这里；新用户一般有免费额度\n\n" +
            "• 识别时会把歌曲音频（转成 16 kHz 单声道）上传到阿里云：核对只传 30 秒；整首识别先传到百炼的临时存储，48 小时后自动删除。不上传其他内容；Key 加密保存在手机里\n\n" +
            "• 整首识别的结果保存在手机上：同一首歌再识别时可以直接用上次的结果（不上传、不收费）；中途出错点\"重试\"会从断点继续，已上传的不再上传，已提交的任务直接取结果\n\n" +
            "• 每次识别后在对话框里显示消耗的音频秒数、估算费用和 DeepSeek tokens，这里的\"累计用量\"会一直累加（按原价估算，以阿里云账单为准）\n\n" +
            "• 费用由阿里云从你的账户扣除；AI 识别的歌词可能有错字，可以在\"修改歌词\"里改；FTP 上的歌暂不支持",
    ),
    PODCAST(
        "$PODCAST_NAME 说明",
        "• 功能：切到新歌时，AI 主播先聊聊这首歌（创作背景、风格渊源、歌词意象），快说完时音乐从头小声进来、和主播搭接，说完音乐恢复正常音量\n\n" +
            "• 节目风格：电台闲聊、乐评深度、故事会、诗意赏析、轻松段子、怀旧时光、冷知识，默认\"随机\"（每首换一种）；每种都可以点\"改\"修改名称和提示词，改坏了能恢复默认\n\n" +
            "• 节目形式：默认按歌曲自动决定——有故事的歌两人对谈（30–60 秒），意境型的歌一人讲述（20–40 秒），纯音乐、儿歌或不了解的歌不插播；也可以固定为双人或单人\n\n" +
            "• 需要上面的 AI 文字（DeepSeek）写剧本；声音用火山引擎豆包语音（效果更好）或 DeepSeek 语音\n\n" +
            "• 语音服务（点\"语音服务\"选择，弹窗里可以测试连接）：\n" +
            "  - 音频生成 1.0：用文字描述主播的声音和每句语气，整段一次生成\n" +
            "  - 语音合成 2.0 / 3.0：预设音色逐句合成，语气作为指令\n" +
            "  - 语音播客：专为双人播客设计的预设音色\n" +
            "  - DeepSeek 语音：用写剧本的 DeepSeek Key，不需要火山引擎；只有一女一男，不能调语气\n" +
            "  火山引擎的服务要在火山引擎控制台 → 豆包语音 → 开通管理里开通；没开通、Key 不对或没填 Key 时，自动改用 DeepSeek 语音保底\n\n" +
            "• 火山引擎 Key：控制台 → API Key 管理，只复制 Key 本身填到这里，名称不用填；Key 加密保存在手机里\n\n" +
            "• 测试提示 45000030：Key 是对的，但当前选的语音服务还没开通，开通它或换成已开通的那一项\n\n" +
            "• 为了先播客后音乐，播放一首歌 30 秒后会提前生成下一首的；没准备好时音乐最多停 3 秒等一下，仍没好就直接放音乐，这首不插播\n\n" +
            "• 网络不好、连续 2 次生成失败会自动关闭 $PODCAST_NAME\n\n" +
            "• 某首歌不想听：播放页或歌曲 ⋮ 菜单\"不播 AI 播客\"，优先级最高\n\n" +
            "• 生成过的按歌曲保存（不分语音服务），再听不重复花钱；换了风格想重听，到\"已生成的播客\"删掉那首；\"已生成的播客\"里可以试听、看剧本、单独删除\n\n" +
            "• 只发送歌名、歌手、专辑和剧本文字，不上传音乐文件；内容由 AI 生成，仅供参考",
    ),
}

/** 正在编辑的 AI 文本设置 */
private enum class AiField { KEY, URL, MODEL, PODCAST_KEY, ASR_KEY }

/** 设置页 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    vm: MainViewModel,
    snackbar: SnackbarHostState,
    bottomBar: @Composable () -> Unit,
    onBack: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenDuplicates: () -> Unit,
    onOpenHelp: () -> Unit,
    onOpenLegal: (LegalDoc) -> Unit,
    onOpenDownloads: (tab: Int) -> Unit,
    onOpenPodcastCache: () -> Unit,
) {
    val context = LocalContext.current
    val aiConfig by vm.aiConfig.collectAsStateWithLifecycle()
    val asrConfig by vm.asrConfig.collectAsStateWithLifecycle()
    val showTags by vm.showTags.collectAsStateWithLifecycle()
    val discCover by vm.discCover.collectAsStateWithLifecycle()
    val showOffsetControls by vm.showLyricOffsetControls.collectAsStateWithLifecycle()
    val karaoke by vm.karaokeLyrics.collectAsStateWithLifecycle()
    val karaokeSmart by vm.karaokeSmartAlign.collectAsStateWithLifecycle()
    val onlineLyrics by vm.onlineLyrics.collectAsStateWithLifecycle()
    val lyricsServer by vm.lyricsServer.collectAsStateWithLifecycle()
    val onlineArtwork by vm.onlineArtwork.collectAsStateWithLifecycle()
    val loudnessNormalize by vm.loudnessNormalize.collectAsStateWithLifecycle()
    val headsetAutoplay by vm.headsetAutoplay.collectAsStateWithLifecycle()
    val bluetoothWake by vm.bluetoothWake.collectAsStateWithLifecycle()
    val wiredControl by vm.wiredControl.collectAsStateWithLifecycle()
    val bluetoothLyrics by vm.bluetoothLyrics.collectAsStateWithLifecycle()
    val spectrumEnabled by vm.spectrumEnabled.collectAsStateWithLifecycle()
    val ftpCacheGb by vm.ftpCacheGb.collectAsStateWithLifecycle()
    var editingCache by remember { mutableStateOf(false) }

    val excludedFolders by vm.excludedFolders.collectAsStateWithLifecycle()
    var showExcluded by remember { mutableStateOf(false) }
    var downloadedArtwork by remember { mutableIntStateOf(0) }
    var artworkRefresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(artworkRefresh) { downloadedArtwork = vm.downloadedArtworkCount() }
    var showServerPicker by remember { mutableStateOf(false) }
    var downloadedLyrics by remember { mutableIntStateOf(0) }
    var downloadedRefresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(downloadedRefresh) { downloadedLyrics = vm.downloadedLyricsCount() }
    var editingAi by remember { mutableStateOf<AiField?>(null) }
    var showModelPicker by remember { mutableStateOf(false) }
    val podcastConfig by vm.podcastConfig.collectAsStateWithLifecycle()
    val effects by vm.effectsState.collectAsStateWithLifecycle()
    var showHostsPicker by remember { mutableStateOf(false) }
    var showFrequencyPicker by remember { mutableStateOf(false) }
    var showStylePicker by remember { mutableStateOf(false) }
    var showEnginePicker by remember { mutableStateOf(false) }
    var showFlavorPicker by remember { mutableStateOf(false) }
    var editingFlavor by remember { mutableStateOf<PodcastFlavor?>(null) }
    var podcastCache by remember { mutableStateOf(Triple(0, 0L, 0)) }
    LaunchedEffect(podcastConfig.enabled) { podcastCache = vm.podcastCacheInfo() }
    val themeMode by vm.themeMode.collectAsStateWithLifecycle()
    var showThemePicker by remember { mutableStateOf(false) }
    val treeUri by vm.lyricsTreeUri.collectAsStateWithLifecycle()
    val autoShowLyrics by vm.autoShowLyrics.collectAsStateWithLifecycle()
    val sleepState by vm.sleepTimerState.collectAsStateWithLifecycle()
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val duplicates by vm.duplicates.collectAsStateWithLifecycle()
    var showSleepDialog by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<SettingsInfo?>(null) }

    // 选择歌词文件夹（系统文件夹选择器），并永久保存读取授权
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // 换了文件夹：释放旧文件夹的授权（系统对授权数量有上限）
            val old = treeUri
            if (old != null && !old.startsWith("/") && old != uri.toString()) {
                runCatching {
                    context.contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            vm.setLyricsFolder(uri.toString())
            vm.toast("已设置歌词文件夹：${folderLabel(uri.toString())}")
        }
    }

    // 电池优化状态：从系统设置页回来时刷新
    var ignoringBattery by remember { mutableStateOf(BackgroundSettings.isIgnoringBatteryOptimizations(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        ignoringBattery = BackgroundSettings.isIgnoringBatteryOptimizations(context)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            // ---------------- 外观 ----------------
            SectionTitle("外观")
            SettingItem(
                title = "主题",
                value = AppTheme.fromId(themeMode).label,
                onClick = { showThemePicker = true },
            )
            SettingSwitch(
                title = "封面显示为 CD 唱片",
                checked = discCover,
                onCheckedChange = vm::setDiscCover,
            )
            SettingSwitch(
                title = "播放页显示歌曲标签",
                checked = showTags,
                onCheckedChange = vm::setShowTags,
            )
            SettingSwitch(
                title = "播放键频谱动画",
                checked = spectrumEnabled,
                onCheckedChange = vm::setSpectrumEnabled,
            )
            SettingSwitch(
                title = "在线下载封面",
                checked = onlineArtwork,
                onCheckedChange = vm::setOnlineArtwork,
            )
            SettingItem(
                title = "已下载的封面",
                value = "$downloadedArtwork 张",
                onClick = { onOpenDownloads(0) }, // 打开查看（删除在里面单独操作）
            )

            // ---------------- 播放 ----------------
            SectionTitle("播放", onInfo = { info = SettingsInfo.PLAYBACK })
            SettingSwitch(
                title = "音量均衡",
                checked = loudnessNormalize,
                onCheckedChange = vm::setLoudnessNormalize,
            )
            SettingSwitch(
                title = "插耳机自动播放",
                checked = headsetAutoplay,
                onCheckedChange = vm::setHeadsetAutoplay,
            )
            SettingSwitch(
                title = "允许线控耳机控制播放",
                checked = wiredControl,
                onCheckedChange = vm::setWiredControl,
            )
            SettingSwitch(
                title = "允许蓝牙设备唤醒播放",
                checked = bluetoothWake,
                onCheckedChange = vm::setBluetoothWake,
            )
            SettingSwitch(
                title = "车载蓝牙歌词",
                checked = bluetoothLyrics,
                onCheckedChange = vm::setBluetoothLyrics,
            )
            SettingItem("均衡器与音效", value = effects.globalLabel.ifEmpty { null }, onClick = onOpenEqualizer)
            SettingItem("睡眠定时", value = sleepTimerLabel(sleepState) ?: "关闭", onClick = { showSleepDialog = true })

            // ---------------- 歌词 ----------------
            SectionTitle("歌词", onInfo = { info = SettingsInfo.LYRICS })
            SettingSwitch(
                title = "找到歌词时自动显示",
                checked = autoShowLyrics,
                onCheckedChange = vm::setAutoShowLyrics,
            )
            SettingSwitch(
                title = "在线搜索歌词",
                checked = onlineLyrics,
                onCheckedChange = vm::setOnlineLyrics,
            )
            if (onlineLyrics) {
                SettingItem(
                    title = "歌词服务器",
                    value = lyricsServer.label,
                    onClick = { showServerPicker = true },
                )
            }
            SettingItem(
                title = "已下载的歌词",
                value = "$downloadedLyrics 首",
                onClick = { onOpenDownloads(1) }, // 打开查看、修改（删除在里面单独操作）
            )
            SettingSwitch(
                title = "显示歌词快慢调整按钮",
                checked = showOffsetControls,
                onCheckedChange = vm::setShowLyricOffsetControls,
            )
            SettingSwitch(
                title = "卡拉OK 逐字效果",
                checked = karaoke,
                onCheckedChange = vm::setKaraokeLyrics,
            )
            if (karaoke) {
                SettingSwitch(
                    title = "智能对齐（分析人声节奏）",
                    checked = karaokeSmart,
                    onCheckedChange = vm::setKaraokeSmartAlign,
                )
            }
            // 歌词文件夹：有"所有文件访问"权限时用简音自己的文件夹浏览；没有时先引导开启（不开就用系统选择器）
            var showLyricsFolder by remember { mutableStateOf(false) }
            var askAllFiles by remember { mutableStateOf(false) }
            var waitingAllFiles by remember { mutableStateOf(false) }
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                // 从系统设置页回来：开了就直接打开文件夹浏览
                if (waitingAllFiles) {
                    waitingAllFiles = false
                    if (com.yang.jianyin.ui.library.Permissions.hasAllFiles(context)) showLyricsFolder = true
                }
            }
            SettingItem(
                title = "歌词文件夹",
                value = treeUri?.let { if (it.startsWith("/")) scanFolderLabel(it) else folderLabel(it) } ?: "未设置",
                onClick = {
                    if (com.yang.jianyin.ui.library.Permissions.hasAllFiles(context)) showLyricsFolder = true else askAllFiles = true
                },
            )
            if (askAllFiles) {
                AlertDialog(
                    onDismissRequest = { askAllFiles = false },
                    title = { Text("开启\"所有文件访问\"") },
                    text = {
                        Text(
                            "安卓 11 起，\"音乐和音频\"权限看不到 .lrc 歌词文件。开启\"所有文件访问\"后，简音可以用自己的文件夹浏览选歌词文件夹，" +
                                "也能读到歌曲旁边的 .lrc。只用来读取歌词，不会修改或上传你的文件；不开也可以用系统文件夹选择器。",
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            askAllFiles = false
                            waitingAllFiles = true
                            com.yang.jianyin.ui.library.Permissions.openAllFilesSettings(context)
                        }) { Text("去开启") }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            askAllFiles = false
                            folderPicker.launch(null)
                        }) { Text("用系统选择器") }
                    },
                )
            }
            if (showLyricsFolder) {
                LyricsFolderDialog(
                    vm = vm,
                    startPath = treeUri?.takeIf { it.startsWith("/") },
                    onPick = { path ->
                        showLyricsFolder = false
                        // 以前用系统选择器授权过的：释放旧授权
                        treeUri?.takeIf { !it.startsWith("/") }?.let { old ->
                            runCatching {
                                context.contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                        }
                        vm.setLyricsFolder(path)
                        vm.toast("已设置歌词文件夹：${scanFolderLabel(path)}")
                    },
                    onSystemPicker = {
                        showLyricsFolder = false
                        folderPicker.launch(null)
                    },
                    onDismiss = { showLyricsFolder = false },
                )
            }

            // ---------------- 音乐库 ----------------
            SectionTitle("音乐库")
            SettingItem("重新扫描", value = "${tracks.size} 首", onClick = vm::rescan)
            // 扫描参数
            var fullScan by remember { mutableStateOf(vm.fullStorageScan) }
            SettingSwitch(
                title = "重新扫描时查整个手机（慢）",
                checked = fullScan,
                onCheckedChange = {
                    fullScan = it
                    vm.fullStorageScan = it
                },
            )
            var minSeconds by remember { mutableStateOf(vm.minTrackSeconds) }
            var showMinSeconds by remember { mutableStateOf(false) }
            SettingItem("最短歌曲时长", value = "$minSeconds 秒", onClick = { showMinSeconds = true })
            if (showMinSeconds) {
                AlertDialog(
                    onDismissRequest = { showMinSeconds = false },
                    title = { Text("最短歌曲时长") },
                    text = {
                        Column {
                            Text(
                                "短于这个时长的音频（语音、提示音、铃声）不进曲库",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            listOf(10, 20, 30, 60, 90).forEach { sec ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            minSeconds = sec
                                            vm.setMinTrackSeconds(sec)
                                            showMinSeconds = false
                                        }
                                        .padding(vertical = 2.dp),
                                ) {
                                    RadioButton(selected = minSeconds == sec, onClick = null, modifier = Modifier.padding(end = 8.dp))
                                    Text(if (sec == 30) "$sec 秒（默认）" else "$sec 秒")
                                }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { showMinSeconds = false }) { Text("取消") } },
                )
            }
            // 扫描指定文件夹（含子文件夹）：新建的文件夹系统没收录时用。用简音自己的文件夹浏览（不弹系统"允许访问"）；
            // 浏览不了的手机才用系统文件夹选择器（只取路径，不需要长期授权）
            var showScanFolder by remember { mutableStateOf(false) }
            val lastScanFolder by vm.lastScanFolder.collectAsStateWithLifecycle()
            val scanFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                val docId = uri?.let { runCatching { DocumentsContract.getTreeDocumentId(it) }.getOrNull() } ?: return@rememberLauncherForActivityResult
                val path = when {
                    docId.startsWith("primary:") ->
                        android.os.Environment.getExternalStorageDirectory().absolutePath + "/" + docId.removePrefix("primary:")
                    docId.contains(':') -> "/storage/" + docId.substringBefore(':') + "/" + docId.substringAfter(':')
                    else -> null
                }
                if (path == null) vm.toast("无法识别这个文件夹，请选手机存储或 SD 卡里的文件夹") else vm.scanPickedFolder(path.trimEnd('/'))
            }
            SettingItem(
                "扫描指定文件夹",
                value = lastScanFolder?.let { scanFolderLabel(it) },
                onClick = { showScanFolder = true },
            )
            if (showScanFolder) {
                ScanFolderDialog(
                    vm = vm,
                    onScan = { path ->
                        showScanFolder = false
                        vm.scanPickedFolder(path)
                    },
                    onSystemPicker = {
                        showScanFolder = false
                        scanFolderPicker.launch(null)
                    },
                    onDismiss = { showScanFolder = false },
                )
            }
            SettingItem("FTP 缓存上限", value = "$ftpCacheGb GB", onClick = { editingCache = true })
            SettingItem(
                title = "重复歌曲",
                value = when {
                    duplicates.isEmpty -> "无"
                    duplicates.unresolvedCount > 0 -> "${duplicates.unresolvedCount} 组待选择"
                    else -> "${duplicates.exact.size + duplicates.sameTitle.size} 组"
                },
                onClick = onOpenDuplicates,
            )
            SettingItem(
                title = "排除的文件夹",
                value = if (excludedFolders.isEmpty()) "无" else "${excludedFolders.size} 个",
                onClick = { showExcluded = true },
            )
            val extractAudio = com.yang.jianyin.ui.library.rememberExtractAudio(vm)
            SettingItem("从视频提取音频", onClick = extractAudio)
            var showExtractLocation by remember { mutableStateOf(false) }
            var extractLabel by remember { mutableStateOf(vm.extractTarget().label + if (vm.extractTargetIsAuto) "（自动）" else "") }
            SettingItem("提取音频保存位置", value = extractLabel, onClick = { showExtractLocation = true })
            if (showExtractLocation) {
                com.yang.jianyin.ui.library.SaveLocationDialog(vm = vm, onDismiss = {
                    showExtractLocation = false
                    extractLabel = vm.extractTarget().label + if (vm.extractTargetIsAuto) "（自动）" else ""
                })
            }

            // ---------------- 后台播放 ----------------
            SectionTitle(
                "后台播放",
                onInfo = if (MainViewModel.isHuaweiFamily()) ({ info = SettingsInfo.BACKGROUND }) else null,
            )
            SettingItem(
                title = "电池优化",
                value = if (ignoringBattery) "已允许 ✓" else "未允许",
                onClick = { BackgroundSettings.requestIgnoreBatteryOptimizations(context) },
            )
            if (MainViewModel.isHuaweiFamily()) {
                SettingItem(
                    title = "启动管理",
                    onClick = { BackgroundSettings.openHuaweiStartupManager(context) },
                )
            }

            // ---------------- AI 文字（DeepSeek）----------------
            SectionTitle("AI 文字", onInfo = { info = SettingsInfo.AI })
            SettingSwitch(
                title = "启用 AI 文字（DeepSeek）",
                checked = aiConfig.enabled,
                onCheckedChange = { on -> vm.updateAiConfig { it.copy(enabled = on) } },
            )
            if (aiConfig.enabled) {
                SettingItem("API Key", value = aiConfig.maskedKey, onClick = { editingAi = AiField.KEY })
                SettingItem(
                    "模型",
                    value = aiConfig.model + if (aiConfig.thinking) " · 深度思考" else "",
                    onClick = { showModelPicker = true }, // 弹窗里：模型列表、深度思考、接口地址、查询余额
                )
                SettingSwitch(
                    title = "播放时自动打标签",
                    checked = aiConfig.autoTag,
                    onCheckedChange = { on -> vm.updateAiConfig { it.copy(autoTag = on) } },
                )
            }

            // ---------------- AI 识别歌词（阿里云百炼）----------------
            SectionTitle("AI 识别歌词", onInfo = { info = SettingsInfo.ASR })
            SettingSwitch(
                title = "启用 AI 识别歌词",
                checked = asrConfig.enabled,
                onCheckedChange = { on -> vm.updateAsrConfig { it.copy(enabled = on) } },
            )
            if (asrConfig.enabled) {
                SettingItem("阿里云百炼 API Key", value = asrConfig.maskedKey, onClick = { editingAi = AiField.ASR_KEY })
                SettingItem("累计用量", value = asrConfig.usageLabel, onClick = null)
            }

            // ---------------- AI 播客 ----------------
            SectionTitle(PODCAST_NAME, onInfo = { info = SettingsInfo.PODCAST })
            SettingSwitch(
                title = "启用 $PODCAST_NAME",
                checked = podcastConfig.enabled,
                onCheckedChange = vm::setPodcastEnabled,
            )
            if (podcastConfig.enabled) {
                if (!aiConfig.ready) {
                    SettingItem("需要先开启上面的 AI 文字", value = "用来写剧本", onClick = null)
                }
                SettingItem("语音服务", value = podcastConfig.engine.label, onClick = { showEnginePicker = true }) // 弹窗里可测试连接
                if (podcastConfig.engine.isVolc) {
                    SettingItem(
                        "火山引擎 API Key",
                        value = podcastConfig.maskedKey,
                        onClick = { editingAi = AiField.PODCAST_KEY },
                    )
                }
                SettingItem("主播", value = podcastConfig.hosts.label, onClick = { showHostsPicker = true })
                SettingItem("节目风格", value = podcastConfig.nameOf(podcastConfig.flavor), onClick = { showFlavorPicker = true })
                SettingItem("节目形式", value = podcastConfig.style.label, onClick = { showStylePicker = true })
                SettingItem("播放频率", value = podcastConfig.frequency.label, onClick = { showFrequencyPicker = true })
            }
            SettingItem(
                "已生成的播客",
                value = if (podcastCache.first == 0) "无" else "${podcastCache.first} 段 · ${formatBytes(podcastCache.second)}",
                onClick = onOpenPodcastCache, // 进入列表：试听、看剧本、单独删除
            )

            // ---------------- 关于 ----------------
            SectionTitle("关于")
            SettingItem("使用说明", onClick = onOpenHelp)
            SettingItem("关于简音", value = "v${BuildConfig.VERSION_NAME}", onClick = { onOpenLegal(LegalDoc.ABOUT) })
            SettingItem("检查更新", onClick = vm::checkUpdate)
            // 官方网站：下载最新版、看版本记录、反馈问题（地址和检查更新用的一致，换域名时跟着变）
            val site by vm.officialSite.collectAsStateWithLifecycle()
            SettingItem(
                "官方网站",
                value = site.removePrefix("https://").removePrefix("http://").trimEnd('/'),
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(site)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.onFailure { vm.toast("没有找到浏览器，请手动打开 $site") }
                },
            )

            // 三个协议并排放在最后一行，均匀分布
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 12.dp),
            ) {
                listOf(LegalDoc.TERMS, LegalDoc.PRIVACY, LegalDoc.LICENSES).forEach { doc ->
                    TextButton(onClick = { onOpenLegal(doc) }, modifier = Modifier.weight(1f)) {
                        Text(doc.title, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    UpdateDialog(vm)
    if (editingCache) {
        CacheLimitDialog(vm) { editingCache = false }
    }
    if (showThemePicker) {
        ThemeDialog(
            current = AppTheme.fromId(themeMode),
            onPick = { vm.setThemeMode(it.id) },
            onDismiss = { showThemePicker = false },
        )
    }
    if (showExcluded) {
        ExcludedFoldersDialog(
            folders = excludedFolders,
            onRestore = vm::restoreExcludedFolder,
            onDismiss = { showExcluded = false },
        )
    }
    if (showSleepDialog) {
        SleepTimerDialog(
            state = sleepState,
            customMinutes = vm.sleepCustomMinutes,
            onStart = vm::startSleepTimer,
            onStartCustom = vm::startCustomSleepTimer,
            onStopAfterCurrent = vm::stopAfterCurrentSong,
            onCancel = vm::cancelSleepTimer,
            onDismiss = { showSleepDialog = false },
        )
    }
    when (editingAi) {
        AiField.KEY -> TextInputDialog(
            title = "DeepSeek API Key",
            initial = aiConfig.apiKey,
            confirmLabel = "保存",
            placeholder = "sk-...",
            maxLength = 200,
            allowEmpty = true,
            onConfirm = { key ->
                vm.updateAiConfig { it.copy(apiKey = key) }
                editingAi = null
            },
            onDismiss = { editingAi = null },
        )

        AiField.URL -> TextInputDialog(
            title = "接口地址",
            initial = aiConfig.baseUrl,
            confirmLabel = "保存",
            placeholder = AiSettings.DEFAULT_BASE_URL,
            maxLength = 200,
            allowEmpty = true,
            onConfirm = { url ->
                vm.updateAiConfig { it.copy(baseUrl = url.ifBlank { AiSettings.DEFAULT_BASE_URL }) }
                editingAi = null
            },
            onDismiss = { editingAi = null },
        )

        AiField.ASR_KEY -> TextInputDialog(
            title = "阿里云百炼 API Key",
            initial = asrConfig.apiKey,
            confirmLabel = "保存",
            placeholder = "sk-...（华北2 北京地域）",
            maxLength = 200,
            allowEmpty = true,
            onConfirm = { key ->
                vm.updateAsrConfig { it.copy(apiKey = key.trim()) }
                editingAi = null
            },
            onDismiss = { editingAi = null },
        )

        AiField.PODCAST_KEY -> TextInputDialog(
            title = "火山引擎 API Key",
            initial = podcastConfig.apiKey,
            confirmLabel = "保存",
            placeholder = "控制台 → API Key 管理",
            maxLength = 200,
            allowEmpty = true,
            onConfirm = { key ->
                vm.updatePodcastConfig { it.copy(apiKey = key) }
                editingAi = null
            },
            onDismiss = { editingAi = null },
        )

        AiField.MODEL -> TextInputDialog(
            title = "自定义模型名",
            initial = aiConfig.model,
            confirmLabel = "保存",
            placeholder = AiSettings.DEFAULT_MODEL,
            maxLength = 60,
            onConfirm = { model ->
                vm.updateAiConfig { it.copy(model = model) }
                editingAi = null
            },
            onDismiss = { editingAi = null },
        )

        null -> Unit
    }
    if (showServerPicker) {
        LyricsServerDialog(
            current = lyricsServer,
            onPick = {
                vm.setLyricsServer(it)
                showServerPicker = false
            },
            onDismiss = { showServerPicker = false },
        )
    }
    if (showModelPicker) {
        ModelDialog(
            vm = vm,
            current = aiConfig.model,
            thinking = aiConfig.thinking,
            baseUrl = aiConfig.baseUrl,
            onPick = { model -> vm.updateAiConfig { it.copy(model = model) } },
            onThinking = { on -> vm.updateAiConfig { it.copy(thinking = on) } },
            onCustom = {
                showModelPicker = false
                editingAi = AiField.MODEL
            },
            onEditUrl = {
                showModelPicker = false
                editingAi = AiField.URL
            },
            onDismiss = { showModelPicker = false },
        )
    }
    if (showHostsPicker) {
        ChoiceDialog(
            title = "主播",
            options = PodcastHosts.entries.map { it.label },
            selected = podcastConfig.hosts.ordinal,
            onPick = { i ->
                vm.updatePodcastConfig { it.copy(hosts = PodcastHosts.entries[i]) }
                showHostsPicker = false
            },
            onDismiss = { showHostsPicker = false },
        )
    }
    if (showFrequencyPicker) {
        ChoiceDialog(
            title = "播放频率",
            options = PodcastFrequency.entries.map { it.label },
            selected = podcastConfig.frequency.ordinal,
            onPick = { i ->
                vm.updatePodcastConfig { it.copy(frequency = PodcastFrequency.entries[i]) }
                showFrequencyPicker = false
            },
            onDismiss = { showFrequencyPicker = false },
        )
    }
    if (showEnginePicker) {
        EngineDialog(
            vm = vm,
            current = podcastConfig.engine,
            onPick = { engine -> vm.updatePodcastConfig { it.copy(engine = engine) } },
            onDismiss = { showEnginePicker = false },
        )
    }
    if (showFlavorPicker) {
        FlavorDialog(
            config = podcastConfig,
            onPick = { flavor ->
                vm.updatePodcastConfig { it.copy(flavor = flavor) }
                // "自定义"还没写过：直接打开修改窗口
                if (flavor == PodcastFlavor.CUSTOM && !podcastConfig.isEdited(flavor)) {
                    showFlavorPicker = false
                    editingFlavor = flavor
                }
            },
            onEdit = { flavor ->
                showFlavorPicker = false
                editingFlavor = flavor
            },
            onDismiss = { showFlavorPicker = false },
        )
    }
    editingFlavor?.let { flavor ->
        FlavorEditDialog(
            flavor = flavor,
            config = podcastConfig,
            onSave = { name, prompt ->
                vm.updatePodcastConfig { it.withEdit(flavor, name, prompt) }
                editingFlavor = null
                showFlavorPicker = true
            },
            onDismiss = {
                editingFlavor = null
                showFlavorPicker = true
            },
        )
    }
    if (showStylePicker) {
        ChoiceDialog(
            title = "节目形式",
            options = PodcastStyle.entries.map { it.label },
            selected = podcastConfig.style.ordinal,
            onPick = { i ->
                vm.updatePodcastConfig { it.copy(style = PodcastStyle.entries[i]) }
                showStylePicker = false
            },
            onDismiss = { showStylePicker = false },
        )
    }
    info?.let { i ->
        InfoDialog(title = i.title, message = i.message, onDismiss = { info = null })
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1024f / 1024f)
    else -> "${(bytes + 1023) / 1024} KB"
}

/** 单选列表弹窗 */
@Composable
private fun ChoiceDialog(
    title: String,
    options: List<String>,
    selected: Int,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEachIndexed { i, label ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(i) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = i == selected, onClick = { onPick(i) })
                        Spacer(Modifier.width(4.dp))
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/** 排除的文件夹：逐个取消排除；在首页"文件夹"标签的 ⋮ 菜单里添加 */
@Composable
private fun ExcludedFoldersDialog(folders: Set<String>, onRestore: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("排除的文件夹") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (folders.isEmpty()) {
                    Text("无。在首页\"文件夹\"里点文件夹右侧 ⋮ →\"排除这个文件夹\"", style = MaterialTheme.typography.bodyMedium)
                }
                folders.sorted().forEach { path ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            shortPath(path),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onRestore(path) }) { Text("取消排除") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/** 节目风格：内置几种 + 每首随机 + 自定义；每种都可以点"改"修改名称和提示词 */
@Composable
private fun FlavorDialog(
    config: PodcastConfig,
    onPick: (PodcastFlavor) -> Unit,
    onEdit: (PodcastFlavor) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("节目风格") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PodcastFlavor.entries.forEach { flavor ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(flavor) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = flavor == config.flavor, onClick = { onPick(flavor) })
                        Spacer(Modifier.width(4.dp))
                        Text(
                            config.nameOf(flavor),
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (flavor.editable) {
                            TextButton(onClick = { onEdit(flavor) }) { Text("改") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/** 修改某个节目风格的名称和提示词；"恢复默认"把输入框换回内置内容，保存后生效 */
@Composable
private fun FlavorEditDialog(
    flavor: PodcastFlavor,
    config: PodcastConfig,
    onSave: (name: String, prompt: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(flavor) { mutableStateOf(config.nameOf(flavor)) }
    var prompt by remember(flavor) { mutableStateOf(config.promptOf(flavor)) }
    val isDefault = name.trim() == flavor.label && prompt.trim() == flavor.defaultPrompt
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改节目风格") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(12) },
                    label = { Text("名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it.take(1500) },
                    label = { Text("提示词") },
                    minLines = 6,
                    maxLines = 12,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "${prompt.length} / 1500",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.End),
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    name = flavor.label
                    prompt = flavor.defaultPrompt
                },
                enabled = !isDefault,
            ) { Text("恢复默认") }
        },
        confirmButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("取消") }
                TextButton(
                    onClick = { onSave(name, prompt) },
                    enabled = name.isNotBlank() && prompt.isNotBlank(),
                ) { Text("保存") }
            }
        },
    )
}

/**
 * 模型弹窗：从 DeepSeek 获取可用模型（GET /models，失败时用内置列表）、自定义模型、
 * 启用深度思考、接口地址、查询余额（能查到余额说明 Key 和网络都没问题）。
 */
@Composable
private fun ModelDialog(
    vm: MainViewModel,
    current: String,
    thinking: Boolean,
    baseUrl: String,
    onPick: (String) -> Unit,
    onThinking: (Boolean) -> Unit,
    onCustom: () -> Unit,
    onEditUrl: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var models by remember { mutableStateOf<List<DeepSeekClient.ModelInfo>?>(null) }
    var loading by remember { mutableStateOf(true) }
    var balance by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    LaunchedEffect(baseUrl) {
        loading = true
        models = vm.aiModels()
        loading = false
    }
    val list = models?.takeIf { it.isNotEmpty() }
        ?: AiSettings.MODELS.map { DeepSeekClient.ModelInfo(it, null, null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("模型") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("正在获取模型列表…", style = MaterialTheme.typography.bodySmall)
                    }
                } else if (models == null) {
                    Text(
                        "没能获取模型列表，显示内置列表",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                list.forEach { model ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(model.id) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = model.id == current, onClick = { onPick(model.id) })
                        Spacer(Modifier.width(4.dp))
                        Column {
                            Text(model.id, style = MaterialTheme.typography.bodyLarge)
                            val hint = listOfNotNull(
                                model.name,
                                model.contextWindow?.let { "上下文 ${it / 1000}K" },
                            ).joinToString(" · ")
                            if (hint.isNotEmpty()) {
                                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                val isCustom = list.none { it.id == current }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onCustom)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = isCustom, onClick = onCustom)
                    Spacer(Modifier.width(4.dp))
                    Text(if (isCustom) "自定义：$current" else "自定义…", style = MaterialTheme.typography.bodyLarge)
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onThinking(!thinking) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("启用深度思考", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Switch(checked = thinking, onCheckedChange = onThinking)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onEditUrl)
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("接口地址", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text(baseUrl.removePrefix("https://"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                balance?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (it.startsWith("连接正常")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !checking,
                onClick = {
                    checking = true
                    balance = "正在查询…"
                    scope.launch {
                        balance = vm.aiBalance()
                        checking = false
                    }
                },
            ) { Text("查询余额") }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/** 语音服务弹窗：选择服务，并可直接测试当前选中的服务 */
@Composable
private fun EngineDialog(
    vm: MainViewModel,
    current: PodcastEngine,
    onPick: (PodcastEngine) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("语音服务") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PodcastEngine.entries.forEach { engine ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onPick(engine)
                                result = null
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = engine == current, onClick = {
                            onPick(engine)
                            result = null
                        })
                        Spacer(Modifier.width(4.dp))
                        Text(engine.label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                result?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (it.contains("连接成功") || it.startsWith("正在")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !testing,
                onClick = {
                    testing = true
                    result = "正在测试 ${current.label}…"
                    scope.launch {
                        result = vm.testPodcast()
                        testing = false
                    }
                },
            ) { Text("测试连接") }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/** 把歌词文件夹的授权地址显示成"内部存储/Music"这样的可读路径 */
private fun folderLabel(uri: String): String = runCatching {
    val docId = DocumentsContract.getTreeDocumentId(Uri.parse(uri))
    val volume = docId.substringBefore(':')
    val path = docId.substringAfter(':', "")
    val root = if (volume.equals("primary", ignoreCase = true)) "内部存储" else volume
    if (path.isEmpty()) root else "$root/$path"
}.getOrDefault(uri)

/** 分组标题；有说明时右侧显示 ⓘ 按钮 */
@Composable
private fun SectionTitle(text: String, onInfo: (() -> Unit)? = null) {
    Column {
        HorizontalDivider(Modifier.padding(top = 8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 4.dp)
                .height(40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            if (onInfo != null) {
                IconButton(onClick = onInfo) {
                    Icon(
                        painterResource(R.drawable.ic_info),
                        contentDescription = "说明",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/** 单行设置项：左边标题，右边当前值 */
@Composable
private fun SettingItem(title: String, value: String? = null, onClick: (() -> Unit)?) {
    val base = Modifier.fillMaxWidth()
    Row(
        modifier = (if (onClick != null) base.clickable(onClick = onClick) else base)
            .padding(horizontal = 16.dp)
            .height(52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (value != null) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                // 值很长时（如文件夹路径）不挤掉左边的标题
                modifier = Modifier.widthIn(max = 220.dp),
            )
        }
    }
}

/** 扫描文件夹的显示路径：手机存储下的显示相对路径（如 Music/qqmusic），SD 卡加"SD 卡/" */
private fun scanFolderLabel(path: String): String {
    @Suppress("DEPRECATION")
    val internal = android.os.Environment.getExternalStorageDirectory().absolutePath
    return when {
        path == internal -> "手机存储"
        path.startsWith("$internal/") -> path.removePrefix("$internal/")
        path.startsWith("/storage/") -> "SD 卡/" + path.removePrefix("/storage/").substringAfter('/')
        else -> path
    }
}

@Composable
private fun SettingSwitch(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp)
            .height(52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** 主题（皮肤）：每个主题画一个小预览（背景、卡片、主色），点一下立即换上 */
@Composable
private fun ThemeDialog(current: AppTheme, onPick: (AppTheme) -> Unit, onDismiss: () -> Unit) {
    val systemDark = isSystemInDarkTheme()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("主题") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AppTheme.entries.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { theme ->
                            ThemeSwatch(
                                theme = theme,
                                colors = theme.colors(systemDark),
                                selected = theme == current,
                                onClick = { onPick(theme) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun ThemeSwatch(
    theme: AppTheme,
    colors: ColorScheme,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.background)
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(10.dp),
                ),
        ) {
            // 一张"卡片"和一个主色圆点：大致看出这个主题的样子
            Box(
                Modifier
                    .padding(start = 8.dp, top = 10.dp, end = 8.dp)
                    .fillMaxWidth()
                    .height(14.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(colors.surfaceContainerHigh),
            )
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 8.dp, bottom = 9.dp)
                    .size(width = 28.dp, height = 6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(colors.onSurfaceVariant.copy(alpha = 0.5f)),
            )
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 8.dp, bottom = 6.dp)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(colors.primary),
            )
            if (theme == AppTheme.SYSTEM) {
                // 跟随系统：右上角半边深色示意
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(width = 22.dp, height = 64.dp)
                        .background(AppTheme.TEAL_NIGHT.colors(true).background),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            theme.label,
            style = MaterialTheme.typography.bodySmall,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/** 选择歌词服务器 */
@Composable
private fun LyricsServerDialog(
    current: LyricsServer,
    onPick: (LyricsServer) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("歌词服务器") },
        text = {
            Column {
                LyricsServer.entries.forEach { server ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(server) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = server == current, onClick = { onPick(server) })
                        Spacer(Modifier.width(4.dp))
                        Text(server.label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/**
 * FTP 缓存上限：1–50 GB，但最多只能选到"缓存已用 + 剩余空间 − 保留空间"，
 * 保留空间（总容量 10%，至少 2 GB）留给系统，缓存不会占满手机。剩余空间每 2 秒刷新一次。
 */
@Composable
private fun CacheLimitDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    val saved by vm.ftpCacheGb.collectAsStateWithLifecycle()
    var gb by remember { mutableFloatStateOf(saved.toFloat()) }
    var storage by remember { mutableStateOf<Triple<Long, Long, Long>?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            storage = vm.ftpStorage()
            delay(2_000)
        }
    }
    val gbBytes = 1073741824.0
    // 能选的最大值：已用 + 剩余 − 保留，换算成 GB，限制在 1–50
    val maxGb = storage?.let { (free, reserve, used) ->
        ((used + free - reserve) / gbBytes).toInt().coerceIn(1, 50)
    } ?: 50
    LaunchedEffect(maxGb) { if (gb > maxGb) gb = maxGb.toFloat() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("FTP 缓存上限：${gb.toInt()} GB") },
        text = {
            Column {
                Slider(
                    value = gb.coerceAtMost(maxGb.toFloat()),
                    onValueChange = { gb = it },
                    valueRange = 1f..maxOf(maxGb, 2).toFloat(),
                    steps = (maxOf(maxGb, 2) - 2).coerceAtLeast(0),
                    enabled = maxGb > 1,
                )
                storage?.let { (free, _, used) ->
                    Text(
                        "手机剩余 ${"%.1f".format(free / gbBytes)} GB · 已缓存 ${"%.1f".format(used / gbBytes)} GB",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                vm.setFtpCacheGb(gb.toInt())
                onDismiss()
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
