package com.yang.jianyin.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.yang.jianyin.BuildConfig
import com.yang.jianyin.R
import com.yang.jianyin.ai.PODCAST_NAME

/** 法律文本：用户协议、隐私政策、开源许可 */
enum class LegalDoc(val title: String) {
    TERMS("用户协议"),
    PRIVACY("隐私政策"),
    LICENSES("开源许可"),
    ABOUT("关于简音"),
    ;

    val text: String
        get() = when (this) {
            TERMS -> LegalTexts.TERMS
            PRIVACY -> LegalTexts.PRIVACY
            LICENSES -> LegalTexts.LICENSES
            ABOUT -> ABOUT_TEXT
        }
}

/** 关于简音（第一行是标题，不显示在正文里） */
private val ABOUT_TEXT: String
    get() = """
# 关于简音

## 简音 v${BuildConfig.VERSION_NAME}

一个只做本地播放的安卓音乐播放器。

## 亮点

一、不需要会员，永久免费。多年前收藏的 mp3 也能播放，个人欣赏、不传播，不侵权

二、无广告、不用注册登录、不做统计和追踪；没有网络也能正常听歌

三、歌词自动找：歌曲旁的 .lrc、文件自带歌词、在线歌词库依次查找；对不上可以一键对齐，错字可以修改

四、封面自动补：没有封面的歌自动从网上找专辑封面，通知栏、锁屏同步显示

五、听感一致：音量均衡让每首歌音量差不多；均衡器可以按单曲、歌单、全局分别设置

六、$PODCAST_NAME：像电台主播一样先聊聊这首歌再播放，多种节目风格，提示词可以自己改

七、AI 助手：一句话生成歌单、自动打标签、AI 讲解歌曲（需自备 Key，默认关闭）

八、曲库整理：重复歌曲识别、修改歌曲信息不动原文件、按文件夹听、歌单可在曲库中隐藏、拼音首字母和歌词搜索；还能播放 NAS、服务器上的 FTP 音乐

## 官方网站

下载最新版、查看每个版本更新了什么、安装遇到问题的解答，都在官方网站：

https://music.apme.cn

## 源代码

简音的全部源代码公开在 GitHub 上，可以查看简音做了什么、联网发送了什么；每个版本的安装包也同时发布在那里。发现问题或有建议，欢迎在 GitHub 上提 Issue。

https://github.com/yxpxa/JianYin

## 联网说明

联网只用于查歌词、下载封面（都可关闭）、检查更新和 AI 功能；查歌词、封面只发送歌名、歌手、专辑等文字。AI 识别歌词（自备 Key、默认关闭）会把这首歌的音频上传到阿里云识别。
"""

private val URL = Regex("""https?://[A-Za-z0-9._~:/?#@!$&'()*+,;=%-]+""")

/** 把文字里的网址变成可以点击的链接（用系统浏览器打开） */
private fun linkify(text: String, color: Color): AnnotatedString = buildAnnotatedString {
    var last = 0
    for (m in URL.findAll(text)) {
        append(text.substring(last, m.range.first))
        withLink(LinkAnnotation.Url(m.value, TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline)))) {
            append(m.value)
        }
        last = m.range.last + 1
    }
    append(text.substring(last))
}

/** 一段文字：标题（# / ##）、列表项（- ）或普通段落 */
private sealed interface Block {
    data class Heading(val text: String) : Block
    data class Bullet(val text: String) : Block
    data class Paragraph(val text: String) : Block
}

private fun parse(markdown: String): List<Block> = markdown.lines()
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .drop(1) // 第一行是文档标题，已显示在顶栏
    .map { line ->
        when {
            line.startsWith("#") -> Block.Heading(line.trimStart('#').trim())
            line.startsWith("- ") -> Block.Bullet(line.removePrefix("- "))
            else -> Block.Paragraph(line)
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LegalScreen(
    doc: LegalDoc,
    snackbar: SnackbarHostState,
    bottomBar: @Composable () -> Unit,
    onBack: () -> Unit,
) {
    val blocks = remember(doc) { parse(doc.text) }
    val linkColor = MaterialTheme.colorScheme.primary
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(doc.title) },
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
                start = 20.dp,
                end = 20.dp,
                top = padding.calculateTopPadding() + 4.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
        ) {
            itemsIndexed(blocks) { _, block ->
                when (block) {
                    is Block.Heading -> Text(
                        block.text,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 18.dp, bottom = 6.dp),
                    )
                    is Block.Bullet -> Row(Modifier.padding(vertical = 3.dp)) {
                        Text("•  ", style = MaterialTheme.typography.bodyMedium)
                        Text(linkify(block.text, linkColor), style = MaterialTheme.typography.bodyMedium)
                    }
                    is Block.Paragraph -> Text(
                        linkify(block.text, linkColor),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
            }
        }
    }
}
