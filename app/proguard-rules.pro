# Media3 与 Compose 自带混淆规则，这里暂时不需要额外配置。
# 保留行号，崩溃日志里能看到具体是哪一行出错。
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Apache Commons Net：FTP 客户端。它引用了一些桌面 Java 才有的类（Android 上用不到），忽略告警
-dontwarn org.apache.commons.net.**
-keep class org.apache.commons.net.ftp.parser.** { *; }
